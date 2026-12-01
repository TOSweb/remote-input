// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.ArrayDeque

data class DiscoveredServer(
    val serviceName: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val tls: Boolean,
    val fingerprint: String?,
)

/**
 * Finds Ubuntu servers advertising `_remoteinput._tcp` via mDNS (see
 * ubuntu-server/discovery.py). Resolves one service at a time because older
 * Android versions reject concurrent resolves.
 */
class DeviceDiscovery(context: Context) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(NsdManager::class.java)
    private val _servers = MutableStateFlow<List<DiscoveredServer>>(emptyList())
    val servers: StateFlow<List<DiscoveredServer>> = _servers.asStateFlow()

    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start() {
        if (listener != null) return
        multicastLock = appContext.getSystemService(WifiManager::class.java)
            ?.createMulticastLock("remote-input-mdns")
            ?.apply { setReferenceCounted(false); acquire() }

        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { listener = null }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = synchronized(queue) {
                queue.add(info)
                resolveNext()
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                _servers.update { list -> list.filterNot { it.serviceName == info.serviceName } }
            }
        }
        listener = l
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        multicastLock?.release()
        multicastLock = null
        synchronized(queue) { queue.clear() }
    }

    @Suppress("DEPRECATION")  // resolveService is fine on every supported API level
    private fun resolveNext() {
        if (resolving) return
        val next = queue.poll() ?: return
        resolving = true
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = done()
            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = info.host?.hostAddress
                if (host != null) {
                    fun txt(k: String) = info.attributes[k]?.let { String(it) }
                    val server = DiscoveredServer(
                        serviceName = info.serviceName,
                        displayName = txt("name") ?: info.serviceName,
                        host = host,
                        port = info.port,
                        tls = txt("tls") != "0",
                        fingerprint = txt("fp"),
                    )
                    _servers.update { list -> list.filterNot { it.serviceName == server.serviceName } + server }
                }
                done()
            }

            private fun done() = synchronized(queue) {
                resolving = false
                resolveNext()
            }
        })
    }

    companion object {
        const val SERVICE_TYPE = "_remoteinput._tcp"
    }
}

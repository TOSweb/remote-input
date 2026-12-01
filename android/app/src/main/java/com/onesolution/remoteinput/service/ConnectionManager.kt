// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.service

import android.content.Context
import com.onesolution.remoteinput.data.ProfileStore
import com.onesolution.remoteinput.data.SettingsStore
import com.onesolution.remoteinput.model.ComputerProfile
import com.onesolution.remoteinput.model.TransportKind
import com.onesolution.remoteinput.transport.ActiveTransport
import com.onesolution.remoteinput.transport.BluetoothHidTransport
import com.onesolution.remoteinput.transport.ConnectionState
import com.onesolution.remoteinput.transport.InputTransport
import com.onesolution.remoteinput.transport.TransportStatus
import com.onesolution.remoteinput.transport.WifiTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import com.onesolution.remoteinput.discovery.DeviceDiscovery

/**
 * Process-wide owner of the active connection. Lives in the Application so a
 * connection survives activity recreation; [ConnectionService] keeps the
 * process alive while connected.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionManager(
    private val context: Context,
    val profiles: ProfileStore,
    val settings: SettingsStore,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Stable transport handle for controllers; forwards to the live connection. */
    val transport = ActiveTransport()

    private val current = MutableStateFlow<InputTransport?>(null)
    private val switching = Mutex()

    val status: StateFlow<TransportStatus> = current
        .flatMapLatest { it?.status ?: flowOf(TransportStatus()) }
        .stateIn(scope, SharingStarted.Eagerly, TransportStatus())

    val kind = MutableStateFlow<TransportKind?>(null)

    init {
        // A connection that ended on its own (kicked by the computer, pairing revoked)
        // releases the foreground service; the status message stays visible in the app.
        scope.launch {
            status.collect { s ->
                if (current.value != null && (s.state == ConnectionState.FAILED ||
                        (s.state == ConnectionState.DISCONNECTED && s.message != null))) {
                    ConnectionService.stop(context)
                }
            }
        }
    }

    fun connectWifi(profile: ComputerProfile) {
        settings.update { it.copy(lastTransport = TransportKind.WIFI, lastProfileId = profile.id) }
        switchTo(TransportKind.WIFI, WifiTransport(
            profile, scope,
            onConnectedHost = { host ->
                // Remember which address worked so it's tried first next time.
                profiles.get(profile.id)?.let {
                    profiles.upsert(it.copy(hosts = listOf(host) + (it.hosts - host), lastUsed = System.currentTimeMillis()))
                }
            },
            rediscover = ::rediscover,
            onProfileChanged = { profiles.upsert(it) },
        ))
    }

    /** [address] null = wait for a computer to pair/connect to this phone. */
    fun connectBluetooth(address: String?) {
        switchTo(TransportKind.BLUETOOTH, BluetoothHidTransport(context, address, scope) { addr ->
            settings.update { it.copy(lastTransport = TransportKind.BLUETOOTH, lastBluetoothAddress = addr) }
        })
    }

    /** Looks the computer up via mDNS, matching by pinned certificate fingerprint. */
    private suspend fun rediscover(profile: ComputerProfile): ComputerProfile? {
        val fp = profile.fingerprint ?: return null
        val discovery = DeviceDiscovery(context)
        return try {
            discovery.start()
            withTimeoutOrNull(6000) {
                discovery.servers.mapNotNull { list -> list.firstOrNull { it.fingerprint.equals(fp, ignoreCase = true) } }.first()
            }?.let { found -> profile.copy(hosts = listOf(found.host) + (profile.hosts - found.host), port = found.port) }
        } finally {
            discovery.stop()
        }
    }

    private var connecting: Job? = null

    private fun switchTo(newKind: TransportKind, next: InputTransport) {
        connecting?.cancel()
        connecting = scope.launch {
            switching.withLock {
                withContext(NonCancellable) { current.value?.disconnect() }
                transport.delegate = next
                current.value = next
                kind.value = newKind
                ConnectionService.start(context)
                next.connect()
            }
        }
    }

    /** Disconnects (both sides see it). The returned job completes when the teardown is done. */
    fun disconnect(): Job {
        // Don't wait behind a connection attempt that is still in progress.
        connecting?.cancel()
        return scope.launch {
            switching.withLock {
                val old = current.value
                transport.delegate = null
                current.value = null
                kind.value = null
                ConnectionService.stop(context)
                // NonCancellable: the transport must always release keys and unregister.
                withContext(NonCancellable) { old?.disconnect() }
            }
        }
    }

    val isActive: Boolean
        get() = status.value.state.let { it != ConnectionState.DISCONNECTED && it != ConnectionState.FAILED }
}

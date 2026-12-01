// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.discovery

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Finds nearby Bluetooth computers so the phone can start pairing itself.
 * Linux only accepts the phone as a keyboard/mouse when the pairing is made
 * while the app's HID service is registered, so pairing goes through here
 * rather than Android's Bluetooth settings.
 *
 * Requires BLUETOOTH_SCAN + BLUETOOTH_CONNECT (API 31+) or location (API 28-30).
 */
@SuppressLint("MissingPermission")
class BluetoothScanner(context: Context) {
    data class Found(val name: String, val address: String, val isComputer: Boolean, val bondState: Int)

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? = appContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val _devices = MutableStateFlow<List<Found>>(emptyList())
    val devices: StateFlow<List<Found>> = _devices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private var active = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> _scanning.value = true
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    _scanning.value = false
                    // Discovery stops after ~12 s; keep looking while the screen is open.
                    if (active) runCatching { adapter?.startDiscovery() }
                }
                BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                BluetoothDevice.ACTION_NAME_CHANGED -> intent.device()?.let(::upsert)
            }
        }
    }

    private fun Intent.device(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    private fun upsert(d: BluetoothDevice) {
        val name = runCatching { d.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: return   // skip nameless devices
        if (runCatching { d.type }.getOrNull() == BluetoothDevice.DEVICE_TYPE_LE) return       // HID device mode is Classic only
        val found = Found(
            name = name,
            address = d.address,
            isComputer = d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER,
            bondState = d.bondState,
        )
        _devices.update { list ->
            (list.filterNot { it.address == found.address } + found)
                .sortedWith(compareBy<Found>({ !it.isComputer }, { it.name.lowercase() }))
        }
    }

    fun start() {
        if (active) return
        active = true
        ContextCompat.registerReceiver(
            appContext, receiver,
            IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_NAME_CHANGED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            },
            ContextCompat.RECEIVER_EXPORTED,   // system broadcasts
        )
        runCatching { adapter?.startDiscovery() }
    }

    fun stop() {
        if (!active) return
        active = false
        runCatching { adapter?.cancelDiscovery() }
        runCatching { appContext.unregisterReceiver(receiver) }
        _scanning.value = false
    }

    /** Starts pairing with [address]. Discovery is cancelled first: it slows bonding down. */
    fun pair(address: String): Boolean {
        runCatching { adapter?.cancelDiscovery() }
        val device = adapter?.getRemoteDevice(address) ?: return false
        return device.bondState == BluetoothDevice.BOND_BONDED || runCatching { device.createBond() }.getOrDefault(false)
    }
}

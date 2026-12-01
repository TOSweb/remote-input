// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onesolution.remoteinput.discovery.BluetoothScanner
import com.onesolution.remoteinput.model.TransportKind
import com.onesolution.remoteinput.transport.BluetoothHidTransport
import com.onesolution.remoteinput.transport.ConnectionState
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

/**
 * Pairing over Bluetooth, the way Linux needs it: the app's keyboard service is
 * switched on first, then the phone finds the computer and starts pairing
 * itself (pairing from Android's Bluetooth settings gives Ubuntu a plain phone
 * link, which it won't accept as a keyboard).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothPairScreen(vm: RemoteViewModel, onClose: () -> Unit, onConnected: () -> Unit) {
    val context = LocalContext.current
    val status by vm.status.collectAsStateWithLifecycle()
    val kind by vm.transportKind.collectAsStateWithLifecycle()
    val scanner = remember { BluetoothScanner(context) }
    val found by scanner.devices.collectAsStateWithLifecycle()
    val scanning by scanner.scanning.collectAsStateWithLifecycle()
    var pairingWith by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    // 1) keyboard mode on (registers the HID service and waits for a computer), 2) look for computers
    LaunchedEffect(Unit) { vm.connectBluetooth(null) }
    DisposableEffect(Unit) {
        scanner.start()
        onDispose { scanner.stop() }
    }
    LaunchedEffect(status.state) {
        if (kind == TransportKind.BLUETOOTH && status.state == ConnectionState.CONNECTED) onConnected()
    }
    val close = {
        if (status.state != ConnectionState.CONNECTED) vm.disconnect()   // switch keyboard mode off again
        onClose()
    }
    BackHandler(onBack = close)

    val ready = kind == TransportKind.BLUETOOTH && status.state != ConnectionState.FAILED &&
        (status.message == BluetoothHidTransport.KEYBOARD_MODE_READY || status.state == ConnectionState.CONNECTING && status.message != null)
    val failed = kind == TransportKind.BLUETOOTH && status.state == ConnectionState.FAILED

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Pair a computer") },
            navigationIcon = { IconButton(onClick = close) { Icon(Icons.Rounded.Close, "Close") } },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                ListItem(
                    headlineContent = {
                        Text(when {
                            failed -> "Keyboard mode couldn't start"
                            ready -> "Keyboard mode is on"
                            else -> "Starting keyboard mode…"
                        })
                    },
                    supportingContent = when {
                        failed -> { { Text(status.message ?: "") } }
                        pairingWith != null && status.message != null && !ready -> { { Text(status.message!!) } }
                        else -> null
                    },
                    leadingContent = {
                        when {
                            failed -> Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                            ready -> Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            else -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    },
                    trailingContent = if (failed) { { TextButton(onClick = { vm.connectBluetooth(null) }) { Text("Retry") } } } else null,
                )
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("1.  On Ubuntu open Remote Input → Pair phone → Over Bluetooth.", style = MaterialTheme.typography.bodyMedium)
                    Text("2.  Tap your computer below and confirm the code on both screens.", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 4.dp))
                }
            }

            item {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Nearby", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f))
                    if (scanning) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
            if (found.isEmpty()) {
                item { Hint("Looking for computers… keep the Ubuntu pairing window open so it stays visible.") }
            }
            items(found, key = { it.address }) { d ->
                val bonded = d.bondState == BluetoothDevice.BOND_BONDED
                val busy = pairingWith == d.address
                ListItem(
                    headlineContent = { Text(d.name) },
                    supportingContent = {
                        Text(when {
                            busy && bonded -> "Paired, connecting…"
                            busy -> "Pairing… confirm the code on both screens"
                            bonded -> "Already paired. Tap to connect"
                            else -> ""
                        })
                    },
                    leadingContent = { Icon(if (d.isComputer) Icons.Rounded.Computer else Icons.Rounded.Devices, null) },
                    trailingContent = if (busy) { { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) } } else null,
                    modifier = Modifier.clickable(enabled = ready && pairingWith == null) {
                        error = null
                        if (bonded) {
                            pairingWith = d.address
                            vm.connectBluetooth(d.address)
                        } else if (scanner.pair(d.address)) {
                            pairingWith = d.address      // BluetoothHidTransport connects once bonding completes
                        } else {
                            error = "Couldn't start pairing with ${d.name}. Try again."
                        }
                    },
                )
            }
            error?.let { item { Hint(it) } }
            item {
                TextButton(
                    onClick = {
                        discoverable.launch(
                            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                        )
                    },
                    enabled = ready,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                ) { Text("Computer not listed? Make this phone visible instead") }
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onesolution.remoteinput.discovery.DiscoveredServer
import com.onesolution.remoteinput.model.ComputerProfile
import com.onesolution.remoteinput.model.TransportKind
import com.onesolution.remoteinput.transport.BluetoothHidTransport
import com.onesolution.remoteinput.transport.ConnectionState
import com.onesolution.remoteinput.viewmodel.PairingState
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

/** What the PIN dialog is pairing with: a discovered server, or a typed address. */
private sealed interface PinTarget {
    data class Found(val server: DiscoveredServer) : PinTarget
    data object Manual : PinTarget
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(vm: RemoteViewModel, canGoBack: Boolean, onBack: () -> Unit, onConnected: () -> Unit) {
    val context = LocalContext.current
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val discovered by vm.discovered.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val kind by vm.transportKind.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val pairing by vm.pairing.collectAsStateWithLifecycle()

    var pinTarget by remember { mutableStateOf<PinTarget?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val pendingLink by vm.pendingLink.collectAsStateWithLifecycle()
    var requested by remember { mutableStateOf(false) }
    var bonded by remember { mutableStateOf(vm.bondedComputers()) }

    DisposableEffect(Unit) {
        vm.startDiscovery()
        onDispose { vm.stopDiscovery() }
    }
    LaunchedEffect(status.state) {
        if (requested && status.state == ConnectionState.CONNECTED) onConnected()
    }

    // ---- Bluetooth plumbing -------------------------------------------------
    val btPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_SCAN)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)   // Bluetooth discovery needs it before Android 12
    fun hasBtPermission() = btPermissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    var pendingBt by remember { mutableStateOf<(() -> Unit)?>(null) }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (BluetoothHidTransport.isBluetoothOn(context)) pendingBt?.invoke()
        pendingBt = null
    }
    val askBt = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        bonded = vm.bondedComputers()
        if (granted.values.all { it }) {
            if (BluetoothHidTransport.isBluetoothOn(context)) { pendingBt?.invoke(); pendingBt = null }
            else enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
    }
    var btPairing by remember { mutableStateOf(false) }

    fun withBluetooth(action: () -> Unit) {
        pendingBt = action
        when {
            !hasBtPermission() -> askBt.launch(btPermissions)
            !BluetoothHidTransport.isBluetoothOn(context) -> enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> { action(); pendingBt = null }
        }
    }

    val unpaired = discovered.filter { d ->
        profiles.none { p -> d.host in p.hosts || (d.fingerprint != null && d.fingerprint == p.fingerprint) }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Connect") },
            navigationIcon = {
                if (canGoBack) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            },
            actions = {
                if (kind != null) TextButton(onClick = { vm.disconnect() }) { Text("Disconnect") }
            },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            // ---- Wi-Fi ------------------------------------------------------
            item { SectionLabel("Wi-Fi", Icons.Rounded.Wifi) }
            items(profiles, key = { it.id }) { p ->
                val active = kind == TransportKind.WIFI && settings.lastProfileId == p.id
                ProfileRow(
                    profile = p,
                    subtitle = if (active) statusText(status.state) else p.hosts.firstOrNull().orEmpty(),
                    onClick = { requested = true; vm.connect(p) },
                    onForget = { vm.forget(p) },
                )
            }
            items(unpaired, key = { "d" + it.serviceName }) { d ->
                ListItem(
                    headlineContent = { Text(d.displayName) },
                    supportingContent = { Text("Nearby · tap to pair") },
                    leadingContent = { Icon(Icons.Rounded.Computer, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    modifier = Modifier.clickable { pinTarget = PinTarget.Found(d) },
                )
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(onClick = { scanning = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.QrCodeScanner, null)
                        Text("  Scan QR")
                    }
                    OutlinedButton(onClick = { pinTarget = PinTarget.Manual }, modifier = Modifier.weight(1f)) {
                        Text("Enter address")
                    }
                }
                if (profiles.isEmpty()) Hint("On the computer open Remote Input and click Pair phone.")
            }

            // ---- Bluetooth --------------------------------------------------
            item { SectionLabel("Bluetooth", Icons.Rounded.Bluetooth) }
            items(bonded, key = { "b" + it.address }) { b ->
                val active = kind == TransportKind.BLUETOOTH && settings.lastBluetoothAddress == b.address
                ListItem(
                    headlineContent = { Text(b.name) },
                    supportingContent = { Text(if (active) statusText(status.state) else "Paired") },
                    leadingContent = { Icon(Icons.Rounded.Computer, null) },
                    modifier = Modifier.clickable { withBluetooth { requested = true; vm.connectBluetooth(b.address) } },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text("Pair a new computer") },
                    leadingContent = { Icon(Icons.Rounded.Add, null) },
                    modifier = Modifier.clickable { withBluetooth { btPairing = true } },
                )
                Hint("Works without the server: the phone becomes a standard Bluetooth keyboard and mouse.")
            }
        }
    }

    if (btPairing) {
        BluetoothPairScreen(
            vm = vm,
            onClose = { btPairing = false; bonded = vm.bondedComputers() },
            onConnected = { btPairing = false; bonded = vm.bondedComputers(); onConnected() },
        )
    }
    if (scanning) {
        QrScanner(
            onResult = { text -> scanning = false; requested = true; vm.pairFromQr(text) },
            onClose = { scanning = false },
        )
    }
    }

    // A pairing link opened from outside the app (phone camera, Lens): confirm first,
    // since any web page could also open such a link.
    pendingLink?.let { link ->
        AlertDialog(
            onDismissRequest = { vm.confirmLink(false) },
            title = { Text("Pair with ${link.name}?") },
            text = { Text("${link.address}\n\nOnly continue if you just scanned the code shown on your own computer.") },
            confirmButton = { TextButton(onClick = { requested = true; vm.confirmLink(true) }) { Text("Pair") } },
            dismissButton = { TextButton(onClick = { vm.confirmLink(false) }) { Text("Cancel") } },
        )
    }

    // ---- dialogs ------------------------------------------------------------
    pinTarget?.let { target ->
        PinDialog(
            target = target,
            working = pairing is PairingState.Working,
            error = (pairing as? PairingState.Failed)?.message,
            onDismiss = { pinTarget = null; vm.dismissPairing() },
            onSubmit = { host, port, pin ->
                requested = true
                when (target) {
                    is PinTarget.Found -> vm.pair(target.server, pin)
                    PinTarget.Manual -> vm.pairManually(host, port, pin)
                }
            },
        )
    }
    LaunchedEffect(pairing) {
        if (pairing is PairingState.Paired || pairing is PairingState.Idle) pinTarget = null
    }
    (pairing as? PairingState.Paired)?.let { FingerprintDialog(it.profile, vm) }
    if (pinTarget == null) (pairing as? PairingState.Failed)?.let {
        AlertDialog(
            onDismissRequest = vm::dismissPairing,
            title = { Text("Couldn't pair") },
            text = { Text(it.message) },
            confirmButton = { TextButton(onClick = vm::dismissPairing) { Text("OK") } },
        )
    }
}

@Composable
private fun ProfileRow(profile: ComputerProfile, subtitle: String, onClick: () -> Unit, onForget: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(profile.name) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(Icons.Rounded.Computer, null) },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Forget") }, onClick = { menu = false; onForget() })
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun PinDialog(
    target: PinTarget, working: Boolean, error: String?,
    onDismiss: () -> Unit, onSubmit: (host: String, port: Int, pin: String) -> Unit,
) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    val manual = target is PinTarget.Manual
    val valid = pin.length == 6 && (!manual || (host.isNotBlank() && port.toIntOrNull() != null))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (target is PinTarget.Found) "Pair with ${target.server.displayName}" else "Pair by address") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Click Pair phone in the Remote Input app on the computer (or run  remote-input pair) and enter the PIN.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (manual) {
                    OutlinedTextField(host, { host = it }, label = { Text("IP address") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Port") }, placeholder = { Text("shown on the computer") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(
                    pin, { pin = it.filter(Char::isDigit).take(6) },
                    label = { Text("PIN") }, singleLine = true, isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            if (working) Box(Modifier.padding(12.dp), Alignment.Center) { CircularProgressIndicator(Modifier.padding(4.dp)) }
            else TextButton(onClick = { onSubmit(host, port.toIntOrNull() ?: 0, pin) }, enabled = valid) { Text("Pair") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Shown after PIN pairing without a QR code: confirm the certificate matches the terminal. */
@Composable
private fun FingerprintDialog(profile: ComputerProfile, vm: RemoteViewModel) {
    val fp = profile.fingerprint?.take(16)?.chunked(4)?.joinToString(":")
    AlertDialog(
        onDismissRequest = vm::dismissPairing,
        title = { Text("Paired with ${profile.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Check that the computer's terminal shows the same certificate:")
                Text(fp ?: "(no TLS)", style = MaterialTheme.typography.titleMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
            }
        },
        confirmButton = { TextButton(onClick = vm::dismissPairing) { Text("It matches") } },
        dismissButton = {
            TextButton(onClick = { vm.forget(profile); vm.dismissPairing() }) {
                Text("Doesn't match", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun SectionLabel(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector) =
    Row(Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)

private fun statusText(s: ConnectionState) = when (s) {
    ConnectionState.CONNECTED -> "Connected"
    ConnectionState.CONNECTING -> "Connecting…"
    ConnectionState.RECONNECTING -> "Reconnecting…"
    ConnectionState.FAILED -> "Couldn't connect"
    ConnectionState.DISCONNECTED -> "Disconnected"
}

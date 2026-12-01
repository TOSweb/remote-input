// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onesolution.remoteinput.transport.ConnectionState
import com.onesolution.remoteinput.transport.TransportStatus
import com.onesolution.remoteinput.viewmodel.RemoteViewModel
import com.onesolution.remoteinput.viewmodel.Tab

private enum class Route { MAIN, CONNECT, SETTINGS }

@Composable
fun RemoteScreen(vm: RemoteViewModel) {
    val status by vm.status.collectAsStateWithLifecycle()
    val kind by vm.transportKind.collectAsStateWithLifecycle()
    val tab by vm.tab.collectAsStateWithLifecycle()
    // Start on the connect screen when nothing is connected or connecting.
    var route by rememberSaveable { mutableStateOf(if (kind == null) Route.CONNECT else Route.MAIN) }

    BackHandler(enabled = route != Route.MAIN && kind != null) { route = Route.MAIN }

    // A pairing QR scanned with the camera app opens the Connect screen to confirm it.
    val pendingLink by vm.pendingLink.collectAsStateWithLifecycle()
    LaunchedEffect(pendingLink) { if (pendingLink != null) route = Route.CONNECT }

    // Quit: confirm, disconnect from the computer (both sides), then close the app
    var quitting by rememberSaveable { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val activity = LocalContext.current as? Activity
    if (quitting) {
        AlertDialog(
            onDismissRequest = { if (!closing) quitting = false },
            title = { Text("Quit Remote Input?") },
            text = {
                Text(
                    if (closing) "Disconnecting…"
                    else if (kind != null) "This disconnects from ${status.target ?: "the computer"} and closes the app."
                    else "This closes the app."
                )
            },
            confirmButton = {
                TextButton(enabled = !closing, onClick = {
                    closing = true
                    vm.quit { activity?.finishAndRemoveTask() }
                }) { Text("Quit") }
            },
            dismissButton = { TextButton(enabled = !closing, onClick = { quitting = false }) { Text("Cancel") } },
        )
    }

    // Shortcut sets editor: opened from the shortcut row ("Manage…") or from Settings
    val showSets by vm.showShortcutSets.collectAsStateWithLifecycle()
    if (showSets) {
        ShortcutSetsScreen(vm, onBack = { vm.showShortcutSets.value = false })
        return
    }

    AnimatedContent(route, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "route") { r ->
        when (r) {
            Route.CONNECT -> ConnectScreen(
                vm = vm,
                canGoBack = kind != null,
                onBack = { route = Route.MAIN },
                onConnected = { route = Route.MAIN },
            )
            Route.SETTINGS -> SettingsScreen(vm, onBack = { route = Route.MAIN })
            Route.MAIN -> Scaffold(
                topBar = {
                    StatusBar(
                        status = status,
                        onStatusClick = { route = Route.CONNECT },
                        onSettings = { route = Route.SETTINGS },
                        onQuit = { quitting = true },
                    )
                },
                bottomBar = {
                    NavigationBar {
                        TabItem(Tab.TOUCHPAD, tab, Icons.Rounded.TouchApp, "Touchpad", vm)
                        TabItem(Tab.KEYBOARD, tab, Icons.Rounded.Keyboard, "Keyboard", vm)
                        TabItem(Tab.MEDIA, tab, Icons.Rounded.MusicNote, "Media", vm)
                        TabItem(Tab.SLIDES, tab, Icons.Rounded.Slideshow, "Slides", vm)
                    }
                },
            ) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    when (tab) {
                        Tab.TOUCHPAD -> Touchpad(vm)
                        Tab.KEYBOARD -> KeyboardScreen(vm)
                        Tab.MEDIA -> MediaControls(vm)
                        Tab.SLIDES -> PresentationScreen(vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabItem(
    item: Tab, selected: Tab, icon: ImageVector, label: String, vm: RemoteViewModel,
) = NavigationBarItem(
    selected = item == selected,
    onClick = { vm.tab.value = item },
    icon = { Icon(icon, contentDescription = label) },
    label = { Text(label) },
)

/** One quiet line: coloured dot, computer name, latency. Tap it to switch computer. */
@Composable
private fun StatusBar(status: TransportStatus, onStatusClick: () -> Unit, onSettings: () -> Unit, onQuit: () -> Unit) {
    val (color, text) = statusLook(status)
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 4.dp, start = 12.dp, end = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onStatusClick)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(10.dp))
                Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                status.latencyMs?.takeIf { status.state == ConnectionState.CONNECTED }?.let {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$it ms", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, "Settings") }
            IconButton(onClick = onQuit) { Icon(Icons.Rounded.PowerSettingsNew, "Quit") }
        }
        if (status.state != ConnectionState.CONNECTED && status.message != null) {
            Text(
                status.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 30.dp, end = 16.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
fun statusLook(s: TransportStatus): Pair<Color, String> {
    val name = s.target ?: "Not connected"
    return when (s.state) {
        ConnectionState.CONNECTED -> Color(0xFF3DDC84) to name
        ConnectionState.CONNECTING -> Color(0xFFFFC107) to "Connecting to $name…"
        ConnectionState.RECONNECTING -> Color(0xFFFFC107) to "Reconnecting to $name…"
        ConnectionState.FAILED -> MaterialTheme.colorScheme.error to "Not connected"
        ConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.outline to "Not connected"
    }
}

/** Placeholder shown on input tabs when nothing is connected. */
@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) = Box(modifier.fillMaxSize(), Alignment.Center) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

internal val ScreenPadding = 20.dp
internal val Gap = Arrangement.spacedBy(12.dp)

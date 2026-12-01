// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onesolution.remoteinput.model.AppSettings
import com.onesolution.remoteinput.model.GestureAction
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.model.SwipeDirection
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: RemoteViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val set: ((AppSettings) -> AppSettings) -> Unit = vm::updateSettings

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item { Header("Pointer") }
            item {
                SliderRow("Cursor speed", s.sensitivity, 0.4f..3f) { v -> set { it.copy(sensitivity = v) } }
                SwitchRow("Acceleration", s.acceleration) { v -> set { it.copy(acceleration = v) } }
                SwitchRow("Tap to click", s.tapToClick) { v -> set { it.copy(tapToClick = v) } }
            }

            item { Header("Scrolling") }
            item {
                SliderRow("Scroll speed", s.scrollSpeed, 0.3f..3f) { v -> set { it.copy(scrollSpeed = v) } }
                SwitchRow("Natural scrolling", s.naturalScroll, "Content follows your fingers") { v -> set { it.copy(naturalScroll = v) } }
                SwitchRow("Pinch to zoom", s.pinchToZoom, "Sends Ctrl + scroll") { v -> set { it.copy(pinchToZoom = v) } }
            }

            item { Header("Three-finger swipe") }
            item {
                SwipeDirection.entries.forEach { dir ->
                    ActionPicker(dir.name.lowercase().replaceFirstChar(Char::uppercase), s.swipe.getValue(dir)) { a ->
                        set { it.copy(swipe = it.swipe + (dir to a)) }
                    }
                }
            }

            item { Header("Shortcuts") }
            item {
                val settings = s
                ListItem(
                    headlineContent = { Text("Shortcut sets") },
                    supportingContent = {
                        Text("${settings.shortcutSets.size} app set${if (settings.shortcutSets.size == 1) "" else "s"}" +
                            (settings.activeSet?.let { " · using ${it.name}" } ?: ""))
                    },
                    leadingContent = { Icon(Icons.Rounded.Apps, null) },
                    modifier = Modifier.clickable { vm.showShortcutSets.value = true },
                )
            }

            item { Header("Media") }
            item {
                ListItem(
                    headlineContent = { Text("Skip buttons") },
                    supportingContent = { Text("Seconds per press") },
                    trailingContent = {
                        SingleChoiceSegmentedButtonRow {
                            listOf(5, 10).forEachIndexed { i, secs ->
                                SegmentedButton(
                                    selected = s.skipSeconds == secs,
                                    onClick = { set { it.copy(skipSeconds = secs) } },
                                    shape = SegmentedButtonDefaults.itemShape(index = i, count = 2),
                                    icon = {},
                                    label = { Text("${secs}s") },
                                )
                            }
                        }
                    },
                )
            }

            item { Header("General") }
            item {
                SwitchRow("Haptic feedback", s.haptics, "Touchpad and slides") { v -> set { it.copy(haptics = v) } }
                SwitchRow("Keep screen on during slides", s.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }
                SwitchRow("Volume keys change slides", s.volumeKeysForSlides, "On the Slides tab") { v -> set { it.copy(volumeKeysForSlides = v) } }
            }

            item { Header("About") }
            item {
                ListItem(
                    headlineContent = { Text("Remote Input ${com.onesolution.remoteinput.BuildConfig.VERSION_NAME}") },
                    supportingContent = { Text("Free software under the GNU General Public License v3 or later") },
                )
            }
        }
    }

}

@Composable
private fun Header(text: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest)
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) =
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        modifier = Modifier.clickable { onChange(!checked) },
    )

@Composable
private fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) =
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("%.1f×".format(value), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }

@Composable
private fun ActionPicker(title: String, current: GestureAction, onPick: (GestureAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(title) },
            trailingContent = { Text(current.label, color = MaterialTheme.colorScheme.primary) },
            modifier = Modifier.clickable { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            GestureAction.entries.forEach { a ->
                DropdownMenuItem(text = { Text(a.label) }, onClick = { onPick(a); open = false })
            }
        }
    }
}

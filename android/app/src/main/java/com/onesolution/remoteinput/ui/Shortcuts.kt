// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

/** System shortcuts (Ubuntu / GNOME keys), shown when the row is switched to "System". */
private val SystemShortcuts = listOf(
    "Copy" to "ctrl+c",
    "Paste" to "ctrl+v",
    "Cut" to "ctrl+x",
    "Undo" to "ctrl+z",
    "Search" to "super",           // GNOME: overview with the search field focused
    "Show apps" to "super+a",      // GNOME: app grid
    "Switch app" to "alt+tab",
    "Select all" to "ctrl+a",
    "Redo" to "ctrl+shift+z",
)

/** Shortcuts for the current filter: the active app set's, or the system ones. */
@Composable
fun visibleShortcuts(vm: RemoteViewModel): List<Pair<String, String>> {
    val settings by vm.settings.collectAsStateWithLifecycle()
    return if (settings.showAppShortcuts) settings.activeSet?.shortcuts.orEmpty().map { it.label to it.combo }
    else SystemShortcuts
}

@Composable
fun ShortcutChip(vm: RemoteViewModel, label: String, combo: String) =
    SuggestionChip(onClick = { vm.keyboard.shortcut(combo) }, label = { Text(label) })

/** App | System switch. */
@Composable
fun ShortcutFilter(vm: RemoteViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    SingleChoiceSegmentedButtonRow {
        listOf(true to "App", false to "System").forEachIndexed { i, (app, label) ->
            SegmentedButton(
                selected = settings.showAppShortcuts == app,
                onClick = { vm.updateSettings { it.copy(showAppShortcuts = app) } },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = 2),
                icon = {},
                label = { Text(label) },
            )
        }
    }
}

/** Chip showing the active app set ("X Factor ▾"); tap to switch sets or manage them. */
@Composable
fun ShortcutSetPicker(vm: RemoteViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(settings.activeSet?.name ?: "Choose app") },
            trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, "Choose shortcut set", Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            settings.shortcutSets.forEach { set ->
                DropdownMenuItem(
                    text = { Text(set.name) },
                    leadingIcon = { if (set.id == settings.activeSetId) Icon(Icons.Rounded.Check, null) },
                    onClick = { vm.selectShortcutSet(set.id); open = false },
                )
            }
            if (settings.shortcutSets.isNotEmpty()) HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Manage shortcut sets") },
                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                onClick = { open = false; vm.showShortcutSets.value = true },
            )
        }
    }
}

/** Shown in App mode when the chosen set has no shortcuts yet. */
@Composable
private fun AddShortcutsChip(vm: RemoteViewModel) = AssistChip(
    onClick = { vm.showShortcutSets.value = true },
    label = { Text("Add shortcuts") },
    leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) },
)

/** Touchpad: App|System switch, then one swipeable row (set picker first in App mode). */
@Composable
fun ShortcutStrip(vm: RemoteViewModel, modifier: Modifier = Modifier) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val shortcuts = visibleShortcuts(vm)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShortcutFilter(vm)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 2.dp)) {
            if (settings.showAppShortcuts) {
                item { ShortcutSetPicker(vm) }
                if (shortcuts.isEmpty()) item { AddShortcutsChip(vm) }
            }
            items(shortcuts) { (label, combo) -> ShortcutChip(vm, label, combo) }
        }
    }
}

/** Keyboard tab: same switch and picker, with all shortcuts wrapped over several lines. */
@Composable
fun ShortcutHeader(vm: RemoteViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShortcutFilter(vm)
        if (settings.showAppShortcuts) ShortcutSetPicker(vm)
    }
}

@Composable
fun EmptyAppShortcuts(vm: RemoteViewModel) = AddShortcutsChip(vm)

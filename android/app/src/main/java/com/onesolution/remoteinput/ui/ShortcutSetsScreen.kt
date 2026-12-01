// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import com.onesolution.remoteinput.model.CustomShortcut
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.model.ShortcutSet
import com.onesolution.remoteinput.viewmodel.RemoteViewModel
import java.util.UUID

/** Create and edit per-app shortcut sets (separate from Settings). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortcutSetsScreen(vm: RemoteViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var editingId by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<ShortcutSet?>(null) }      // new set or rename
    val editing = settings.shortcutSets.firstOrNull { it.id == editingId }

    BackHandler { if (editing != null) editingId = null else onBack() }

    if (editing != null) {
        SetEditor(vm, editing, isActive = editing.id == settings.activeSetId,
            onBack = { editingId = null },
            onRename = { naming = editing })
    } else {
        Scaffold(topBar = {
            TopAppBar(
                title = { Text("Shortcut sets") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        }) { padding ->
            LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                item {
                    Text(
                        "One set per app, e.g. X Factor. Pick the set on the touchpad or keyboard tab with App ▸ set name.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(settings.shortcutSets, key = { it.id }) { set ->
                    val active = set.id == settings.activeSetId
                    ListItem(
                        headlineContent = { Text(set.name) },
                        supportingContent = {
                            Text("${set.shortcuts.size} shortcut${if (set.shortcuts.size == 1) "" else "s"}" + if (active) " · in use" else "")
                        },
                        leadingContent = {
                            Icon(if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Apps, null,
                                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        modifier = Modifier.clickable { editingId = set.id },
                    )
                }
                item {
                    ListItem(
                        headlineContent = { Text("New app set") },
                        leadingContent = { Icon(Icons.Rounded.Add, null) },
                        modifier = Modifier.clickable { naming = ShortcutSet(UUID.randomUUID().toString(), "", emptyList()) },
                    )
                }
            }
        }
    }

    naming?.let { set ->
        val isNew = settings.shortcutSets.none { it.id == set.id }
        NameDialog(
            title = if (isNew) "New app set" else "Rename set",
            initial = set.name,
            onDismiss = { naming = null },
            onSave = { name ->
                vm.saveShortcutSet(set.copy(name = name))
                if (isNew) {
                    vm.selectShortcutSet(set.id)                       // a new set is what you want to use
                    vm.updateSettings { it.copy(showAppShortcuts = true) }
                    editingId = set.id
                }
                naming = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetEditor(vm: RemoteViewModel, set: ShortcutSet, isActive: Boolean, onBack: () -> Unit, onRename: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(set.name) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = {
                IconButton(onClick = onRename) { Icon(Icons.Rounded.Edit, "Rename") }
                IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, "Delete set") }
            },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            if (!isActive) {
                item {
                    FilledTonalButton(
                        onClick = { vm.selectShortcutSet(set.id); vm.updateSettings { it.copy(showAppShortcuts = true) } },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text("Use this set") }
                }
            }
            if (set.shortcuts.isEmpty()) {
                item {
                    Text(
                        "No shortcuts yet. Add the ones you use most in ${set.name}.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            itemsIndexed(set.shortcuts) { i, sc ->
                ListItem(
                    headlineContent = { Text(sc.label) },
                    supportingContent = { Text(sc.combo) },
                    trailingContent = {
                        Row {
                            TextButton(onClick = { vm.keyboard.shortcut(sc.combo) }) { Text("Try") }
                            IconButton(onClick = {
                                vm.saveShortcutSet(set.copy(shortcuts = set.shortcuts.filterIndexed { j, _ -> j != i }))
                            }) { Icon(Icons.Rounded.Close, "Remove") }
                        }
                    },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text("Add shortcut") },
                    leadingContent = { Icon(Icons.Rounded.Add, null) },
                    modifier = Modifier.clickable { adding = true },
                )
            }
        }
    }

    if (adding) {
        AddShortcutDialog(
            vm = vm,
            onDismiss = { adding = false },
            onAdd = { sc -> vm.saveShortcutSet(set.copy(shortcuts = set.shortcuts + sc)); adding = false },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${set.name}?") },
            text = { Text("Its ${set.shortcuts.size} shortcuts will be removed.") },
            confirmButton = {
                TextButton(onClick = { deleting = false; onBack(); vm.deleteShortcutSet(set.id) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(name, { name = it }, label = { Text("App name") }, placeholder = { Text("X Factor") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddShortcutDialog(vm: RemoteViewModel, onDismiss: () -> Unit, onAdd: (CustomShortcut) -> Unit) {
    var label by remember { mutableStateOf("") }
    var combo by remember { mutableStateOf("") }
    val parsed = Keys.parseCombo(combo)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New shortcut") },
        text = {
            Column {
                OutlinedTextField(label, { label = it }, label = { Text("Name") }, placeholder = { Text("Duplicate") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    combo, { combo = it },
                    label = { Text("Keys") },
                    placeholder = { Text("ctrl+d") },
                    supportingText = { Text("Join keys with +, e.g. ctrl+shift+g or alt+f4") },
                    isError = combo.isNotBlank() && parsed == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                TextButton(onClick = { parsed?.let { vm.keyboard.shortcut(it) } }, enabled = parsed != null) {
                    Text("Try it on the computer")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(CustomShortcut(label.trim(), combo.trim().lowercase())) },
                enabled = label.isNotBlank() && parsed != null) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

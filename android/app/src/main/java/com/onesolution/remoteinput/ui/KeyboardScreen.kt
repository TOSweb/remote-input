// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onesolution.remoteinput.input.KeyboardController
import com.onesolution.remoteinput.input.Modifier as KeyModifier
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

/**
 * Invisible sentinel kept at the start of the text field so the soft keyboard
 * always has something to delete: backspace on an "empty" field still reaches
 * the computer.
 */
private const val SENTINEL = "​"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyboardScreen(vm: RemoteViewModel) {
    val keyboard = vm.keyboard
    val mods by keyboard.modifiers.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue(SENTINEL, TextRange(1))) }

    LaunchedEffect(Unit) { focus.requestFocus() }   // open the soft keyboard right away

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Typing surface
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                if (field.text == SENTINEL) {
                    Text("Type here", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                BasicTextField(
                    value = field,
                    onValueChange = { next -> field = applyEdit(field, next, keyboard) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = {
                        keyboard.tap(Keys.ENTER)
                        field = TextFieldValue(SENTINEL, TextRange(1))
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        }

        // Modifiers: tap = next key, tap twice = lock
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyModifier.entries.forEach { m ->
                FilterChip(
                    selected = m in mods.active,
                    onClick = { keyboard.toggleModifier(m) },
                    label = { Text(m.label) },
                    leadingIcon = if (m in mods.locked) {
                        { Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp)) }
                    } else null,
                )
            }
        }

        Section("Keys") {
            KeyboardKeys(vm)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                (1..12).forEach { KeyButton("KEY_F$it", keyboard) }
                KeyButton("KEY_SYSRQ", keyboard)
            }
        }

        Section("Shortcuts") {
            ShortcutHeader(vm)
            val shortcuts = visibleShortcuts(vm)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shortcuts.isEmpty()) EmptyAppShortcuts(vm)
                shortcuts.forEach { (label, combo) -> ShortcutChip(vm, label, combo) }
            }
        }
    }
}

/** Translates a text-field edit into backspaces + typed text, then trims the buffer. */
private fun applyEdit(old: TextFieldValue, next: TextFieldValue, keyboard: KeyboardController): TextFieldValue {
    val before = old.text
    var after = next.text
    if (!after.startsWith(SENTINEL)) {
        // The sentinel itself was deleted: that's one extra backspace.
        keyboard.backspace(1 + (before.length - 1).coerceAtLeast(0) - commonPrefix(before.drop(1), after).length)
        if (after.isNotEmpty()) keyboard.type(after)
        return TextFieldValue(SENTINEL, TextRange(1))
    }
    val prefix = commonPrefix(before, after).length
    val deleted = before.length - prefix
    val inserted = after.substring(prefix)
    if (deleted > 0) keyboard.backspace(deleted)
    if (inserted.isNotEmpty()) keyboard.type(inserted)
    // Keep the buffer short; reset at word boundaries so IME composition isn't cut mid-word.
    if (after.length > 40 && after.endsWith(" ")) after = SENTINEL
    return if (after == next.text) next else TextFieldValue(after, TextRange(after.length))
}

private fun commonPrefix(a: String, b: String): String {
    val n = minOf(a.length, b.length)
    var i = 0
    while (i < n && a[i] == b[i]) i++
    return a.substring(0, i)
}

@Composable
private fun KeyButton(name: String, keyboard: KeyboardController) {
    val def = Keys.byName(name) ?: return
    FilledTonalButton(
        onClick = { keyboard.tap(def.code) },
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 14.dp),
        modifier = Modifier.height(44.dp),
    ) { Text(def.label) }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

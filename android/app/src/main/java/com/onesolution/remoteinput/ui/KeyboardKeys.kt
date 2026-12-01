// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

/**
 * Editing and navigation keys laid out like a physical keyboard:
 *
 *   [Esc] [Tab] [ ⌫ Backspace ] [ Enter ⏎ ]
 *   [               Space                 ]
 *   [Ins][Home][PgUp]          [ ↑ ]
 *   [Del][End ][PgDn]     [ ← ][ ↓ ][ → ]
 */
@Composable
fun KeyboardKeys(vm: RemoteViewModel) {
    val gap = Arrangement.spacedBy(8.dp)
    Column(verticalArrangement = gap) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
            KeyCap(vm, "KEY_ESC", "Esc", Modifier.weight(1f))
            KeyCap(vm, "KEY_TAB", "Tab ⇥", Modifier.weight(1f))
            KeyCap(vm, "KEY_BACKSPACE", "⌫ Backspace", Modifier.weight(1.6f))
            KeyCap(vm, "KEY_ENTER", "Enter ⏎", Modifier.weight(1.6f), emphasized = true)
        }
        KeyCap(vm, "KEY_SPACE", "Space", Modifier.fillMaxWidth())

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            // Navigation block
            Column(Modifier.weight(1f), verticalArrangement = gap) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                    KeyCap(vm, "KEY_INSERT", "Ins", Modifier.weight(1f), small = true)
                    KeyCap(vm, "KEY_HOME", "Home", Modifier.weight(1f), small = true)
                    KeyCap(vm, "KEY_PAGEUP", "PgUp", Modifier.weight(1f), small = true)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                    KeyCap(vm, "KEY_DELETE", "Del", Modifier.weight(1f), small = true)
                    KeyCap(vm, "KEY_END", "End", Modifier.weight(1f), small = true)
                    KeyCap(vm, "KEY_PAGEDOWN", "PgDn", Modifier.weight(1f), small = true)
                }
            }
            Spacer(Modifier.width(20.dp))
            // Arrow keys: inverted T
            Column(Modifier.weight(1f), verticalArrangement = gap) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                    Spacer(Modifier.weight(1f))
                    KeyCap(vm, "KEY_UP", "↑", Modifier.weight(1f))
                    Spacer(Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                    KeyCap(vm, "KEY_LEFT", "←", Modifier.weight(1f))
                    KeyCap(vm, "KEY_DOWN", "↓", Modifier.weight(1f))
                    KeyCap(vm, "KEY_RIGHT", "→", Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * A key that stays pressed on the computer for as long as the finger is on it,
 * so holding it auto-repeats (Backspace, arrows…) exactly like a real key.
 * Sticky modifiers (Ctrl, Shift…) are applied for the whole press.
 */
@Composable
private fun KeyCap(
    vm: RemoteViewModel,
    name: String,
    label: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    small: Boolean = false,
) {
    val code = Keys.byName(name)?.code ?: return
    val haptics = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = when {
            pressed -> colors.primary
            emphasized -> colors.primaryContainer
            else -> colors.surfaceContainerHighest
        },
        contentColor = when {
            pressed -> colors.onPrimary
            emphasized -> colors.onPrimaryContainer
            else -> colors.onSurface
        },
        modifier = modifier
            .height(if (small) 44.dp else 52.dp)
            .pointerInput(name) {
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    if (vm.settings.value.haptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val held = vm.keyboard.press(code)
                    try {
                        waitForUpOrCancellation()
                    } finally {   // always release, even if the screen goes away mid-press
                        vm.keyboard.release(held)
                        pressed = false
                    }
                }
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall)
        }
    }
}

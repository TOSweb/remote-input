// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.onesolution.remoteinput.input.GestureController
import com.onesolution.remoteinput.model.MouseButton
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

@Composable
fun Touchpad(vm: RemoteViewModel) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    var touched by remember { mutableStateOf(false) }

    val gestures = remember(vm) {
        vm.gestures(scope) { fb ->
            if (vm.settings.value.haptics) haptics.performHapticFeedback(
                if (fb == GestureController.Feedback.TAP) HapticFeedbackType.TextHandleMove
                else HapticFeedbackType.LongPress
            )
        }
    }

    Column(Modifier.fillMaxSize().padding(ScreenPadding), verticalArrangement = Gap) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .pointerInput(gestures) {
                    awaitPointerEventScope {
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val fingers = event.changes.filter { it.pressed }.map {
                                    GestureController.Finger(it.id.value, it.position.x / density, it.position.y / density)
                                }
                                if (fingers.isNotEmpty()) touched = true
                                gestures.onFingers(fingers, event.changes.first().uptimeMillis)
                                event.changes.forEach { it.consume() }
                            }
                        } finally {
                            gestures.cancel()
                        }
                    }
                },
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (!touched) {
                Text(
                    "Tap to click · two fingers to scroll · hold to drag",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.padding(20.dp),
                )
            }
        }

        // Copy, paste, search… right next to the mouse; swipe the row for more
        ShortcutStrip(vm, Modifier.fillMaxWidth())

        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MouseKey(vm, MouseButton.LEFT, Modifier.weight(2f))
            MouseKey(vm, MouseButton.MIDDLE, Modifier.weight(1f))
            MouseKey(vm, MouseButton.RIGHT, Modifier.weight(2f))
        }
    }
}

/** A mouse button that is held for as long as the finger stays on it (so it can drag). */
@Composable
private fun MouseKey(vm: RemoteViewModel, button: MouseButton, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .fillMaxSize()
            .clip(shape)
            .background(
                if (pressed) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh
            )
            .pointerInput(button) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val press = PressInteraction.Press(down.position)
                    interaction.tryEmit(press)
                    vm.mouse.press(button)
                    try {
                        waitForUpOrCancellation()
                    } finally {   // always release, even if the screen goes away mid-press
                        vm.mouse.release(button)
                        interaction.tryEmit(PressInteraction.Release(press))
                    }
                }
            },
    )
}

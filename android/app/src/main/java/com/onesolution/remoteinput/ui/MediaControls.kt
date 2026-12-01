// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onesolution.remoteinput.model.MediaAction
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

@Composable
fun MediaControls(vm: RemoteViewModel) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val settings by vm.settings.collectAsStateWithLifecycle()
        val five = settings.skipSeconds == 5
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Tonal(if (five) Icons.Rounded.Replay5 else Icons.Rounded.Replay10, "Back ${settings.skipSeconds} seconds", 48.dp) {
                vm.skip(forward = false)
            }
            Tonal(Icons.Rounded.SkipPrevious, "Previous track", 64.dp) { vm.media(MediaAction.PREVIOUS) }
            FilledIconButton(onClick = { vm.media(MediaAction.PLAY_PAUSE) }, modifier = Modifier.size(100.dp)) {
                Row {
                    Icon(Icons.Rounded.PlayArrow, "Play / Pause", Modifier.size(36.dp))
                    Icon(Icons.Rounded.Pause, null, Modifier.size(36.dp))
                }
            }
            Tonal(Icons.Rounded.SkipNext, "Next track", 64.dp) { vm.media(MediaAction.NEXT) }
            Tonal(if (five) Icons.Rounded.Forward5 else Icons.Rounded.Forward10, "Forward ${settings.skipSeconds} seconds", 48.dp) {
                vm.skip(forward = true)
            }
        }
        Spacer(Modifier.height(56.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Tonal(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down", 64.dp) { vm.media(MediaAction.VOLUME_DOWN) }
            Tonal(Icons.AutoMirrored.Rounded.VolumeOff, "Mute", 64.dp) { vm.media(MediaAction.MUTE) }
            Tonal(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up", 64.dp) { vm.media(MediaAction.VOLUME_UP) }
        }
    }
}

@Composable
private fun Tonal(icon: ImageVector, label: String, size: Dp, onClick: () -> Unit) =
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(size)) {
        Icon(icon, label, Modifier.size(size * 0.45f))
    }

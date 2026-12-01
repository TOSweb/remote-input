// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onesolution.remoteinput.model.PresentationAction
import com.onesolution.remoteinput.viewmodel.RemoteViewModel

/** Clicker layout: one huge "next" target, a smaller "previous", and a quiet row of extras. */
@Composable
fun PresentationScreen(vm: RemoteViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val view = LocalView.current
    DisposableEffect(settings.keepScreenOn) {
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    fun send(a: PresentationAction) = vm.slide(a)   // sends the key and vibrates
    val big = RoundedCornerShape(28.dp)

    Column(Modifier.fillMaxSize().padding(ScreenPadding), verticalArrangement = Gap) {
        Button(onClick = { send(PresentationAction.NEXT) }, shape = big, modifier = Modifier.weight(2f).fillMaxWidth()) {
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(40.dp))
            Text("  Next", style = MaterialTheme.typography.headlineSmall)
        }
        FilledTonalButton(onClick = { send(PresentationAction.PREVIOUS) }, shape = big, modifier = Modifier.weight(1f).fillMaxWidth()) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(28.dp))
            Text("  Previous", style = MaterialTheme.typography.titleMedium)
        }
        Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(PresentationAction.START, PresentationAction.BLACK, PresentationAction.EXIT).forEach { a ->
                OutlinedButton(onClick = { send(a) }, modifier = Modifier.weight(1f).fillMaxSize()) { Text(a.label) }
            }
        }
        if (settings.volumeKeysForSlides) {
            Text(
                "Volume keys also change slides",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

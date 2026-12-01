// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.input

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.onesolution.remoteinput.model.PresentationAction

/**
 * Vibration for the Slides tab, so a presenter can feel each slide change
 * without looking at the phone (also for the volume-key clicker):
 *   Next      → one crisp click
 *   Previous  → double click (direction is clear by feel)
 *   Start / Black / Exit / White → heavy click
 *
 * Uses the vibrator directly rather than View haptics, so it works for
 * hardware volume keys and doesn't depend on the system "touch feedback"
 * switch (it still follows the app's own Haptic feedback setting).
 */
class SlideHaptics(context: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    fun play(action: PresentationAction) {
        val v = vibrator?.takeIf { it.hasVibrator() } ?: return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(
                when (action) {
                    PresentationAction.NEXT -> VibrationEffect.EFFECT_CLICK
                    PresentationAction.PREVIOUS -> VibrationEffect.EFFECT_DOUBLE_CLICK
                    else -> VibrationEffect.EFFECT_HEAVY_CLICK
                }
            )
        } else {   // Android 9: simple one-shot / pattern fallbacks
            when (action) {
                PresentationAction.NEXT -> VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)
                PresentationAction.PREVIOUS -> VibrationEffect.createWaveform(longArrayOf(0, 20, 80, 20), -1)
                else -> VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE)
            }
        }
        v.vibrate(effect)
    }
}

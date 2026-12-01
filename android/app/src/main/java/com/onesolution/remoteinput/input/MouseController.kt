// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.input

import com.onesolution.remoteinput.model.AppSettings
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.model.MouseButton
import com.onesolution.remoteinput.transport.InputTransport
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Turns finger deltas (in dp) into cursor and wheel motion, applying
 * sensitivity, acceleration and scroll direction. Keeps the fractional
 * remainders so slow movements aren't lost to rounding.
 */
class MouseController(
    private val transport: InputTransport,
    private val settings: () -> AppSettings,
) {
    private var remX = 0f
    private var remY = 0f
    private var remScrollX = 0f
    private var remScrollY = 0f
    private var zoomAcc = 0f
    private var zoomCtrlHeld = false

    fun move(dxDp: Float, dyDp: Float) {
        val s = settings()
        val speed = hypot(dxDp, dyDp)
        // Gentle acceleration curve: precise when slow, fast when flicked.
        val gain = s.sensitivity * if (s.acceleration) (0.6f + 0.06f * speed.coerceAtMost(25f)) else 1f
        remX += dxDp * gain
        remY += dyDp * gain
        val ix = remX.toInt()
        val iy = remY.toInt()
        if (ix != 0 || iy != 0) {
            remX -= ix; remY -= iy
            transport.moveMouse(ix, iy)
        }
    }

    /** Two-finger drag in dp. One notch (120 units) per ~24 dp at speed 1. */
    fun scroll(dxDp: Float, dyDp: Float) {
        val s = settings()
        val k = 5f * s.scrollSpeed
        val sign = if (s.naturalScroll) 1f else -1f
        remScrollY += dyDp * k * sign
        remScrollX += -dxDp * k * sign
        val iy = remScrollY.toInt()
        val ix = remScrollX.toInt()
        if (abs(ix) >= 1 || abs(iy) >= 1) {
            remScrollX -= ix; remScrollY -= iy
            transport.scroll(ix, iy)
        }
    }

    /** Pinch: Ctrl + wheel, one notch per [ZOOM_STEP_DP] change in finger distance. */
    fun zoom(spanDeltaDp: Float) {
        if (!zoomCtrlHeld) {
            transport.key(Keys.CTRL, true)
            zoomCtrlHeld = true
        }
        zoomAcc += spanDeltaDp
        while (abs(zoomAcc) >= ZOOM_STEP_DP) {
            val dir = if (zoomAcc > 0) 1 else -1
            transport.scroll(0, dir * 120)
            zoomAcc -= dir * ZOOM_STEP_DP
        }
    }

    fun endZoom() {
        if (zoomCtrlHeld) transport.key(Keys.CTRL, false)
        zoomCtrlHeld = false
        zoomAcc = 0f
    }

    fun click(button: MouseButton = MouseButton.LEFT, count: Int = 1) = transport.click(button.wire, count)
    fun press(button: MouseButton) = transport.mouseButton(button.wire, true)
    fun release(button: MouseButton) = transport.mouseButton(button.wire, false)

    fun reset() {
        remX = 0f; remY = 0f; remScrollX = 0f; remScrollY = 0f
        endZoom()
    }

    private companion object {
        const val ZOOM_STEP_DP = 40f
    }
}

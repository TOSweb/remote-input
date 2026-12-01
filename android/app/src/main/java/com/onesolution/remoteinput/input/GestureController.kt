// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.input

import com.onesolution.remoteinput.model.AppSettings
import com.onesolution.remoteinput.model.MouseButton
import com.onesolution.remoteinput.model.SwipeDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Touchpad gesture engine. Pure logic, independent of Compose: the Touchpad
 * composable feeds it the list of fingers currently down (positions in dp)
 * after every pointer event.
 *
 *   1 finger move   → cursor            1 finger tap      → left click
 *   tap, tap        → double click      long press + move → drag (left held)
 *   2 finger drag   → scroll            2 finger tap      → right click
 *   2 finger pinch  → Ctrl + wheel      3 finger tap      → middle click
 *   3 finger swipe  → configurable action
 */
class GestureController(
    private val mouse: MouseController,
    private val settings: () -> AppSettings,
    private val scope: CoroutineScope,
    private val onSwipe: (SwipeDirection) -> Unit,
    private val onFeedback: (Feedback) -> Unit = {},
) {
    data class Finger(val id: Long, val x: Float, val y: Float)

    enum class Feedback { TAP, DRAG_START, SWIPE }

    private enum class Mode { NONE, MOVE, DRAG, SCROLL, PINCH, SWIPE }

    private var mode = Mode.NONE
    private var prevIds = emptySet<Long>()
    private var prevCx = 0f
    private var prevCy = 0f
    private var prevSpan = 0f
    private var setStartCx = 0f
    private var setStartCy = 0f
    private var setStartSpan = 0f
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeEndX = 0f
    private var swipeEndY = 0f
    private var startTime = 0L
    private var maxFingers = 0
    private var moved = false
    private var longPress: Job? = null

    fun onFingers(down: List<Finger>, timeMs: Long) {
        val ids = down.mapTo(HashSet()) { it.id }
        when {
            prevIds.isEmpty() && down.isNotEmpty() -> begin(down, timeMs)
            down.isEmpty() -> { if (prevIds.isNotEmpty()) end(timeMs); return }
            ids != prevIds -> fingersChanged(down)
            else -> moveFingers(down)
        }
        prevIds = ids
    }

    /** Called when the touch stream is cancelled (e.g. the view lost focus). */
    fun cancel() {
        longPress?.cancel()
        if (mode == Mode.DRAG) mouse.release(MouseButton.LEFT)
        mouse.reset()
        mode = Mode.NONE
        prevIds = emptySet()
    }

    private fun begin(down: List<Finger>, t: Long) {
        mode = Mode.NONE
        moved = false
        startTime = t
        maxFingers = down.size
        resetReference(down)
        longPress?.cancel()
        enterSwipeIfNeeded(down)
        if (down.size == 1) {
            longPress = scope.launch {
                delay(LONG_PRESS_MS)
                if (!moved && prevIds.size == 1 && mode == Mode.NONE) {
                    mode = Mode.DRAG
                    mouse.press(MouseButton.LEFT)
                    onFeedback(Feedback.DRAG_START)
                }
            }
        }
    }

    private fun fingersChanged(down: List<Finger>) {
        if (down.size > prevIds.size) {
            maxFingers = maxOf(maxFingers, down.size)
            if (mode != Mode.DRAG) longPress?.cancel()
        }
        resetReference(down)
        enterSwipeIfNeeded(down)
    }

    /** Three or more fingers (landing together or one after another) start a swipe. */
    private fun enterSwipeIfNeeded(down: List<Finger>) {
        if (down.size >= 3 && mode != Mode.SWIPE && mode != Mode.DRAG) {
            if (mode == Mode.PINCH) mouse.endZoom()
            mode = Mode.SWIPE
            swipeStartX = prevCx; swipeEndX = prevCx
            swipeStartY = prevCy; swipeEndY = prevCy
        }
    }

    private fun moveFingers(down: List<Finger>) {
        val (cx, cy) = centroid(down)
        val span = span(down, cx, cy)
        val dx = cx - prevCx
        val dy = cy - prevCy
        if (!moved && hypot(cx - setStartCx, cy - setStartCy) > SLOP_DP) {
            moved = true
            longPress?.cancel()
        }
        when (down.size) {
            1 -> if (mode == Mode.DRAG || (moved && maxFingers == 1 && mode in setOf(Mode.NONE, Mode.MOVE))) {
                if (mode == Mode.NONE) mode = Mode.MOVE
                mouse.move(dx, dy)
            }
            2 -> {
                val spanChange = span - setStartSpan
                if (mode == Mode.NONE || mode == Mode.MOVE) {
                    val pinch = settings().pinchToZoom && abs(spanChange) > PINCH_SLOP_DP &&
                        abs(spanChange) > hypot(cx - setStartCx, cy - setStartCy)
                    if (pinch) { mode = Mode.PINCH; moved = true }
                    else if (moved) mode = Mode.SCROLL
                }
                when (mode) {
                    Mode.SCROLL -> mouse.scroll(dx, dy)
                    Mode.PINCH -> mouse.zoom(span - prevSpan)
                    Mode.DRAG -> mouse.move(dx, dy)
                    else -> Unit
                }
            }
            else -> { swipeEndX = cx; swipeEndY = cy }  // 3+ fingers: evaluated on release
        }
        prevCx = cx; prevCy = cy; prevSpan = span
    }

    private fun end(t: Long) {
        longPress?.cancel()
        val duration = t - startTime
        when {
            mode == Mode.DRAG -> mouse.release(MouseButton.LEFT)
            mode == Mode.PINCH -> mouse.endZoom()
            mode == Mode.SWIPE && moved -> {
                val dx = swipeEndX - swipeStartX
                val dy = swipeEndY - swipeStartY
                if (maxOf(abs(dx), abs(dy)) >= SWIPE_MIN_DP) {
                    onSwipe(
                        if (abs(dx) > abs(dy)) { if (dx < 0) SwipeDirection.LEFT else SwipeDirection.RIGHT }
                        else { if (dy < 0) SwipeDirection.UP else SwipeDirection.DOWN }
                    )
                    onFeedback(Feedback.SWIPE)
                }
            }
            !moved && duration <= TAP_MS -> {
                when (maxFingers) {
                    1 -> if (settings().tapToClick) mouse.click(MouseButton.LEFT) else null
                    2 -> mouse.click(MouseButton.RIGHT)
                    else -> mouse.click(MouseButton.MIDDLE)
                }?.let { onFeedback(Feedback.TAP) }
            }
        }
        mode = Mode.NONE
        prevIds = emptySet()
    }

    private fun resetReference(down: List<Finger>) {
        val (cx, cy) = centroid(down)
        prevCx = cx; prevCy = cy
        setStartCx = cx; setStartCy = cy
        prevSpan = span(down, cx, cy)
        setStartSpan = prevSpan
    }

    private fun centroid(f: List<Finger>) = Pair(f.sumOf { it.x.toDouble() }.toFloat() / f.size, f.sumOf { it.y.toDouble() }.toFloat() / f.size)

    private fun span(f: List<Finger>, cx: Float, cy: Float) =
        f.sumOf { hypot(it.x - cx, it.y - cy).toDouble() }.toFloat() / f.size * 2

    companion object {
        const val SLOP_DP = 6f
        const val PINCH_SLOP_DP = 24f
        const val SWIPE_MIN_DP = 50f
        const val TAP_MS = 220L
        const val LONG_PRESS_MS = 450L
    }
}

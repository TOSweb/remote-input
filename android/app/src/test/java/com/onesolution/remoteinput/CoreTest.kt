// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput

import com.onesolution.remoteinput.input.GestureController
import com.onesolution.remoteinput.input.GestureController.Finger
import com.onesolution.remoteinput.input.MouseController
import com.onesolution.remoteinput.model.AppSettings
import com.onesolution.remoteinput.model.InputEvent
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.model.MediaAction
import com.onesolution.remoteinput.model.MouseButton
import com.onesolution.remoteinput.model.SwipeDirection
import com.onesolution.remoteinput.transport.HidReportState
import com.onesolution.remoteinput.transport.InputTransport
import com.onesolution.remoteinput.transport.TransportStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Records what the controllers send. */
private class Recorder : InputTransport {
    val log = mutableListOf<String>()
    override val status = MutableStateFlow(TransportStatus())
    override suspend fun connect() {}
    override suspend fun disconnect() {}
    override fun moveMouse(dx: Int, dy: Int) { log += "move" }
    override fun mouseButton(button: String, pressed: Boolean) { log += "$button ${if (pressed) "down" else "up"}" }
    override fun click(button: String, count: Int) { log += "click $button" }
    override fun scroll(dx: Int, dy: Int) { log += "scroll" }
    override fun key(code: Int, pressed: Boolean) { log += "${Keys.byCode(code)!!.name} ${if (pressed) "down" else "up"}" }
    override fun text(value: String) { log += "text $value" }
    override fun releaseAll() { log += "release" }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GestureTest {
    private val rec = Recorder()
    private var settings = AppSettings()
    private val swipes = mutableListOf<SwipeDirection>()
    private val scope = TestScope()
    private val g = GestureController(MouseController(rec) { settings }, { settings }, scope, { swipes += it })
    private var t = 0L

    private fun frame(vararg f: Finger, dt: Long = 16) { t += dt; g.onFingers(f.toList(), t) }
    private fun f(id: Long, x: Float, y: Float) = Finger(id, x, y)

    @Test fun `single tap is left click`() {
        frame(f(1, 100f, 100f)); frame(dt = 80)
        assertEquals(listOf("click left"), rec.log)
    }

    @Test fun `tap to click can be disabled`() {
        settings = settings.copy(tapToClick = false)
        frame(f(1, 100f, 100f)); frame(dt = 80)
        assertTrue(rec.log.isEmpty())
    }

    @Test fun `two finger tap is right click, three finger tap is middle`() {
        frame(f(1, 100f, 100f), f(2, 150f, 100f)); frame(dt = 80)
        frame(f(1, 100f, 100f), f(2, 150f, 100f), f(3, 200f, 100f)); frame(dt = 80)
        assertEquals(listOf("click right", "click middle"), rec.log)
    }

    @Test fun `slow tap is not a click`() {
        frame(f(1, 100f, 100f)); frame(dt = 400)
        assertTrue(rec.log.none { it.startsWith("click") })
    }

    @Test fun `one finger drag moves the cursor without clicking`() {
        frame(f(1, 100f, 100f))
        for (i in 1..10) frame(f(1, 100f + i * 5, 100f))
        frame()
        assertTrue(rec.log.isNotEmpty() && rec.log.all { it == "move" })
    }

    @Test fun `two finger drag scrolls`() {
        frame(f(1, 100f, 100f), f(2, 150f, 100f))
        for (i in 1..10) frame(f(1, 100f, 100f + i * 8), f(2, 150f, 100f + i * 8))
        frame()
        assertTrue(rec.log.isNotEmpty() && rec.log.all { it == "scroll" })
    }

    @Test fun `pinch holds ctrl while zooming and releases it`() {
        frame(f(1, 100f, 100f), f(2, 120f, 100f))
        for (i in 1..10) frame(f(1, 100f - i * 10, 100f), f(2, 120f + i * 10, 100f))
        frame()
        assertEquals("KEY_LEFTCTRL down", rec.log.first())
        assertTrue("scroll" in rec.log)
        assertEquals("KEY_LEFTCTRL up", rec.log.last())
    }

    @Test fun `long press starts a drag that ends on release`() {
        frame(f(1, 100f, 100f))
        scope.advanceTimeBy(GestureController.LONG_PRESS_MS + 10); scope.runCurrent()
        frame(f(1, 140f, 100f)); frame(f(1, 180f, 100f))
        frame()
        assertEquals("left down", rec.log.first())
        assertTrue("move" in rec.log)
        assertEquals("left up", rec.log.last())
    }

    @Test fun `three finger swipe triggers its direction`() {
        frame(f(1, 300f, 100f), f(2, 330f, 100f), f(3, 360f, 100f))
        for (i in 1..10) frame(f(1, 300f - i * 15, 100f), f(2, 330f - i * 15, 100f), f(3, 360f - i * 15, 100f))
        // fingers lift one at a time; must not distort the direction
        frame(f(1, 150f, 100f), f(2, 180f, 100f))
        frame()
        assertEquals(listOf(SwipeDirection.LEFT), swipes)
        assertTrue(rec.log.none { it.startsWith("click") })
    }

    @Test fun `cancel releases an active drag`() {
        frame(f(1, 100f, 100f))
        scope.advanceTimeBy(GestureController.LONG_PRESS_MS + 10); scope.runCurrent()
        g.cancel()
        assertEquals(listOf("left down", "left up"), rec.log)
    }
}

class HidAndKeysTest {
    @Test fun `keyboard report packs modifiers and keys`() {
        val s = HidReportState()
        val ctrl = Keys.byName("KEY_LEFTCTRL")!!
        val c = Keys.byName("KEY_C")!!
        s.keyboard(ctrl.hid, Keys.modifierBit(ctrl), true)
        s.keyboard(c.hid, Keys.modifierBit(c), true)
        assertArrayEquals(byteArrayOf(0x01, 0, 0x06, 0, 0, 0, 0, 0), s.keyboardReport())
        s.keyboard(c.hid, 0, false)
        s.keyboard(ctrl.hid, Keys.modifierBit(ctrl), false)
        assertArrayEquals(ByteArray(8), s.keyboardReport())
    }

    @Test fun `six key rollover`() {
        val s = HidReportState()
        (0x04..0x09).forEach { assertTrue(s.keyboard(it, 0, true)) }
        assertEquals(false, s.keyboard(0x0A, 0, true))
    }

    @Test fun `mouse report clamps to signed byte`() {
        val s = HidReportState()
        s.button(MouseButton.RIGHT.hidBit, true)
        assertArrayEquals(byteArrayOf(0x02, 127, -127, 1, 0), s.mouseReport(500, -500, 1, 0))
    }

    @Test fun `bluetooth motion is merged and split into 8-bit reports`() {
        val s = HidReportState()
        s.addMotion(100, 0); s.addMotion(100, -10)          // two touch events, one report burst
        val out = s.drainMotion()
        assertEquals(2, out.size)                           // 200 px needs two 8-bit reports
        assertEquals(200, out.sumOf { it[1].toInt() })
        assertEquals(-10, out.sumOf { it[2].toInt() })
        assertTrue(s.drainMotion().isEmpty())
    }

    @Test fun `wheel uses whole notches until the host enables the resolution multiplier`() {
        val s = HidReportState()
        s.addScroll(0, 60)                                  // half a notch: nothing yet
        assertTrue(s.drainMotion().isEmpty())
        s.addScroll(0, 60)
        assertEquals(1, s.drainMotion().single()[3].toInt())
        s.setMultipliers(0x05)                              // Linux SET_REPORT: wheel + pan x8
        assertArrayEquals(byteArrayOf(0x05), s.multiplierReport())
        s.addScroll(0, 60)                                  // half a notch = 4 hi-res counts
        assertEquals(4, s.drainMotion().single()[3].toInt())
    }

    @Test fun `old custom shortcuts migrate into the General set`() {
        val old = org.json.JSONObject().put("shortcuts", org.json.JSONArray().put(
            org.json.JSONObject().put("label", "Terminal").put("combo", "ctrl+alt+t")))
        val s = com.onesolution.remoteinput.model.AppSettings.fromJson(old)
        assertEquals(listOf("General"), s.shortcutSets.map { it.name })
        assertEquals("ctrl+alt+t", s.activeSet!!.shortcuts.single().combo)
        assertTrue(s.showAppShortcuts)
    }

    @Test fun `shortcut sets and the App-System switch survive saving`() {
        val xf = com.onesolution.remoteinput.model.ShortcutSet("xf", "X Factor",
            listOf(com.onesolution.remoteinput.model.CustomShortcut("Duplicate", "ctrl+d")))
        val s = com.onesolution.remoteinput.model.AppSettings(shortcutSets = listOf(xf), activeSetId = "xf", showAppShortcuts = false)
        val back = com.onesolution.remoteinput.model.AppSettings.fromJson(org.json.JSONObject(s.toJson().toString()))
        assertEquals(s.shortcutSets, back.shortcutSets)
        assertEquals("X Factor", back.activeSet?.name)
        assertEquals(false, back.showAppShortcuts)
        val none = com.onesolution.remoteinput.model.AppSettings.fromJson(
            org.json.JSONObject(s.copy(activeSetId = null).toJson().toString()))
        assertNull(none.activeSet)                          // "no set chosen" is kept, not reset to General
    }

    @Test fun `key table is consistent`() {
        assertEquals(Keys.all.size, Keys.all.map { it.code }.toSet().size)
        assertEquals(Keys.all.size, Keys.all.map { it.name }.toSet().size)
        val hid = Keys.all.filter { it.hid != 0 }.map { it.hid }
        assertEquals(hid.size, hid.toSet().size)
        assertEquals(30, Keys.code("KEY_A")); assertEquals(0x04, Keys.byName("KEY_A")!!.hid)
        assertEquals(87, Keys.code("KEY_F11")); assertEquals(0x44, Keys.byName("KEY_F11")!!.hid)
        assertEquals(0x62, Keys.byName("KEY_KP0")!!.hid); assertEquals(0x59, Keys.byName("KEY_KP1")!!.hid)
        assertEquals(0xCD, Keys.byCode(MediaAction.PLAY_PAUSE.code)!!.consumer)
    }

    @Test fun `combo parsing`() {
        assertEquals(listOf(Keys.CTRL, Keys.ALT, Keys.code("KEY_T")), Keys.parseCombo("Ctrl+Alt+T"))
        assertEquals(listOf(Keys.SUPER, Keys.code("KEY_PAGEDOWN")), Keys.parseCombo("super+pagedown"))
        assertNull(Keys.parseCombo("ctrl+banana"))
        assertEquals(Keys.code("KEY_1") to true, Keys.forChar('!'))
    }

    @Test fun `wire format matches the server protocol`() {
        val move = InputEvent.Move(12, 8).toJson()!!
        assertEquals(listOf("move", 12, 8), listOf(move.getString("type"), move.getInt("dx"), move.getInt("dy")))
        val sc = InputEvent.Shortcut(listOf(Keys.CTRL, Keys.code("KEY_C"))).toJson()!!
        assertEquals("shortcut", sc.getString("type"))
        assertEquals("""["KEY_LEFTCTRL","KEY_C"]""", sc.getJSONArray("keys").toString())
        val media = InputEvent.Media(MediaAction.PLAY_PAUSE).toJson()!!
        assertEquals("play_pause", media.getString("action"))
    }
}

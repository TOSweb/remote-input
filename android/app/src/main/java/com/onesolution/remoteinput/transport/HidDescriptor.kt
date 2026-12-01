// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.transport

/**
 * HID report descriptor for a combo device: keyboard, 5-button mouse with
 * high-resolution vertical + horizontal wheel, and consumer control (media keys).
 *
 * Report layouts (bytes after the report ID):
 *   ID 1 keyboard  input  : [modifiers, reserved, k1..k6]      8 bytes
 *                  output : [LED bits]                          1 byte
 *   ID 2 mouse     input  : [buttons, x, y, wheel, pan]         5 bytes (signed)
 *                  feature: [resolution multipliers]            1 byte
 *                           bits 0-1 wheel, bits 2-3 pan (0 = off, 1 = x8)
 *   ID 3 consumer  input  : [usage lo, usage hi]                2 bytes
 *
 * The wheel uses a HID Resolution Multiplier: Linux switches it to x8 on
 * connect (SET_REPORT feature), after which each wheel count is 1/8 of a notch,
 * giving smooth scrolling. Hosts that never set it get whole notches.
 */
object HidDescriptor {
    const val ID_KEYBOARD = 1
    const val ID_MOUSE = 2
    const val ID_CONSUMER = 3

    /** Wheel counts per notch once the host enables the resolution multiplier. */
    const val HIRES_DIVISIONS = 8

    val bytes: ByteArray = intArrayOf(
        // ---- Keyboard ----
        0x05, 0x01,        // Usage Page (Generic Desktop)
        0x09, 0x06,        // Usage (Keyboard)
        0xA1, 0x01,        // Collection (Application)
        0x85, ID_KEYBOARD, //   Report ID
        0x05, 0x07,        //   Usage Page (Keyboard/Keypad)
        0x19, 0xE0,        //   Usage Minimum (Left Control)
        0x29, 0xE7,        //   Usage Maximum (Right GUI)
        0x15, 0x00,        //   Logical Minimum (0)
        0x25, 0x01,        //   Logical Maximum (1)
        0x75, 0x01,        //   Report Size (1)
        0x95, 0x08,        //   Report Count (8)
        0x81, 0x02,        //   Input (Data, Var, Abs)      modifier byte
        0x95, 0x01,        //   Report Count (1)
        0x75, 0x08,        //   Report Size (8)
        0x81, 0x01,        //   Input (Const)               reserved byte
        0x95, 0x05,        //   Report Count (5)
        0x75, 0x01,        //   Report Size (1)
        0x05, 0x08,        //   Usage Page (LEDs)
        0x19, 0x01,        //   Usage Minimum (Num Lock)
        0x29, 0x05,        //   Usage Maximum (Kana)
        0x91, 0x02,        //   Output (Data, Var, Abs)     LED bits
        0x95, 0x01,        //   Report Count (1)
        0x75, 0x03,        //   Report Size (3)
        0x91, 0x01,        //   Output (Const)              LED padding
        0x95, 0x06,        //   Report Count (6)
        0x75, 0x08,        //   Report Size (8)
        0x15, 0x00,        //   Logical Minimum (0)
        0x26, 0xFF, 0x00,  //   Logical Maximum (255)
        0x05, 0x07,        //   Usage Page (Keyboard/Keypad)
        0x19, 0x00,        //   Usage Minimum (0)
        0x2A, 0xFF, 0x00,  //   Usage Maximum (255)
        0x81, 0x00,        //   Input (Data, Array)         6 key slots
        0xC0,              // End Collection

        // ---- Mouse ----
        0x05, 0x01,        // Usage Page (Generic Desktop)
        0x09, 0x02,        // Usage (Mouse)
        0xA1, 0x01,        // Collection (Application)
        0x85, ID_MOUSE,    //   Report ID
        0x09, 0x01,        //   Usage (Pointer)
        0xA1, 0x00,        //   Collection (Physical)
        0x05, 0x09,        //     Usage Page (Buttons)
        0x19, 0x01,        //     Usage Minimum (1)
        0x29, 0x05,        //     Usage Maximum (5)
        0x15, 0x00,        //     Logical Minimum (0)
        0x25, 0x01,        //     Logical Maximum (1)
        0x95, 0x05,        //     Report Count (5)
        0x75, 0x01,        //     Report Size (1)
        0x81, 0x02,        //     Input (Data, Var, Abs)
        0x95, 0x01,        //     Report Count (1)
        0x75, 0x03,        //     Report Size (3)
        0x81, 0x01,        //     Input (Const)
        0x05, 0x01,        //     Usage Page (Generic Desktop)
        0x09, 0x30,        //     Usage (X)
        0x09, 0x31,        //     Usage (Y)
        0x15, 0x81,        //     Logical Minimum (-127)
        0x25, 0x7F,        //     Logical Maximum (127)
        0x75, 0x08,        //     Report Size (8)
        0x95, 0x02,        //     Report Count (2)
        0x81, 0x06,        //     Input (Data, Var, Rel)

        0xA1, 0x02,        //     Collection (Logical)        -- vertical wheel
        0x09, 0x48,        //       Usage (Resolution Multiplier)
        0x15, 0x00,        //       Logical Minimum (0)
        0x25, 0x01,        //       Logical Maximum (1)
        0x35, 0x01,        //       Physical Minimum (1)
        0x45, HIRES_DIVISIONS, //   Physical Maximum (8)
        0x75, 0x02,        //       Report Size (2)
        0x95, 0x01,        //       Report Count (1)
        0xB1, 0x02,        //       Feature (Data, Var, Abs)
        0x35, 0x00,        //       Physical Minimum (0)
        0x45, 0x00,        //       Physical Maximum (0)
        0x09, 0x38,        //       Usage (Wheel)
        0x15, 0x81,        //       Logical Minimum (-127)
        0x25, 0x7F,        //       Logical Maximum (127)
        0x75, 0x08,        //       Report Size (8)
        0x95, 0x01,        //       Report Count (1)
        0x81, 0x06,        //       Input (Data, Var, Rel)
        0xC0,              //     End Collection

        0xA1, 0x02,        //     Collection (Logical)        -- horizontal wheel
        0x09, 0x48,        //       Usage (Resolution Multiplier)
        0x15, 0x00,        //       Logical Minimum (0)
        0x25, 0x01,        //       Logical Maximum (1)
        0x35, 0x01,        //       Physical Minimum (1)
        0x45, HIRES_DIVISIONS, //   Physical Maximum (8)
        0x75, 0x02,        //       Report Size (2)
        0x95, 0x01,        //       Report Count (1)
        0xB1, 0x02,        //       Feature (Data, Var, Abs)
        0x35, 0x00,        //       Physical Minimum (0)
        0x45, 0x00,        //       Physical Maximum (0)
        0x75, 0x04,        //       Report Size (4)
        0xB1, 0x01,        //       Feature (Const)             pad feature byte
        0x05, 0x0C,        //       Usage Page (Consumer)
        0x0A, 0x38, 0x02,  //       Usage (AC Pan)
        0x15, 0x81,        //       Logical Minimum (-127)
        0x25, 0x7F,        //       Logical Maximum (127)
        0x75, 0x08,        //       Report Size (8)
        0x95, 0x01,        //       Report Count (1)
        0x81, 0x06,        //       Input (Data, Var, Rel)
        0xC0,              //     End Collection
        0xC0,              //   End Collection (Physical)
        0xC0,              // End Collection (Application)

        // ---- Consumer control ----
        0x05, 0x0C,        // Usage Page (Consumer)
        0x09, 0x01,        // Usage (Consumer Control)
        0xA1, 0x01,        // Collection (Application)
        0x85, ID_CONSUMER, //   Report ID
        0x15, 0x00,        //   Logical Minimum (0)
        0x26, 0xFF, 0x03,  //   Logical Maximum (1023)
        0x19, 0x00,        //   Usage Minimum (0)
        0x2A, 0xFF, 0x03,  //   Usage Maximum (1023)
        0x75, 0x10,        //   Report Size (16)
        0x95, 0x01,        //   Report Count (1)
        0x81, 0x00,        //   Input (Data, Array)
        0xC0,              // End Collection
    ).map { it.toByte() }.toByteArray()
}

/**
 * Pure report-building state, separated from the Android Bluetooth API so it
 * can be unit tested.
 */
class HidReportState {
    var modifiers = 0
        private set
    private val keys = ArrayList<Int>(6)
    var buttons = 0
        private set

    /** Resolution multipliers as set by the host (feature report on ID 2). */
    var hiResWheel = false
    var hiResPan = false

    // Motion waiting to be sent; merged while the radio is busy.
    private var pendX = 0
    private var pendY = 0
    private var pendWheelUnits = 0   // 1/120 notch
    private var pendPanUnits = 0

    /** Updates keyboard state; returns false if the key could not be added (6-key rollover). */
    fun keyboard(hidUsage: Int, modifierBit: Int, pressed: Boolean): Boolean {
        if (modifierBit != 0) {
            modifiers = if (pressed) modifiers or modifierBit else modifiers and modifierBit.inv()
            return true
        }
        if (pressed) {
            if (hidUsage in keys) return true
            if (keys.size >= 6) return false
            keys.add(hidUsage)
        } else {
            keys.remove(hidUsage)
        }
        return true
    }

    fun keyboardReport(): ByteArray = ByteArray(8).also {
        it[0] = modifiers.toByte()
        keys.forEachIndexed { i, k -> it[2 + i] = k.toByte() }
    }

    fun button(bit: Int, pressed: Boolean) {
        buttons = if (pressed) buttons or bit else buttons and bit.inv()
    }

    fun mouseReport(dx: Int, dy: Int, wheel: Int, pan: Int): ByteArray = byteArrayOf(
        buttons.toByte(), clamp(dx), clamp(dy), clamp(wheel), clamp(pan),
    )

    fun addMotion(dx: Int, dy: Int) { pendX += dx; pendY += dy }

    /** [dx]/[dy] in 1/120 notch; positive dy = up, positive dx = right. */
    fun addScroll(dx: Int, dy: Int) { pendWheelUnits += dy; pendPanUnits += dx }

    val hasMotion: Boolean
        get() = pendX != 0 || pendY != 0 ||
            pendWheelUnits / unitsPerCount(hiResWheel) != 0 || pendPanUnits / unitsPerCount(hiResPan) != 0

    /**
     * Turns all pending motion into as few mouse reports as possible (axes are
     * 8-bit, so large moves need several). Sub-count scroll remainders are kept.
     */
    fun drainMotion(): List<ByteArray> {
        val wheelUnit = unitsPerCount(hiResWheel)
        val panUnit = unitsPerCount(hiResPan)
        var wheel = pendWheelUnits / wheelUnit
        var pan = pendPanUnits / panUnit
        pendWheelUnits -= wheel * wheelUnit
        pendPanUnits -= pan * panUnit
        var x = pendX
        var y = pendY
        pendX = 0; pendY = 0
        val out = ArrayList<ByteArray>(1)
        while (x != 0 || y != 0 || wheel != 0 || pan != 0) {
            val sx = x.coerceIn(-127, 127); val sy = y.coerceIn(-127, 127)
            val sw = wheel.coerceIn(-127, 127); val sp = pan.coerceIn(-127, 127)
            out += mouseReport(sx, sy, sw, sp)
            x -= sx; y -= sy; wheel -= sw; pan -= sp
        }
        return out
    }

    /** Feature report for ID 2: current multiplier settings. */
    fun multiplierReport(): ByteArray =
        byteArrayOf(((if (hiResWheel) 0x01 else 0) or (if (hiResPan) 0x04 else 0)).toByte())

    fun setMultipliers(value: Int) {
        hiResWheel = value and 0x03 != 0
        hiResPan = (value shr 2) and 0x03 != 0
    }

    fun clear() {
        modifiers = 0; keys.clear(); buttons = 0
        pendX = 0; pendY = 0; pendWheelUnits = 0; pendPanUnits = 0
    }

    val anyHeld: Boolean get() = modifiers != 0 || keys.isNotEmpty() || buttons != 0

    companion object {
        fun clamp(v: Int): Byte = v.coerceIn(-127, 127).toByte()
        fun consumerReport(usage: Int): ByteArray = byteArrayOf((usage and 0xFF).toByte(), (usage shr 8).toByte())
        private fun unitsPerCount(hiRes: Boolean) = if (hiRes) 120 / HidDescriptor.HIRES_DIVISIONS else 120
    }
}

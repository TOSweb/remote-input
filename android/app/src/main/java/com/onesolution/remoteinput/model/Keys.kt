// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.model

import android.view.KeyEvent as AKey

/**
 * One key, in every coordinate system the app needs.
 *
 * @param name     evdev name, sent over Wi-Fi (must be in the server's allowlist)
 * @param code     Linux evdev key code, the app-internal identifier
 * @param hid      USB HID keyboard usage (page 0x07), 0 if not a keyboard key
 * @param consumer USB HID consumer usage (page 0x0C) for media keys, else 0
 * @param android  Android KeyEvent keycode for physical keyboards, else 0
 */
data class KeyDef(
    val name: String,
    val code: Int,
    val hid: Int,
    val consumer: Int = 0,
    val android: Int = 0,
    val label: String = name.removePrefix("KEY_"),
)

object Keys {
    // Modifier bits in the HID keyboard report.
    const val MOD_LCTRL = 0x01
    const val MOD_LSHIFT = 0x02
    const val MOD_LALT = 0x04
    const val MOD_LMETA = 0x08

    val all: List<KeyDef> = buildList {
        // Letters: evdev codes follow the QWERTY rows, HID usages are alphabetical.
        val evdevLetters = mapOf(
            'Q' to 16, 'W' to 17, 'E' to 18, 'R' to 19, 'T' to 20, 'Y' to 21, 'U' to 22, 'I' to 23,
            'O' to 24, 'P' to 25, 'A' to 30, 'S' to 31, 'D' to 32, 'F' to 33, 'G' to 34, 'H' to 35,
            'J' to 36, 'K' to 37, 'L' to 38, 'Z' to 44, 'X' to 45, 'C' to 46, 'V' to 47, 'B' to 48,
            'N' to 49, 'M' to 50,
        )
        for (c in 'A'..'Z') {
            add(KeyDef("KEY_$c", evdevLetters.getValue(c), 0x04 + (c - 'A'), android = AKey.KEYCODE_A + (c - 'A')))
        }
        // Digits: evdev 1..9 = 2..10, 0 = 11. HID 1..9 = 0x1E..0x26, 0 = 0x27.
        for (d in 1..9) add(KeyDef("KEY_$d", d + 1, 0x1D + d, android = AKey.KEYCODE_0 + d))
        add(KeyDef("KEY_0", 11, 0x27, android = AKey.KEYCODE_0))

        add(KeyDef("KEY_ENTER", 28, 0x28, android = AKey.KEYCODE_ENTER, label = "Enter"))
        add(KeyDef("KEY_ESC", 1, 0x29, android = AKey.KEYCODE_ESCAPE, label = "Esc"))
        add(KeyDef("KEY_BACKSPACE", 14, 0x2A, android = AKey.KEYCODE_DEL, label = "⌫"))
        add(KeyDef("KEY_TAB", 15, 0x2B, android = AKey.KEYCODE_TAB, label = "Tab"))
        add(KeyDef("KEY_SPACE", 57, 0x2C, android = AKey.KEYCODE_SPACE, label = "Space"))
        add(KeyDef("KEY_MINUS", 12, 0x2D, android = AKey.KEYCODE_MINUS, label = "-"))
        add(KeyDef("KEY_EQUAL", 13, 0x2E, android = AKey.KEYCODE_EQUALS, label = "="))
        add(KeyDef("KEY_LEFTBRACE", 26, 0x2F, android = AKey.KEYCODE_LEFT_BRACKET, label = "["))
        add(KeyDef("KEY_RIGHTBRACE", 27, 0x30, android = AKey.KEYCODE_RIGHT_BRACKET, label = "]"))
        add(KeyDef("KEY_BACKSLASH", 43, 0x31, android = AKey.KEYCODE_BACKSLASH, label = "\\"))
        add(KeyDef("KEY_SEMICOLON", 39, 0x33, android = AKey.KEYCODE_SEMICOLON, label = ";"))
        add(KeyDef("KEY_APOSTROPHE", 40, 0x34, android = AKey.KEYCODE_APOSTROPHE, label = "'"))
        add(KeyDef("KEY_GRAVE", 41, 0x35, android = AKey.KEYCODE_GRAVE, label = "`"))
        add(KeyDef("KEY_COMMA", 51, 0x36, android = AKey.KEYCODE_COMMA, label = ","))
        add(KeyDef("KEY_DOT", 52, 0x37, android = AKey.KEYCODE_PERIOD, label = "."))
        add(KeyDef("KEY_SLASH", 53, 0x38, android = AKey.KEYCODE_SLASH, label = "/"))
        add(KeyDef("KEY_CAPSLOCK", 58, 0x39, android = AKey.KEYCODE_CAPS_LOCK, label = "Caps"))

        for (f in 1..12) {
            val evdev = if (f <= 10) 58 + f else 76 + f      // F11 = 87, F12 = 88
            add(KeyDef("KEY_F$f", evdev, 0x39 + f, android = AKey.KEYCODE_F1 + f - 1, label = "F$f"))
        }
        add(KeyDef("KEY_SYSRQ", 99, 0x46, android = AKey.KEYCODE_SYSRQ, label = "PrtSc"))
        add(KeyDef("KEY_SCROLLLOCK", 70, 0x47, android = AKey.KEYCODE_SCROLL_LOCK, label = "ScrLk"))
        add(KeyDef("KEY_PAUSE", 119, 0x48, android = AKey.KEYCODE_BREAK, label = "Pause"))
        add(KeyDef("KEY_INSERT", 110, 0x49, android = AKey.KEYCODE_INSERT, label = "Ins"))
        add(KeyDef("KEY_HOME", 102, 0x4A, android = AKey.KEYCODE_MOVE_HOME, label = "Home"))
        add(KeyDef("KEY_PAGEUP", 104, 0x4B, android = AKey.KEYCODE_PAGE_UP, label = "PgUp"))
        add(KeyDef("KEY_DELETE", 111, 0x4C, android = AKey.KEYCODE_FORWARD_DEL, label = "Del"))
        add(KeyDef("KEY_END", 107, 0x4D, android = AKey.KEYCODE_MOVE_END, label = "End"))
        add(KeyDef("KEY_PAGEDOWN", 109, 0x4E, android = AKey.KEYCODE_PAGE_DOWN, label = "PgDn"))
        add(KeyDef("KEY_RIGHT", 106, 0x4F, android = AKey.KEYCODE_DPAD_RIGHT, label = "→"))
        add(KeyDef("KEY_LEFT", 105, 0x50, android = AKey.KEYCODE_DPAD_LEFT, label = "←"))
        add(KeyDef("KEY_DOWN", 108, 0x51, android = AKey.KEYCODE_DPAD_DOWN, label = "↓"))
        add(KeyDef("KEY_UP", 103, 0x52, android = AKey.KEYCODE_DPAD_UP, label = "↑"))
        add(KeyDef("KEY_NUMLOCK", 69, 0x53, android = AKey.KEYCODE_NUM_LOCK))
        add(KeyDef("KEY_KPSLASH", 98, 0x54, android = AKey.KEYCODE_NUMPAD_DIVIDE))
        add(KeyDef("KEY_KPASTERISK", 55, 0x55, android = AKey.KEYCODE_NUMPAD_MULTIPLY))
        add(KeyDef("KEY_KPMINUS", 74, 0x56, android = AKey.KEYCODE_NUMPAD_SUBTRACT))
        add(KeyDef("KEY_KPPLUS", 78, 0x57, android = AKey.KEYCODE_NUMPAD_ADD))
        add(KeyDef("KEY_KPENTER", 96, 0x58, android = AKey.KEYCODE_NUMPAD_ENTER))
        val kpEvdev = intArrayOf(82, 79, 80, 81, 75, 76, 77, 71, 72, 73)   // KP0..KP9
        for (d in 0..9) {
            add(KeyDef("KEY_KP$d", kpEvdev[d], if (d == 0) 0x62 else 0x58 + d, android = AKey.KEYCODE_NUMPAD_0 + d))
        }
        add(KeyDef("KEY_KPDOT", 83, 0x63, android = AKey.KEYCODE_NUMPAD_DOT))
        add(KeyDef("KEY_102ND", 86, 0x64))
        add(KeyDef("KEY_COMPOSE", 127, 0x65, android = AKey.KEYCODE_MENU, label = "Menu"))

        // Modifiers: HID usages 0xE0-0xE7 become bits in the report's modifier byte.
        add(KeyDef("KEY_LEFTCTRL", 29, 0xE0, android = AKey.KEYCODE_CTRL_LEFT, label = "Ctrl"))
        add(KeyDef("KEY_LEFTSHIFT", 42, 0xE1, android = AKey.KEYCODE_SHIFT_LEFT, label = "Shift"))
        add(KeyDef("KEY_LEFTALT", 56, 0xE2, android = AKey.KEYCODE_ALT_LEFT, label = "Alt"))
        add(KeyDef("KEY_LEFTMETA", 125, 0xE3, android = AKey.KEYCODE_META_LEFT, label = "Super"))
        add(KeyDef("KEY_RIGHTCTRL", 97, 0xE4, android = AKey.KEYCODE_CTRL_RIGHT))
        add(KeyDef("KEY_RIGHTSHIFT", 54, 0xE5, android = AKey.KEYCODE_SHIFT_RIGHT))
        add(KeyDef("KEY_RIGHTALT", 100, 0xE6, android = AKey.KEYCODE_ALT_RIGHT))
        add(KeyDef("KEY_RIGHTMETA", 126, 0xE7, android = AKey.KEYCODE_META_RIGHT))

        // Media: sent as Consumer Control reports over Bluetooth.
        add(KeyDef("KEY_PLAYPAUSE", 164, 0, consumer = 0xCD, android = AKey.KEYCODE_MEDIA_PLAY_PAUSE))
        add(KeyDef("KEY_NEXTSONG", 163, 0, consumer = 0xB5, android = AKey.KEYCODE_MEDIA_NEXT))
        add(KeyDef("KEY_PREVIOUSSONG", 165, 0, consumer = 0xB6, android = AKey.KEYCODE_MEDIA_PREVIOUS))
        add(KeyDef("KEY_STOPCD", 166, 0, consumer = 0xB7, android = AKey.KEYCODE_MEDIA_STOP))
        add(KeyDef("KEY_MUTE", 113, 0, consumer = 0xE2))
        add(KeyDef("KEY_VOLUMEUP", 115, 0, consumer = 0xE9))
        add(KeyDef("KEY_VOLUMEDOWN", 114, 0, consumer = 0xEA))
    }

    private val byCodeMap = all.associateBy { it.code }
    private val byNameMap = all.associateBy { it.name }
    private val byAndroidMap = all.filter { it.android != 0 }.associateBy { it.android }

    fun byCode(code: Int): KeyDef? = byCodeMap[code]
    fun byName(name: String): KeyDef? = byNameMap[name]
    fun byAndroid(keyCode: Int): KeyDef? = byAndroidMap[keyCode]
    fun code(name: String): Int = byNameMap.getValue(name).code

    val CTRL = code("KEY_LEFTCTRL")
    val SHIFT = code("KEY_LEFTSHIFT")
    val ALT = code("KEY_LEFTALT")
    val SUPER = code("KEY_LEFTMETA")
    val BACKSPACE = code("KEY_BACKSPACE")
    val ENTER = code("KEY_ENTER")

    /** HID modifier bit for a modifier key, or 0. */
    fun modifierBit(def: KeyDef): Int =
        if (def.hid in 0xE0..0xE7) 1 shl (def.hid - 0xE0) else 0

    // -- US-layout character map, mirrors CHAR_MAP in the server's protocol.py --

    private val charMap: Map<Char, Pair<Int, Boolean>> = buildMap {
        for (c in 'a'..'z') {
            put(c, code("KEY_${c.uppercaseChar()}") to false)
            put(c.uppercaseChar(), code("KEY_${c.uppercaseChar()}") to true)
        }
        for (d in '0'..'9') put(d, code("KEY_$d") to false)
        ")!@#$%^&*(".forEachIndexed { i, c -> put(c, code("KEY_$i") to true) }
        listOf(
            Triple("KEY_MINUS", '-', '_'), Triple("KEY_EQUAL", '=', '+'),
            Triple("KEY_LEFTBRACE", '[', '{'), Triple("KEY_RIGHTBRACE", ']', '}'),
            Triple("KEY_BACKSLASH", '\\', '|'), Triple("KEY_SEMICOLON", ';', ':'),
            Triple("KEY_APOSTROPHE", '\'', '"'), Triple("KEY_GRAVE", '`', '~'),
            Triple("KEY_COMMA", ',', '<'), Triple("KEY_DOT", '.', '>'),
            Triple("KEY_SLASH", '/', '?'),
        ).forEach { (k, plain, shifted) ->
            put(plain, code(k) to false)
            put(shifted, code(k) to true)
        }
        put(' ', code("KEY_SPACE") to false)
        put('\n', ENTER to false)
        put('\t', code("KEY_TAB") to false)
    }

    /** (evdev code, needs shift) for a character on a US layout, or null. */
    fun forChar(c: Char): Pair<Int, Boolean>? = charMap[c]

    /** Parses "ctrl+shift+t", "super", "alt+f4" into evdev codes. Null if any part is unknown. */
    fun parseCombo(combo: String): List<Int>? = combo.split('+')
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .map { part ->
            when (part) {
                "ctrl", "control" -> CTRL
                "shift" -> SHIFT
                "alt" -> ALT
                "super", "meta", "win", "cmd" -> SUPER
                "esc", "escape" -> code("KEY_ESC")
                "enter", "return" -> ENTER
                "del", "delete" -> code("KEY_DELETE")
                "bksp", "backspace" -> BACKSPACE
                "pgup", "pageup" -> code("KEY_PAGEUP")
                "pgdn", "pagedown" -> code("KEY_PAGEDOWN")
                "prtsc", "print" -> code("KEY_SYSRQ")
                else -> byName("KEY_${part.uppercase()}")?.code
                    ?: part.singleOrNull()?.let { forChar(it)?.first }
                    ?: return null
            }
        }
        .takeIf { it.isNotEmpty() }
}

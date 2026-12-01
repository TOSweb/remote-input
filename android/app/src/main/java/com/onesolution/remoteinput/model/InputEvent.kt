// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * The shared input-event model. Controllers produce these, every transport
 * consumes them: Wi-Fi serialises them to the JSON protocol, Bluetooth turns
 * them into HID reports.
 */
sealed interface InputEvent {
    data class Move(val dx: Int, val dy: Int) : InputEvent
    data class Button(val button: MouseButton, val pressed: Boolean) : InputEvent
    data class Click(val button: MouseButton, val count: Int = 1) : InputEvent

    /** Units are 1/120 of a wheel notch. Positive dy scrolls up, positive dx scrolls right. */
    data class Scroll(val dx: Int, val dy: Int) : InputEvent

    /** [code] is a Linux evdev key code (see [Keys]). */
    data class Key(val code: Int, val pressed: Boolean) : InputEvent
    data class Shortcut(val codes: List<Int>) : InputEvent
    data class Text(val value: String) : InputEvent
    data class Media(val action: MediaAction) : InputEvent
    data class Presentation(val action: PresentationAction) : InputEvent
    /** Skip within the playing media; negative = back. */
    data class Seek(val seconds: Int) : InputEvent
    data object ReleaseAll : InputEvent

    /** Wire format for the Wi-Fi server. Returns null for unknown key codes. */
    fun toJson(): JSONObject? = when (this) {
        is Move -> JSONObject().put("type", "move").put("dx", dx).put("dy", dy)
        is Button -> JSONObject().put("type", "button").put("button", button.wire).put("pressed", pressed)
        is Click -> JSONObject().put("type", "click").put("button", button.wire).put("count", count)
        is Scroll -> JSONObject().put("type", "scroll").put("dx", dx).put("dy", dy).put("hires", true)
        is Key -> Keys.byCode(code)?.let {
            JSONObject().put("type", "key").put("key", it.name).put("pressed", pressed)
        }
        is Shortcut -> codes.map { Keys.byCode(it)?.name ?: return null }.let {
            JSONObject().put("type", "shortcut").put("keys", JSONArray(it))
        }
        is Text -> JSONObject().put("type", "text").put("value", value)
        is Media -> JSONObject().put("type", "media").put("action", action.wire)
        is Presentation -> JSONObject().put("type", "presentation").put("action", action.wire)
        is Seek -> JSONObject().put("type", "seek").put("seconds", seconds)
        ReleaseAll -> JSONObject().put("type", "release_all")
    }
}

enum class MouseButton(val wire: String, val hidBit: Int) {
    LEFT("left", 0x01), RIGHT("right", 0x02), MIDDLE("middle", 0x04),
    BACK("back", 0x08), FORWARD("forward", 0x10);

    companion object {
        fun fromWire(name: String) = entries.firstOrNull { it.wire == name } ?: LEFT
    }
}

enum class MediaAction(val wire: String, val label: String, val keyName: String) {
    PLAY_PAUSE("play_pause", "Play / Pause", "KEY_PLAYPAUSE"),
    NEXT("next", "Next track", "KEY_NEXTSONG"),
    PREVIOUS("previous", "Previous track", "KEY_PREVIOUSSONG"),
    STOP("stop", "Stop", "KEY_STOPCD"),
    VOLUME_UP("volume_up", "Volume up", "KEY_VOLUMEUP"),
    VOLUME_DOWN("volume_down", "Volume down", "KEY_VOLUMEDOWN"),
    MUTE("mute", "Mute", "KEY_MUTE");

    val code: Int get() = Keys.byName(keyName)!!.code
}

/** Mappings follow LibreOffice Impress (same keys as the server's protocol.py). */
enum class PresentationAction(val wire: String, val label: String, val keyNames: List<String>) {
    NEXT("next", "Next slide", listOf("KEY_RIGHT")),
    PREVIOUS("previous", "Previous slide", listOf("KEY_LEFT")),
    START("start", "Start", listOf("KEY_F5")),
    START_CURRENT("start_current", "From current", listOf("KEY_LEFTSHIFT", "KEY_F5")),
    EXIT("exit", "Exit", listOf("KEY_ESC")),
    BLACK("black", "Black", listOf("KEY_B")),
    WHITE("white", "White", listOf("KEY_W"));

    val codes: List<Int> get() = keyNames.map { Keys.byName(it)!!.code }
}

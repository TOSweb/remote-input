// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.model

import org.json.JSONArray
import org.json.JSONObject

/** A paired Ubuntu computer reachable over Wi-Fi. Stored encrypted (see ProfileStore). */
data class ComputerProfile(
    val id: String,
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val tls: Boolean,
    val token: String,
    /** SHA-256 of the server's TLS certificate (hex). Connections with any other cert are refused. */
    val fingerprint: String?,
    val lastUsed: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("hosts", JSONArray(hosts)).put("port", port)
        .put("tls", tls).put("token", token).put("fingerprint", fingerprint ?: JSONObject.NULL)
        .put("lastUsed", lastUsed)

    companion object {
        fun fromJson(o: JSONObject) = ComputerProfile(
            id = o.getString("id"),
            name = o.getString("name"),
            hosts = o.getJSONArray("hosts").let { a -> List(a.length()) { a.getString(it) } },
            port = o.getInt("port"),
            tls = o.getBoolean("tls"),
            token = o.getString("token"),
            fingerprint = o.optString("fingerprint").takeIf { it.isNotEmpty() && it != "null" },
            lastUsed = o.optLong("lastUsed"),
        )
    }
}

/** What a three-finger swipe does. Every action is either a key combo or a media key. */
enum class GestureAction(val label: String, val combo: String?) {
    NONE("Nothing", null),
    WORKSPACE_NEXT("Next workspace", "super+pagedown"),
    WORKSPACE_PREV("Previous workspace", "super+pageup"),
    ACTIVITIES("Search / overview", "super"),
    SHOW_APPS("Show apps", "super+a"),
    SHOW_DESKTOP("Show desktop", "super+d"),
    SWITCH_APP("Switch app", "alt+tab"),
    BROWSER_BACK("Back", "alt+left"),
    BROWSER_FORWARD("Forward", "alt+right"),
    NEXT_SLIDE("Next slide", "right"),
    PREVIOUS_SLIDE("Previous slide", "left"),
    PLAY_PAUSE("Play / Pause", "playpause"),
    NEXT_TRACK("Next track", "nextsong"),
    PREVIOUS_TRACK("Previous track", "previoussong"),
    VOLUME_UP("Volume up", "volumeup"),
    VOLUME_DOWN("Volume down", "volumedown"),
}

enum class SwipeDirection { LEFT, RIGHT, UP, DOWN }

data class CustomShortcut(val label: String, val combo: String) {
    fun toJson(): JSONObject = JSONObject().put("label", label).put("combo", combo)

    companion object {
        fun fromJson(o: JSONObject) = CustomShortcut(o.getString("label"), o.getString("combo"))
    }
}

/** Shortcuts for one app (e.g. "X Factor"), switched manually from the shortcut row. */
data class ShortcutSet(val id: String, val name: String, val shortcuts: List<CustomShortcut>) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name)
        .put("shortcuts", JSONArray(shortcuts.map { it.toJson() }))

    companion object {
        fun fromJson(o: JSONObject) = ShortcutSet(
            id = o.getString("id"),
            name = o.getString("name"),
            shortcuts = o.optJSONArray("shortcuts")?.let { a -> List(a.length()) { CustomShortcut.fromJson(a.getJSONObject(it)) } }
                .orEmpty(),
        )

        val GENERAL = ShortcutSet(
            "general", "General",
            listOf(
                CustomShortcut("Terminal", "ctrl+alt+t"),
                CustomShortcut("Close window", "alt+f4"),
                CustomShortcut("New tab", "ctrl+t"),
            ),
        )
    }
}

enum class TransportKind { WIFI, BLUETOOTH }

data class AppSettings(
    val sensitivity: Float = 1.4f,
    val acceleration: Boolean = true,
    val scrollSpeed: Float = 1.0f,
    val naturalScroll: Boolean = true,
    val tapToClick: Boolean = true,
    val pinchToZoom: Boolean = true,
    val haptics: Boolean = true,
    val keepScreenOn: Boolean = true,
    val volumeKeysForSlides: Boolean = true,
    /** Media tab skip buttons: seconds per press (5 or 10). */
    val skipSeconds: Int = 10,
    val swipe: Map<SwipeDirection, GestureAction> = mapOf(
        SwipeDirection.LEFT to GestureAction.WORKSPACE_NEXT,
        SwipeDirection.RIGHT to GestureAction.WORKSPACE_PREV,
        SwipeDirection.UP to GestureAction.ACTIVITIES,
        SwipeDirection.DOWN to GestureAction.SHOW_DESKTOP,
    ),
    val shortcutSets: List<ShortcutSet> = listOf(ShortcutSet.GENERAL),
    /** The set shown in the shortcut row; null = built-in shortcuts only. */
    val activeSetId: String? = ShortcutSet.GENERAL.id,
    /** Shortcut row shows the app set (true) or the built-in system shortcuts (false). */
    val showAppShortcuts: Boolean = true,
    val lastTransport: TransportKind = TransportKind.WIFI,
    val lastProfileId: String? = null,
    val lastBluetoothAddress: String? = null,
) {
    val activeSet: ShortcutSet? get() = shortcutSets.firstOrNull { it.id == activeSetId }

    fun toJson(): JSONObject = JSONObject()
        .put("sensitivity", sensitivity.toDouble())
        .put("acceleration", acceleration)
        .put("scrollSpeed", scrollSpeed.toDouble())
        .put("naturalScroll", naturalScroll)
        .put("tapToClick", tapToClick)
        .put("pinchToZoom", pinchToZoom)
        .put("haptics", haptics)
        .put("keepScreenOn", keepScreenOn)
        .put("volumeKeysForSlides", volumeKeysForSlides)
        .put("skipSeconds", skipSeconds)
        .put("swipe", JSONObject().apply { swipe.forEach { (d, a) -> put(d.name, a.name) } })
        .put("shortcutSets", JSONArray(shortcutSets.map { it.toJson() }))
        .put("activeSetId", activeSetId ?: JSONObject.NULL)
        .put("showAppShortcuts", showAppShortcuts)
        .put("lastTransport", lastTransport.name)
        .put("lastProfileId", lastProfileId ?: JSONObject.NULL)
        .put("lastBluetoothAddress", lastBluetoothAddress ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): AppSettings {
            val d = AppSettings()
            fun str(k: String) = o.optString(k).takeIf { it.isNotEmpty() && it != "null" }
            return AppSettings(
                sensitivity = o.optDouble("sensitivity", d.sensitivity.toDouble()).toFloat(),
                acceleration = o.optBoolean("acceleration", d.acceleration),
                scrollSpeed = o.optDouble("scrollSpeed", d.scrollSpeed.toDouble()).toFloat(),
                naturalScroll = o.optBoolean("naturalScroll", d.naturalScroll),
                tapToClick = o.optBoolean("tapToClick", d.tapToClick),
                pinchToZoom = o.optBoolean("pinchToZoom", d.pinchToZoom),
                haptics = o.optBoolean("haptics", d.haptics),
                keepScreenOn = o.optBoolean("keepScreenOn", d.keepScreenOn),
                volumeKeysForSlides = o.optBoolean("volumeKeysForSlides", d.volumeKeysForSlides),
                skipSeconds = o.optInt("skipSeconds", d.skipSeconds).takeIf { it == 5 || it == 10 } ?: d.skipSeconds,
                swipe = o.optJSONObject("swipe")?.let { s ->
                    SwipeDirection.entries.associateWith { dir ->
                        runCatching { GestureAction.valueOf(s.getString(dir.name)) }
                            .getOrDefault(d.swipe.getValue(dir))
                    }
                } ?: d.swipe,
                shortcutSets = o.optJSONArray("shortcutSets")?.let { a -> List(a.length()) { ShortcutSet.fromJson(a.getJSONObject(it)) } }
                    // Before shortcut sets existed: the custom shortcuts become the "General" set.
                    ?: o.optJSONArray("shortcuts")?.let { a ->
                        listOf(ShortcutSet.GENERAL.copy(shortcuts = List(a.length()) { CustomShortcut.fromJson(a.getJSONObject(it)) }))
                    }
                    ?: d.shortcutSets,
                activeSetId = if (o.has("activeSetId")) str("activeSetId") else d.activeSetId,
                showAppShortcuts = o.optBoolean("showAppShortcuts", d.showAppShortcuts),
                lastTransport = runCatching { TransportKind.valueOf(o.getString("lastTransport")) }.getOrDefault(d.lastTransport),
                lastProfileId = str("lastProfileId"),
                lastBluetoothAddress = str("lastBluetoothAddress"),
            )
        }
    }
}

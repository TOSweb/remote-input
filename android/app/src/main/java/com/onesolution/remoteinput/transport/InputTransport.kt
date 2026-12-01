// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.transport

import com.onesolution.remoteinput.model.InputEvent
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.model.MediaAction
import com.onesolution.remoteinput.model.MouseButton
import com.onesolution.remoteinput.model.PresentationAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, FAILED }

data class TransportStatus(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val target: String? = null,
    val message: String? = null,
    val latencyMs: Long? = null,
)

/**
 * Everything the UI and input controllers know about a connection.
 * Implemented by [WifiTransport] and [BluetoothHidTransport]; the UI never
 * sees which one is active.
 */
interface InputTransport {
    val status: StateFlow<TransportStatus>

    suspend fun connect()
    suspend fun disconnect()

    fun moveMouse(dx: Int, dy: Int)
    fun mouseButton(button: String, pressed: Boolean)

    /** Units are 1/120 of a wheel notch; positive dy scrolls up, positive dx scrolls right. */
    fun scroll(dx: Int, dy: Int)

    /** [code] is a Linux evdev key code. */
    fun key(code: Int, pressed: Boolean)
    fun text(value: String)

    // -- composites with sensible defaults; transports may override ---------

    fun click(button: String, count: Int = 1) = repeat(count) {
        mouseButton(button, true)
        mouseButton(button, false)
    }

    fun shortcut(codes: List<Int>) {
        codes.forEach { key(it, true) }
        codes.asReversed().forEach { key(it, false) }
    }

    fun media(action: MediaAction) = shortcut(listOf(action.code))
    fun presentation(action: PresentationAction) = shortcut(action.codes)

    /**
     * Skips within the playing media. Default (Bluetooth, no server): the
     * arrow key most players use; the app decides the step. Wi-Fi overrides it
     * with an exact seek through the server.
     */
    fun seek(seconds: Int) = shortcut(listOf(Keys.code(if (seconds > 0) "KEY_RIGHT" else "KEY_LEFT")))
    fun releaseAll()

    /** Single entry point for the shared event model. */
    fun send(event: InputEvent) = when (event) {
        is InputEvent.Move -> moveMouse(event.dx, event.dy)
        is InputEvent.Button -> mouseButton(event.button.wire, event.pressed)
        is InputEvent.Click -> click(event.button.wire, event.count)
        is InputEvent.Scroll -> scroll(event.dx, event.dy)
        is InputEvent.Key -> key(event.code, event.pressed)
        is InputEvent.Shortcut -> shortcut(event.codes)
        is InputEvent.Text -> text(event.value)
        is InputEvent.Media -> media(event.action)
        is InputEvent.Presentation -> presentation(event.action)
        is InputEvent.Seek -> seek(event.seconds)
        InputEvent.ReleaseAll -> releaseAll()
    }
}

/**
 * Stable handle the controllers hold. Forwards to whichever transport is
 * active; events are dropped while nothing is connected.
 */
class ActiveTransport : InputTransport {
    @Volatile var delegate: InputTransport? = null
    private val idle = MutableStateFlow(TransportStatus())
    override val status: StateFlow<TransportStatus> get() = delegate?.status ?: idle.asStateFlow()

    private inline fun live(block: InputTransport.() -> Unit) {
        val d = delegate ?: return
        if (d.status.value.state == ConnectionState.CONNECTED) d.block()
    }

    override suspend fun connect() { delegate?.connect() }
    override suspend fun disconnect() { delegate?.disconnect() }
    override fun moveMouse(dx: Int, dy: Int) = live { moveMouse(dx, dy) }
    override fun mouseButton(button: String, pressed: Boolean) = live { mouseButton(button, pressed) }
    override fun scroll(dx: Int, dy: Int) = live { scroll(dx, dy) }
    override fun key(code: Int, pressed: Boolean) = live { key(code, pressed) }
    override fun text(value: String) = live { text(value) }
    override fun click(button: String, count: Int) = live { click(button, count) }
    override fun shortcut(codes: List<Int>) = live { shortcut(codes) }
    override fun media(action: MediaAction) = live { media(action) }
    override fun presentation(action: PresentationAction) = live { presentation(action) }
    override fun seek(seconds: Int) = live { seek(seconds) }
    override fun releaseAll() = live { releaseAll() }
}

internal fun buttonOf(name: String) = MouseButton.fromWire(name)

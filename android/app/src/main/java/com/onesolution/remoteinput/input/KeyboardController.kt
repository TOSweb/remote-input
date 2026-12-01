// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.input

import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.transport.InputTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Modifier(val code: Int, val label: String) {
    CTRL(Keys.CTRL, "Ctrl"), ALT(Keys.ALT, "Alt"), SHIFT(Keys.SHIFT, "Shift"), SUPER(Keys.SUPER, "Super")
}

/**
 * Keyboard logic shared by the on-screen keys, the Android soft keyboard and
 * physical keyboards.
 *
 * Modifiers are "sticky": tap Ctrl, then type C → Ctrl+C is sent and Ctrl
 * clears. Tapping a modifier twice locks it until tapped again.
 */
class KeyboardController(private val transport: InputTransport) {
    data class ModifierState(val armed: Set<Modifier> = emptySet(), val locked: Set<Modifier> = emptySet()) {
        val active get() = armed + locked
    }

    private val _modifiers = MutableStateFlow(ModifierState())
    val modifiers: StateFlow<ModifierState> = _modifiers.asStateFlow()

    fun toggleModifier(m: Modifier) {
        val s = _modifiers.value
        _modifiers.value = when (m) {
            in s.locked -> s.copy(locked = s.locked - m)
            in s.armed -> s.copy(armed = s.armed - m, locked = s.locked + m)
            else -> s.copy(armed = s.armed + m)
        }
    }

    private fun consumeModifiers(): List<Int> {
        val s = _modifiers.value
        _modifiers.value = s.copy(armed = emptySet())
        return Modifier.entries.filter { it in s.active }.map { it.code }
    }

    /** Taps a key, combined with any active modifiers. */
    fun tap(code: Int) = transport.shortcut(consumeModifiers() + code)

    /** Text from the soft keyboard. With modifiers active, a single char becomes a shortcut. */
    fun type(text: String) {
        if (text.isEmpty()) return
        if (_modifiers.value.active.isNotEmpty() && text.length == 1) {
            val mapped = Keys.forChar(text[0].lowercaseChar())
            if (mapped != null) {
                val mods = consumeModifiers()
                val shift = if (text[0].isUpperCase() && Keys.SHIFT !in mods) listOf(Keys.SHIFT) else emptyList()
                transport.shortcut(mods + shift + mapped.first)
                return
            }
        }
        transport.text(text)
    }

    fun backspace(count: Int = 1) = repeat(count) { tap(Keys.BACKSPACE) }

    /**
     * Presses a key and keeps it down (with any sticky modifiers) until
     * [release] is called with the returned token, so holding an on-screen key
     * auto-repeats on the computer exactly like a physical key.
     */
    fun press(code: Int): List<Int> {
        val held = consumeModifiers() + code
        held.forEach { transport.key(it, true) }
        return held
    }

    fun release(held: List<Int>) = held.asReversed().forEach { transport.key(it, false) }

    fun shortcut(codes: List<Int>) = transport.shortcut(codes)

    fun shortcut(combo: String): Boolean {
        val codes = Keys.parseCombo(combo) ?: return false
        transport.shortcut(codes)
        return true
    }

    /** Physical keyboard key. Returns true if it was forwarded. */
    fun physicalKey(androidKeyCode: Int, down: Boolean): Boolean {
        val def = Keys.byAndroid(androidKeyCode) ?: return false
        transport.key(def.code, down)
        return true
    }
}

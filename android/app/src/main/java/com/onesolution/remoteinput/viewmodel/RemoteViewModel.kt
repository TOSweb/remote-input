// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onesolution.remoteinput.RemoteInputApp
import com.onesolution.remoteinput.discovery.DeviceDiscovery
import com.onesolution.remoteinput.discovery.DiscoveredServer
import com.onesolution.remoteinput.input.GestureController
import com.onesolution.remoteinput.input.KeyboardController
import com.onesolution.remoteinput.input.MediaController
import com.onesolution.remoteinput.input.MouseController
import com.onesolution.remoteinput.input.SlideHaptics
import com.onesolution.remoteinput.model.AppSettings
import com.onesolution.remoteinput.model.ComputerProfile
import com.onesolution.remoteinput.model.GestureAction
import com.onesolution.remoteinput.model.MediaAction
import com.onesolution.remoteinput.model.PresentationAction
import com.onesolution.remoteinput.model.ShortcutSet
import com.onesolution.remoteinput.model.SwipeDirection
import com.onesolution.remoteinput.model.TransportKind
import com.onesolution.remoteinput.transport.BluetoothHidTransport
import com.onesolution.remoteinput.transport.ConnectionState
import com.onesolution.remoteinput.transport.TransportStatus
import com.onesolution.remoteinput.transport.WifiTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Tab { TOUCHPAD, KEYBOARD, MEDIA, SLIDES }

sealed interface PairingState {
    data object Idle : PairingState
    data object Working : PairingState
    data class Failed(val message: String) : PairingState
    /** Trust-on-first-use: show the fingerprint so the user can compare it with the terminal. */
    data class Paired(val profile: ComputerProfile) : PairingState
}

class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val manager = (app as RemoteInputApp).connections
    private val discovery = DeviceDiscovery(app)

    val settings: StateFlow<AppSettings> = manager.settings.settings
    val profiles: StateFlow<List<ComputerProfile>> = manager.profiles.profiles
    val status: StateFlow<TransportStatus> = manager.status
    val transportKind: StateFlow<TransportKind?> = manager.kind
    val discovered: StateFlow<List<DiscoveredServer>> = discovery.servers

    val tab = MutableStateFlow(Tab.TOUCHPAD)

    /** A remoteinput://pair link opened from outside the app, waiting for the user to confirm. */
    data class PairLink(val raw: String, val name: String, val address: String)
    private val _pendingLink = MutableStateFlow<PairLink?>(null)
    val pendingLink: StateFlow<PairLink?> = _pendingLink.asStateFlow()

    fun handleLink(raw: String?) {
        if (raw == null || !raw.startsWith("remoteinput://pair")) return
        val uri = Uri.parse(raw)
        val host = uri.getQueryParameter("h")?.substringBefore(',') ?: "?"
        _pendingLink.value = PairLink(
            raw = raw,
            name = uri.getQueryParameter("n") ?: host,
            address = "$host · port ${uri.getQueryParameter("p") ?: "?"}",
        )
    }

    fun confirmLink(accept: Boolean) {
        val link = _pendingLink.value ?: return
        _pendingLink.value = null
        if (accept) pairFromQr(link.raw)
    }

    private val _pairing = MutableStateFlow<PairingState>(PairingState.Idle)
    val pairing: StateFlow<PairingState> = _pairing.asStateFlow()

    val mouse = MouseController(manager.transport) { settings.value }
    val keyboard = KeyboardController(manager.transport)
    val media = MediaController(manager.transport)

    fun gestures(scope: CoroutineScope, onFeedback: (GestureController.Feedback) -> Unit) =
        GestureController(mouse, { settings.value }, scope, ::runSwipe, onFeedback)

    private fun runSwipe(direction: SwipeDirection) = runAction(settings.value.swipe[direction] ?: GestureAction.NONE)

    fun runAction(action: GestureAction) {
        val combo = action.combo ?: return
        keyboard.shortcut(combo)
    }

    // -- connection -----------------------------------------------------------

    /** Reconnects to the last used computer on launch, if nothing is active yet. */
    fun autoConnect() {
        if (manager.isActive) return
        val s = settings.value
        when (s.lastTransport) {
            TransportKind.WIFI -> manager.profiles.get(s.lastProfileId)?.let(manager::connectWifi)
            TransportKind.BLUETOOTH -> {
                // Only when already allowed and Bluetooth is on: never prompt at launch.
                val app = getApplication<Application>()
                val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                val address = s.lastBluetoothAddress
                if (allowed && address != null && BluetoothHidTransport.isBluetoothOn(app)) manager.connectBluetooth(address)
            }
        }
    }

    fun connect(profile: ComputerProfile) = manager.connectWifi(profile)
    fun connectBluetooth(address: String?) = manager.connectBluetooth(address)
    fun disconnect() { manager.disconnect() }

    /**
     * Quit: disconnect cleanly (the computer sees the phone leave; held keys are
     * released), wait for that to finish, then [close] the app.
     */
    fun quit(close: () -> Unit) {
        manager.scope.launch {
            withTimeoutOrNull(4000) { manager.disconnect().join() }
            close()
        }
    }

    fun forget(profile: ComputerProfile) {
        if (settings.value.lastProfileId == profile.id) disconnect()
        manager.profiles.remove(profile.id)
    }

    fun bondedComputers() = BluetoothHidTransport.bondedComputers(getApplication())

    fun startDiscovery() = discovery.start()
    fun stopDiscovery() = discovery.stop()

    // -- pairing --------------------------------------------------------------

    fun pair(server: DiscoveredServer, pin: String) =
        pair(listOf(server.host), server.port, server.tls, pin, server.fingerprint, server.displayName, tofu = server.fingerprint == null)

    fun pairManually(host: String, port: Int, pin: String) =
        pair(listOf(host.trim()), port, tls = true, pin = pin, fingerprint = null, name = null, tofu = true)

    /** Parses `remoteinput://pair?h=…&p=…&pin=…&fp=…&n=…&tls=1` printed by `server.py pair`. */
    fun pairFromQr(raw: String) {
        val uri = Uri.parse(raw)
        val hosts = uri.getQueryParameter("h")?.split(',')?.filter { it.isNotBlank() }.orEmpty()
        val pin = uri.getQueryParameter("pin")
        if (uri.scheme != "remoteinput" || hosts.isEmpty() || pin == null) {
            _pairing.value = PairingState.Failed("That QR code isn't a Remote Input pairing code")
            return
        }
        pair(
            hosts, uri.getQueryParameter("p")?.toIntOrNull() ?: run {
                _pairing.value = PairingState.Failed("That QR code has no port. Make a new one on the computer.")
                return
            },
            uri.getQueryParameter("tls") != "0", pin, uri.getQueryParameter("fp"), uri.getQueryParameter("n"),
            tofu = false,
        )
    }

    private fun pair(
        hosts: List<String>, port: Int, tls: Boolean, pin: String,
        fingerprint: String?, name: String?, tofu: Boolean,
    ) {
        _pairing.value = PairingState.Working
        viewModelScope.launch {
            _pairing.value = try {
                val profile = WifiTransport.pair(
                    hosts, port, tls, pin.filter(Char::isDigit), fingerprint,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(), displayName = name,
                )
                manager.profiles.upsert(profile)
                manager.connectWifi(profile)
                if (tofu) PairingState.Paired(profile) else PairingState.Idle
            } catch (e: SecurityException) {
                PairingState.Failed(e.message ?: "Pairing refused")
            } catch (e: Exception) {
                PairingState.Failed("Couldn't reach the computer. Is the server running and on the same Wi-Fi?")
            }
        }
    }

    fun dismissPairing() { _pairing.value = PairingState.Idle }

    fun reportPairingError(message: String) { _pairing.value = PairingState.Failed(message) }

    // -- shortcut sets ----------------------------------------------------------

    /** True while the "Shortcut sets" screen is open (opened from the shortcut row or Settings). */
    val showShortcutSets = MutableStateFlow(false)

    fun selectShortcutSet(id: String?) = updateSettings { it.copy(activeSetId = id) }

    /** Adds or replaces a set (matched by id). */
    fun saveShortcutSet(set: ShortcutSet) = updateSettings { s ->
        val exists = s.shortcutSets.any { it.id == set.id }
        s.copy(shortcutSets = if (exists) s.shortcutSets.map { if (it.id == set.id) set else it } else s.shortcutSets + set)
    }

    fun deleteShortcutSet(id: String) = updateSettings { s ->
        s.copy(
            shortcutSets = s.shortcutSets.filterNot { it.id == id },
            activeSetId = if (s.activeSetId == id) null else s.activeSetId,
        )
    }

    // -- settings -------------------------------------------------------------

    fun updateSettings(transform: (AppSettings) -> AppSettings) = manager.settings.update(transform)

    /** Hardware volume keys as slide clicker while on the Slides tab. */
    private val slideHaptics = SlideHaptics(app)

    /** Slide control from the Slides tab or the volume keys, with haptic confirmation. */
    fun slide(action: PresentationAction) {
        media.presentation(action)
        if (settings.value.haptics) slideHaptics.play(action)
    }

    fun volumeKeyForSlides(up: Boolean) = slide(if (up) PresentationAction.PREVIOUS else PresentationAction.NEXT)

    fun media(action: MediaAction) = media.media(action)

    /** Media tab skip buttons: back/forward by the seconds chosen in Settings. */
    fun skip(forward: Boolean) = media.seek(if (forward) settings.value.skipSeconds else -settings.value.skipSeconds)

    val isConnected: Boolean get() = status.value.state == ConnectionState.CONNECTED

    override fun onCleared() {
        discovery.stop()
    }
}

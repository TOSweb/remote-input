// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.onesolution.remoteinput.model.Keys
import com.onesolution.remoteinput.model.MediaAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Makes the phone a Bluetooth HID combo device (keyboard + mouse + media keys).
 * No server is needed: Ubuntu sees a normal Bluetooth keyboard/mouse.
 *
 * With [targetAddress] the phone connects to that (already paired) computer.
 * With null it registers, waits for a computer to pair, and then connects to
 * it itself: BlueZ often won't open the HID link to something it sees as a
 * phone, so the phone takes the initiative as soon as bonding completes.
 *
 * Requires BLUETOOTH_CONNECT (checked by the UI before this is created).
 */
@SuppressLint("MissingPermission")
class BluetoothHidTransport(
    context: Context,
    private val targetAddress: String?,
    private val scope: CoroutineScope,
    private val onHostConnected: (address: String) -> Unit = {},
) : InputTransport {

    private val appContext = context.applicationContext
    private val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
    /** All Bluetooth calls run here, in order, off the UI thread. */
    private val radio = Executors.newSingleThreadExecutor()
    private val textMutex = Mutex()

    private val _status = MutableStateFlow(TransportStatus(target = "Bluetooth"))
    override val status: StateFlow<TransportStatus> = _status.asStateFlow()

    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null
    @Volatile private var wanted = false
    private var registered = CompletableDeferred<Boolean>()
    private var reconnectJob: Job? = null
    private var bondReceiver: BroadcastReceiver? = null

    private val reports = HidReportState()   // guarded by synchronized(reports)
    private var flushQueued = false          // guarded by synchronized(reports)

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, isRegistered: Boolean) {
            if (isRegistered) {
                registered.complete(true)
                // A host we were connected to before ("virtual cable"): reconnect to it.
                if (pluggedDevice != null && host == null && (targetAddress == null || pluggedDevice.address == targetAddress)) {
                    hid?.connect(pluggedDevice)
                }
            } else if (wanted && registered.isCompleted) {
                // Dropped after a successful registration (e.g. the app left the screen
                // with no foreground service, or Bluetooth restarted).
                Log.w(TAG, "HID registration dropped by the system")
                _status.update { it.copy(state = ConnectionState.FAILED, message = "Keyboard mode was switched off by Android. Tap to try again.") }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    reconnectJob?.cancel()
                    host = device
                    synchronized(reports) { reports.clear() }
                    _status.value = TransportStatus(ConnectionState.CONNECTED, device.name ?: device.address)
                    onHostConnected(device.address)
                }
                BluetoothProfile.STATE_CONNECTING ->
                    _status.update { it.copy(state = ConnectionState.CONNECTING, target = device.name ?: it.target) }
                BluetoothProfile.STATE_DISCONNECTED -> if (host == null || host == device) {
                    host = null
                    synchronized(reports) { reports.clear(); reports.hiResWheel = false; reports.hiResPan = false }
                    if (wanted) scheduleReconnect(device)
                    else _status.value = TransportStatus(ConnectionState.DISCONNECTED, device.name)
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val data = synchronized(reports) {
                when {
                    type == BluetoothHidDevice.REPORT_TYPE_FEATURE && id.toInt() == HidDescriptor.ID_MOUSE ->
                        reports.multiplierReport()
                    id.toInt() == HidDescriptor.ID_KEYBOARD -> reports.keyboardReport()
                    id.toInt() == HidDescriptor.ID_MOUSE -> reports.mouseReport(0, 0, 0, 0)
                    id.toInt() == HidDescriptor.ID_CONSUMER -> HidReportState.consumerReport(0)
                    else -> null
                }
            }
            if (data != null) hid?.replyReport(device, type, id, data)
            else hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            // Linux enables the wheel's resolution multiplier here (smooth scrolling).
            if (type == BluetoothHidDevice.REPORT_TYPE_FEATURE && id.toInt() == HidDescriptor.ID_MOUSE && data.isNotEmpty()) {
                // Some stacks include the report ID as the first byte.
                val value = if (data.size >= 2 && data[0].toInt() == HidDescriptor.ID_MOUSE) data[1] else data[0]
                synchronized(reports) { reports.setMultipliers(value.toInt()) }
            }
            // Keyboard LED output reports (Caps Lock etc.) are acknowledged, not shown.
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }

        override fun onVirtualCableUnplug(device: BluetoothDevice) {
            onConnectionStateChanged(device, BluetoothProfile.STATE_DISCONNECTED)
        }
    }

    // -- lifecycle ------------------------------------------------------------

    override suspend fun connect() {
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            _status.value = TransportStatus(ConnectionState.FAILED, "Bluetooth", "Turn on Bluetooth first")
            return
        }
        wanted = true
        _status.value = TransportStatus(ConnectionState.CONNECTING, "Bluetooth")

        val proxy = hid ?: getProxy(bt)
        if (proxy == null) {
            _status.value = TransportStatus(
                ConnectionState.FAILED, "Bluetooth",
                "This phone doesn't support acting as a Bluetooth keyboard/mouse",
            )
            return
        }
        hid = proxy

        // Android allows one registered HID app at a time and keeps a failed
        // registration "held" until the same app unregisters (HidDeviceService).
        // So always clear any leftover registration of ours first.
        val stale = runCatching { proxy.unregisterApp() }.getOrDefault(false)
        Log.i(TAG, "pre-register unregisterApp() cleared stale registration: $stale")
        if (stale) delay(500)
        val failure = register(proxy)
        if (failure != null) {
            Log.w(TAG, "HID registration failed: $failure")
            _status.value = TransportStatus(ConnectionState.FAILED, "Bluetooth", failure)
            return
        }

        if (targetAddress != null) {
            val device = bt.getRemoteDevice(targetAddress)
            _status.value = TransportStatus(ConnectionState.CONNECTING, device.name ?: targetAddress)
            if (!proxy.connect(device)) scheduleReconnect(device)
            else watchdog(device)
        } else {
            listenForNewBond()
            _status.value = TransportStatus(
                ConnectionState.CONNECTING, "Bluetooth", KEYBOARD_MODE_READY,
            )
        }
    }

    /**
     * Registers the HID service and waits for the stack to confirm it.
     * Uses the outgoing QoS from Google's WearMouse sample (best effort, sized
     * for small reports every ~11 ms); if a phone won't confirm that, retries
     * with the stack defaults.
     */
    /** Returns null on success, otherwise a message saying why Android refused. */
    private suspend fun register(proxy: BluetoothHidDevice): String? {
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Remote Input", "Phone keyboard and touchpad", "OneSolution",
            BluetoothHidDevice.SUBCLASS1_COMBO, HidDescriptor.bytes,
        )
        val qosOut = BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT, 800, 9, 0, 11250,
            BluetoothHidDeviceAppQosSettings.MAX,
        )
        var refused = false
        for (qos in listOf(qosOut, null)) {
            registered = CompletableDeferred()
            val result = runCatching { proxy.registerApp(sdp, null, qos, radio, callback) }
            result.exceptionOrNull()?.let { Log.w(TAG, "registerApp threw", it) }
            val accepted = result.getOrDefault(false)
            Log.i(TAG, "registerApp(qos=${if (qos == null) "default" else "best-effort"}) accepted=$accepted")
            if (accepted) {
                val confirmed = withTimeoutOrNull(4000) { registered.await() }
                Log.i(TAG, "onAppStatusChanged confirmed=$confirmed")
                if (confirmed == true) return null
            } else {
                refused = true
            }
            runCatching { proxy.unregisterApp() }   // release the hold before retrying
            delay(400)
        }
        return if (refused)
            "Android refused keyboard mode. Another app is using it (e.g. another keyboard/mouse app), " +
                "or a stuck earlier attempt: turn the phone's Bluetooth off and on, then try again."
        else
            "This phone's Bluetooth accepted keyboard mode but never started it. That's a limitation " +
                "of some phone firmware (seen on Samsung One UI 9). Use Wi-Fi mode instead."
    }

    /** If the first connect attempt stalls (host asleep, out of range), keep retrying. */
    private fun watchdog(device: BluetoothDevice) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(8000)
            if (wanted && host == null) scheduleReconnect(device)
        }
    }

    /** Pairing mode: once the computer has bonded with the phone, open the HID link ourselves. */
    private fun listenForNewBond() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
                val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                if (state == BluetoothDevice.BOND_BONDED && wanted && host == null) {
                    _status.update { it.copy(target = device.name ?: device.address, message = "Paired, connecting…") }
                    scope.launch {
                        delay(1500)          // let the host finish its own service discovery first
                        if (wanted && host == null) {
                            hid?.connect(device)
                            watchdog(device)
                        }
                    }
                }
            }
        }
        bondReceiver = receiver
        ContextCompat.registerReceiver(
            appContext, receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,   // system broadcast
        )
    }

    private suspend fun getProxy(bt: BluetoothAdapter): BluetoothHidDevice? =
        withTimeoutOrNull(5000) {
            suspendCancellableCoroutine { cont ->
                val ok = bt.getProfileProxy(appContext, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        if (cont.isActive) cont.resume(proxy as BluetoothHidDevice)
                    }
                    override fun onServiceDisconnected(profile: Int) {
                        hid = null
                    }
                }, BluetoothProfile.HID_DEVICE)
                if (!ok && cont.isActive) cont.resume(null)
            }
        }

    private fun scheduleReconnect(device: BluetoothDevice) {
        _status.update { it.copy(state = ConnectionState.RECONNECTING, latencyMs = null) }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            var wait = 2000L
            var attempts = 0
            while (wanted && host == null) {
                delay(wait)
                if (wanted && host == null) hid?.connect(device)
                attempts++
                if (attempts == 2) {
                    // Usually: the computer paired with this phone while keyboard mode was off,
                    // so it doesn't accept it as a keyboard. Say so instead of spinning.
                    _status.update {
                        it.copy(message = "${device.name ?: "The computer"} isn't accepting this phone as a keyboard. " +
                            "On Ubuntu open Remote Input → Bluetooth → Re-pair.")
                    }
                }
                wait = (wait * 2).coerceAtMost(15_000)
            }
        }
    }

    override suspend fun disconnect() {
        wanted = false
        reconnectJob?.cancel()
        bondReceiver?.let { runCatching { appContext.unregisterReceiver(it) } }
        bondReceiver = null
        releaseAll()
        val proxy = hid
        val device = host
        host = null
        hid = null
        // Wait until the HID service is really unregistered, so a following
        // connect (another computer, "Pair a new computer") can register again.
        if (!radio.isShutdown) {
            val teardown = radio.submit {
                device?.let { runCatching { proxy?.disconnect(it) } }
                runCatching { proxy?.unregisterApp() }
                proxy?.let { runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) } }
            }
            withContext(Dispatchers.IO) { runCatching { teardown.get(3, TimeUnit.SECONDS) } }
            radio.shutdown()
        }
        _status.value = TransportStatus(ConnectionState.DISCONNECTED, "Bluetooth")
    }

    // -- reports --------------------------------------------------------------

    private fun send(id: Int, data: ByteArray) {
        val proxy = hid ?: return
        val device = host ?: return
        if (radio.isShutdown) return
        radio.execute { proxy.sendReport(device, id, data) }
    }

    /**
     * Pointer motion is merged: while the radio is busy sending, new deltas
     * accumulate and go out together in the next report, so the cursor never
     * lags behind a queue of stale reports.
     */
    private fun queueMotionFlush() {
        if (flushQueued || radio.isShutdown) return
        val proxy = hid ?: return
        val device = host ?: return
        flushQueued = true
        radio.execute {
            val out = synchronized(reports) { flushQueued = false; reports.drainMotion() }
            out.forEach { proxy.sendReport(device, HidDescriptor.ID_MOUSE, it) }
        }
    }

    override fun moveMouse(dx: Int, dy: Int) {
        synchronized(reports) {
            reports.addMotion(dx, dy)
            queueMotionFlush()
        }
    }

    override fun scroll(dx: Int, dy: Int) {
        synchronized(reports) {
            reports.addScroll(dx, dy)
            if (reports.hasMotion) queueMotionFlush()
        }
    }

    override fun mouseButton(button: String, pressed: Boolean) {
        synchronized(reports) {
            // Send pending motion first so a click lands where the cursor is.
            reports.drainMotion().forEach { send(HidDescriptor.ID_MOUSE, it) }
            reports.button(buttonOf(button).hidBit, pressed)
            send(HidDescriptor.ID_MOUSE, reports.mouseReport(0, 0, 0, 0))
        }
    }

    override fun key(code: Int, pressed: Boolean) {
        val def = Keys.byCode(code) ?: return
        synchronized(reports) {
            when {
                def.consumer != 0 ->
                    send(HidDescriptor.ID_CONSUMER, HidReportState.consumerReport(if (pressed) def.consumer else 0))
                def.hid != 0 -> if (reports.keyboard(def.hid, Keys.modifierBit(def), pressed)) {
                    send(HidDescriptor.ID_KEYBOARD, reports.keyboardReport())
                }
            }
        }
    }

    override fun text(value: String) {
        scope.launch(Dispatchers.Default) {
            textMutex.withLock {
                for (ch in value) {
                    val mapped = Keys.forChar(ch)
                    when {
                        mapped != null -> {
                            val (code, shift) = mapped
                            shortcut(if (shift) listOf(Keys.SHIFT, code) else listOf(code))
                        }
                        // GTK / IBus unicode entry: Ctrl+Shift+U, hex digits, space.
                        !ch.isISOControl() -> {
                            shortcut(listOf(Keys.CTRL, Keys.SHIFT, Keys.code("KEY_U")))
                            ch.code.toString(16).forEach { d -> Keys.forChar(d)?.let { shortcut(listOf(it.first)) } }
                            shortcut(listOf(Keys.code("KEY_SPACE")))
                        }
                    }
                    delay(8)
                }
            }
        }
    }

    override fun media(action: MediaAction) {
        key(action.code, true)
        key(action.code, false)
    }

    override fun releaseAll() {
        synchronized(reports) {
            reports.clear()
            send(HidDescriptor.ID_KEYBOARD, reports.keyboardReport())
            send(HidDescriptor.ID_MOUSE, reports.mouseReport(0, 0, 0, 0))
            send(HidDescriptor.ID_CONSUMER, HidReportState.consumerReport(0))
        }
    }

    companion object {
        private const val TAG = "RemoteInput"

        /** Status message while registered and waiting to pair: the UI shows "keyboard mode on". */
        const val KEYBOARD_MODE_READY = "Keyboard mode is on. Pick your computer to pair."

        data class BondedComputer(val name: String, val address: String)

        /** Paired devices, computers first (some laptops don't report the "computer" class). */
        fun bondedComputers(context: Context): List<BondedComputer> {
            val bt = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
            return try {
                bt.bondedDevices.orEmpty()
                    .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }      // HID device mode is Classic only
                    .sortedWith(
                        compareBy<BluetoothDevice> {
                            when (it.bluetoothClass?.majorDeviceClass) {
                                BluetoothClass.Device.Major.COMPUTER -> 0
                                BluetoothClass.Device.Major.UNCATEGORIZED, null -> 1
                                BluetoothClass.Device.Major.AUDIO_VIDEO, BluetoothClass.Device.Major.WEARABLE,
                                BluetoothClass.Device.Major.PERIPHERAL, BluetoothClass.Device.Major.HEALTH -> 3
                                else -> 2
                            }
                        }.thenBy { (it.name ?: it.address).lowercase() }
                    )
                    .map { BondedComputer(it.name ?: it.address, it.address) }
            } catch (_: SecurityException) {
                emptyList()
            }
        }

        fun isBluetoothOn(context: Context): Boolean =
            context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }
}

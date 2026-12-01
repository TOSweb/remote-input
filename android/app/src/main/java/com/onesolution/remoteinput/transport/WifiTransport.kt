// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.transport

import android.os.SystemClock
import com.onesolution.remoteinput.model.ComputerProfile
import com.onesolution.remoteinput.model.InputEvent
import com.onesolution.remoteinput.model.MediaAction
import com.onesolution.remoteinput.model.PresentationAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.math.min

/**
 * WebSocket transport to the Ubuntu server (ubuntu-server/server.py).
 *
 * - TLS with certificate pinning: only the certificate whose SHA-256 was
 *   recorded at pairing time is accepted (the cert is self-signed, so normal
 *   CA validation would be meaningless).
 * - Authenticates with the token issued at pairing.
 * - Reconnects with exponential backoff until [disconnect] is called.
 */
class WifiTransport(
    private var profile: ComputerProfile,
    private val scope: CoroutineScope,
    private val onConnectedHost: (String) -> Unit = {},
    /**
     * Finds the computer again on the LAN (mDNS) when its saved address stops
     * answering, e.g. because the server moved to another port. Must only
     * return a server with the same certificate fingerprint.
     */
    private val rediscover: suspend (ComputerProfile) -> ComputerProfile? = { null },
    private val onProfileChanged: (ComputerProfile) -> Unit = {},
) : InputTransport {

    private val _status = MutableStateFlow(TransportStatus(target = profile.name))
    override val status: StateFlow<TransportStatus> = _status.asStateFlow()

    private val client = httpClient(PinningTrustManager(profile.fingerprint))
    @Volatile private var socket: WebSocket? = null
    @Volatile private var wanted = false
    private var loop: Job? = null

    private enum class Outcome { AUTH_FAILED, KICKED, CLOSED_AFTER_CONNECT, FAILED }

    override suspend fun connect() {
        if (profile.tls && profile.fingerprint == null) {
            _status.value = TransportStatus(ConnectionState.FAILED, profile.name, "No pinned certificate; pair again")
            return
        }
        wanted = true
        loop?.cancel()
        loop = scope.launch { connectLoop() }
    }

    override suspend fun disconnect() {
        wanted = false
        socket?.let {
            it.send(InputEvent.ReleaseAll.toJson().toString())
            it.close(1000, "bye")
        }
        socket = null
        loop?.cancel()
        _status.value = TransportStatus(ConnectionState.DISCONNECTED, profile.name)
    }

    private suspend fun connectLoop() {
        var attempt = 0
        while (wanted && scope.isActive) {
            _status.update {
                it.copy(
                    state = if (attempt == 0) ConnectionState.CONNECTING else ConnectionState.RECONNECTING,
                    message = null, latencyMs = null,
                )
            }
            var outcome = Outcome.FAILED
            for (host in profile.hosts) {
                outcome = openOnce(host)
                if (outcome != Outcome.FAILED || !wanted) break
            }
            when (outcome) {
                Outcome.AUTH_FAILED -> {
                    wanted = false
                    _status.value = TransportStatus(
                        ConnectionState.FAILED, profile.name,
                        "This phone is no longer paired with ${profile.name}. Pair again.",
                    )
                    return
                }
                Outcome.KICKED -> {
                    // Disconnected from the computer's desktop app: respect it, don't reconnect.
                    wanted = false
                    _status.value = TransportStatus(
                        ConnectionState.DISCONNECTED, profile.name, "${profile.name} disconnected this phone",
                    )
                    return
                }
                Outcome.CLOSED_AFTER_CONNECT -> attempt = 1
                Outcome.FAILED -> {
                    attempt++
                    if (attempt == 2 || attempt % 5 == 0) {
                        rediscover(profile)?.let { found ->
                            if (found.port != profile.port || found.hosts != profile.hosts) {
                                profile = found
                                onProfileChanged(found)
                                attempt = 0
                                continue
                            }
                        }
                    }
                }
            }
            if (!wanted) break
            _status.update { it.copy(state = ConnectionState.RECONNECTING, latencyMs = null) }
            delay(min(1000L shl min(attempt - 1, 4), 10_000L))
        }
    }

    /** Opens one socket and suspends until it is closed. */
    private suspend fun openOnce(host: String): Outcome {
        val done = CompletableDeferred<Outcome>()
        var authed = false
        val url = "${if (profile.tls) "wss" else "ws"}://${hostForUrl(host)}:${profile.port}/"
        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("type", "auth").put("token", profile.token).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (msg.optString("type")) {
                    "auth_ok" -> {
                        authed = true
                        socket = webSocket
                        onConnectedHost(host)
                        _status.value = TransportStatus(ConnectionState.CONNECTED, profile.name)
                    }
                    "auth_failed" -> done.complete(Outcome.AUTH_FAILED)
                    "pong" -> {
                        val rtt = (now31() - msg.optLong("id") + (1L shl 31)) % (1L shl 31)
                        _status.update { it.copy(latencyMs = rtt) }
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                when (code) {
                    CLOSE_AUTH_FAILED -> done.complete(Outcome.AUTH_FAILED)
                    CLOSE_KICKED -> done.complete(Outcome.KICKED)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                socket = null
                done.complete(if (authed) Outcome.CLOSED_AFTER_CONNECT else Outcome.FAILED)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                socket = null
                _status.update { it.copy(message = t.message) }
                done.complete(if (authed) Outcome.CLOSED_AFTER_CONNECT else Outcome.FAILED)
            }
        })
        val pinger = scope.launch {
            while (isActive) {
                delay(2000)
                if (authed) ws.send(JSONObject().put("type", "ping").put("id", now31()).toString())
            }
        }
        return try {
            done.await()
        } finally {
            pinger.cancel()
            ws.cancel()
            socket = null
        }
    }

    // -- events ---------------------------------------------------------------

    private fun emit(event: InputEvent) {
        val ws = socket ?: return
        // Under congestion drop pointer motion rather than build latency;
        // never drop key/button state changes.
        if ((event is InputEvent.Move || event is InputEvent.Scroll) && ws.queueSize() > 16_384) return
        event.toJson()?.let { ws.send(it.toString()) }
    }

    override fun moveMouse(dx: Int, dy: Int) = emit(InputEvent.Move(dx, dy))
    override fun mouseButton(button: String, pressed: Boolean) = emit(InputEvent.Button(buttonOf(button), pressed))
    override fun click(button: String, count: Int) = emit(InputEvent.Click(buttonOf(button), count))
    override fun scroll(dx: Int, dy: Int) = emit(InputEvent.Scroll(dx, dy))
    override fun key(code: Int, pressed: Boolean) = emit(InputEvent.Key(code, pressed))
    override fun text(value: String) = value.chunked(900).forEach { emit(InputEvent.Text(it)) }
    override fun shortcut(codes: List<Int>) = emit(InputEvent.Shortcut(codes))
    override fun media(action: MediaAction) = emit(InputEvent.Media(action))
    override fun presentation(action: PresentationAction) = emit(InputEvent.Presentation(action))
    override fun seek(seconds: Int) = emit(InputEvent.Seek(seconds))
    override fun releaseAll() = emit(InputEvent.ReleaseAll)

    companion object {
        private const val CLOSE_AUTH_FAILED = 4001
        private const val CLOSE_KICKED = 4004

        private fun now31() = SystemClock.elapsedRealtime() % (1L shl 31)
        private fun hostForUrl(h: String) = if (':' in h && !h.startsWith("[")) "[$h]" else h

        internal fun httpClient(tm: X509TrustManager): OkHttpClient {
            val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
            return OkHttpClient.Builder()
                .sslSocketFactory(ssl.socketFactory, tm)
                // Hostname checks are replaced by the certificate pin.
                .hostnameVerifier { _, _ -> true }
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .pingInterval(10, TimeUnit.SECONDS)
                .build()
        }

        /**
         * Pairs with a server using its one-time PIN and returns a profile
         * holding the new token and the pinned certificate fingerprint.
         *
         * [expectedFingerprint] comes from a QR code; when null (manual
         * pairing) the certificate is trusted on first use and its fingerprint
         * is shown to the user to compare with the terminal.
         */
        suspend fun pair(
            hosts: List<String>, port: Int, tls: Boolean, pin: String,
            expectedFingerprint: String?, deviceName: String, displayName: String?,
        ): ComputerProfile {
            val tm = PinningTrustManager(expectedFingerprint)
            val client = httpClient(tm)
            var lastError: Exception = IllegalStateException("No address to try")
            for (host in hosts) {
                val reply = CompletableDeferred<JSONObject>()
                val url = "${if (tls) "wss" else "ws"}://${hostForUrl(host)}:$port/"
                val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(
                            JSONObject().put("type", "pair").put("pin", pin).put("name", deviceName).toString()
                        )
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        runCatching { reply.complete(JSONObject(text)) }
                    }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        reply.completeExceptionally(t)
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        reply.completeExceptionally(IllegalStateException("Connection closed"))
                    }
                })
                try {
                    val msg = withTimeout(8000) { reply.await() }
                    ws.close(1000, null)
                    if (msg.optString("type") != "paired") throw SecurityException("Wrong or expired PIN")
                    return ComputerProfile(
                        id = UUID.randomUUID().toString(),
                        name = displayName ?: msg.optString("server", host),
                        hosts = listOf(host) + (hosts - host),
                        port = port, tls = tls,
                        token = msg.getString("token"),
                        fingerprint = if (tls) tm.seen else null,
                        lastUsed = System.currentTimeMillis(),
                    )
                } catch (e: SecurityException) {
                    ws.cancel(); throw e
                } catch (e: Exception) {
                    ws.cancel(); lastError = e
                }
            }
            throw lastError
        }
    }
}

/** Accepts exactly one certificate (by SHA-256), or any when [pinned] is null (trust on first use). */
class PinningTrustManager(private val pinned: String?) : X509TrustManager {
    @Volatile var seen: String? = null
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        if (chain.isEmpty()) throw CertificateException("Empty certificate chain")
        val fp = sha256Hex(chain[0].encoded)
        seen = fp
        if (pinned != null && !fp.equals(pinned, ignoreCase = true)) {
            throw CertificateException("Server certificate does not match the paired computer")
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        throw CertificateException("Client certificates not supported")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

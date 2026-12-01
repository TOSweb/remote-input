// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.onesolution.remoteinput.MainActivity
import com.onesolution.remoteinput.R
import com.onesolution.remoteinput.RemoteInputApp
import com.onesolution.remoteinput.transport.ConnectionState
import com.onesolution.remoteinput.transport.TransportStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the connection alive while the app is in the
 * background, with a persistent notification offering "Disconnect".
 *
 * The notification exists only while this service runs: it is never re-posted
 * after the service stops (that used to leave a stuck notification whose
 * Disconnect button did nothing).
 */
class ConnectionService : Service() {
    private var watcher: Job? = null
    @Volatile private var alive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = (application as RemoteInputApp).connections
        if (intent?.action == ACTION_DISCONNECT) {
            manager.disconnect()
            shutDown()
            return START_NOT_STICKY
        }
        ensureChannel()
        alive = true
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, build(manager.status.value),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
        )
        if (watcher == null) {
            watcher = manager.scope.launch {
                manager.status.collect { s ->
                    // Only update while running, and never for the final "disconnected" state.
                    if (alive && s.state != ConnectionState.DISCONNECTED) {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(s))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun shutDown() {
        alive = false
        watcher?.cancel()
        watcher = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        stopSelf()
    }

    override fun onDestroy() {
        alive = false
        watcher?.cancel()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    private fun build(s: TransportStatus): Notification {
        val text = when (s.state) {
            ConnectionState.CONNECTED -> "Connected to ${s.target}"
            ConnectionState.CONNECTING -> "Connecting…"
            ConnectionState.RECONNECTING -> "Reconnecting to ${s.target}…"
            ConnectionState.FAILED -> s.message ?: "Connection failed"
            ConnectionState.DISCONNECTED -> "Disconnected"
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnect = PendingIntent.getBroadcast(
            this, 1, Intent(this, DisconnectReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Remote Input")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Disconnect", disconnect)
            .build()
    }

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Connection", NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        private const val CHANNEL = "connection"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_DISCONNECT = "disconnect"

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, ConnectionService::class.java))

        fun stop(context: Context) {
            context.stopService(Intent(context, ConnectionService::class.java))
            // Belt and braces: never leave a notification behind once disconnected.
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }
}

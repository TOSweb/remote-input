// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.onesolution.remoteinput.RemoteInputApp

/** "Disconnect" button in the notification. A broadcast always gets through, whatever the app's state. */
class DisconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as RemoteInputApp).connections.disconnect()
        ConnectionService.stop(context)
    }
}

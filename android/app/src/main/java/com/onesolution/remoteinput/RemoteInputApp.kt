// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput

import android.app.Application
import com.onesolution.remoteinput.data.ProfileStore
import com.onesolution.remoteinput.data.SettingsStore
import com.onesolution.remoteinput.service.ConnectionManager

class RemoteInputApp : Application() {
    lateinit var connections: ConnectionManager
        private set

    override fun onCreate() {
        super.onCreate()
        connections = ConnectionManager(this, ProfileStore(this), SettingsStore(this))
    }
}

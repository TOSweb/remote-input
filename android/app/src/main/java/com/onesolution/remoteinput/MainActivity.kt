// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.onesolution.remoteinput.ui.RemoteInputTheme
import com.onesolution.remoteinput.ui.RemoteScreen
import com.onesolution.remoteinput.viewmodel.RemoteViewModel
import com.onesolution.remoteinput.viewmodel.Tab

class MainActivity : ComponentActivity() {
    private val vm: RemoteViewModel by viewModels()

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null) {
            vm.autoConnect()
            vm.handleLink(intent?.dataString)   // opened by scanning the pairing QR with the camera app
        }
        setContent { RemoteInputTheme { RemoteScreen(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.handleLink(intent.dataString)
    }

    /**
     * - Volume keys act as a slide clicker on the Slides tab.
     * - Keys from a physical keyboard (USB / Bluetooth keyboard attached to the
     *   phone) are forwarded as-is, including modifiers and key repeat.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!vm.isConnected) return super.dispatchKeyEvent(event)

        val volume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (volume && vm.tab.value == Tab.SLIDES && vm.settings.value.volumeKeysForSlides) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                vm.volumeKeyForSlides(up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP)
            }
            return true
        }

        val physical = event.device?.let { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
            it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC } == true
        if (physical && event.action != KeyEvent.ACTION_MULTIPLE &&
            vm.keyboard.physicalKey(event.keyCode, down = event.action == KeyEvent.ACTION_DOWN)
        ) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.input

import com.onesolution.remoteinput.model.MediaAction
import com.onesolution.remoteinput.model.PresentationAction
import com.onesolution.remoteinput.transport.InputTransport

class MediaController(private val transport: InputTransport) {
    fun media(action: MediaAction) = transport.media(action)
    fun presentation(action: PresentationAction) = transport.presentation(action)
    fun seek(seconds: Int) = transport.seek(seconds)
}

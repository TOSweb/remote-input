package com.onesolution.remoteinput.input

import com.onesolution.remoteinput.model.MediaAction
import com.onesolution.remoteinput.model.PresentationAction
import com.onesolution.remoteinput.transport.InputTransport

class MediaController(private val transport: InputTransport) {
    fun media(action: MediaAction) = transport.media(action)
    fun presentation(action: PresentationAction) = transport.presentation(action)
    fun seek(seconds: Int) = transport.seek(seconds)
}

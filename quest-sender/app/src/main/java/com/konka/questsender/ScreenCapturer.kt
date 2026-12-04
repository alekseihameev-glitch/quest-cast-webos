package com.konka.questsender

import android.content.Intent
import android.media.projection.MediaProjection
import org.webrtc.ScreenCapturerAndroid

class ScreenCapturer(data: Intent, onStopped: () -> Unit) :
    ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
        override fun onStop() = onStopped()
    })

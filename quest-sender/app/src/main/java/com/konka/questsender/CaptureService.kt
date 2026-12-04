package com.konka.questsender

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log

class CaptureService : Service() {

    private val TAG = "CaptureService"

    private var capturer: ScreenCapturer? = null
    private var webRtc: WebRtcManager? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("resultCode", android.app.Activity.RESULT_CANCELED)
            ?: android.app.Activity.RESULT_CANCELED
        val data = intent?.getParcelableExtra<Intent>("data")
        val wsUrl = intent?.getStringExtra("wsUrl") ?: "ws://192.168.1.10:8765"

        // На Android 11+ захват экрана возможен только из foreground-сервиса с типом mediaProjection.
        startForeground(1, buildNotification("Инициализация WebRTC…"))

        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        capturer = ScreenCapturer(data) { stopSelf() }
        webRtc = WebRtcManager(this, wsUrl, object : WebRtcManager.Listener {
            override fun onState(text: String) {
                postStatus(text)
            }

            override fun onMessageToSend(json: org.json.JSONObject) {
                webRtc?.sendJson(json)
            }

            override fun onError(msg: String) {
                postStatus("Ошибка: $msg")
            }
        })

        webRtc?.start(capturer!!)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        capturer?.stopCapture()
        webRtc?.close()
        webRtc = null
        capturer?.dispose()
        capturer = null
        stopForeground(true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                "quest_sender_channel",
                "Quest Cast Sender",
                android.app.NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return android.app.Notification.Builder(this, "quest_sender_channel")
            .setContentTitle("Quest Cast Sender")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
    }

    private fun postStatus(text: String) {
        Log.i(TAG, text)
        sendBroadcast(Intent("com.konka.questsender.STATUS").setPackage(packageName).putExtra("text", text))
    }
}

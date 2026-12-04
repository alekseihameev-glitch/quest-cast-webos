package com.konka.questsender

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

class MainActivity : Activity() {

    private val REQUEST_SCREEN_CAPTURE = 1001
    private val ACTION_STATUS = "com.konka.questsender.STATUS"

    private lateinit var wsUrl: EditText
    private lateinit var btnToggle: Button
    private lateinit var status: TextView
    private var isCapturing = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            status.text = intent.getStringExtra("text") ?: ""
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        wsUrl = findViewById(R.id.et_ws_url)
        btnToggle = findViewById(R.id.btn_toggle)
        status = findViewById(R.id.tv_status)

        btnToggle.setOnClickListener {
            if (isCapturing) {
                stopCapture()
            } else if (Build.VERSION.SDK_INT >= 29 &&
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1002)
            } else {
                startCapture()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, IntentFilter(ACTION_STATUS), Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, IntentFilter(ACTION_STATUS))
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {
            // ignore
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 1002 && results.isNotEmpty()) startCapture()
    }

    private fun startCapture() {
        val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        val intent = pm.createScreenCaptureIntent()
        startActivityForResult(intent, REQUEST_SCREEN_CAPTURE)
    }

    private fun stopCapture() {
        stopService(Intent(this, CaptureService::class.java))
        isCapturing = false
        btnToggle.text = "Начать трансляцию экрана"
        status.text = "Остановлено."
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SCREEN_CAPTURE) return

        if (resultCode != Activity.RESULT_OK || data == null) {
            status.text = "Доступ к экрану не разрешён"
            return
        }

        val intent = Intent(this, CaptureService::class.java).apply {
            putExtra("resultCode", resultCode)
            putExtra("data", data)
            putExtra("wsUrl", wsUrl.text.toString())
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        isCapturing = true
        btnToggle.text = "Остановить трансляцию"
        status.text = "Запуск сервиса захвата..."
    }
}

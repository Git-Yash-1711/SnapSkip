package com.snapskip

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.KeyEvent
import kotlin.math.abs
import kotlin.math.sqrt

class SnapService : Service() {

    @Volatile private var running = false
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("snap", "Snap listener", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, "snap")
            .setContentTitle("Snap to Skip is listening")
            .setSmallIcon(android.R.drawable.ic_media_next)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }

        if (!running) {
            running = true
            worker = Thread { listen() }.also { it.start() }
        }
        return START_STICKY
    }

    private fun listen() {
        val rate = 44100
        val minBuf = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, 4096)
        )
        val buffer = ShortArray(1024)
        val prefs = getSharedPreferences("snap", MODE_PRIVATE)
        var lastSkip = 0L

        recorder.startRecording()
        while (running) {
            val n = recorder.read(buffer, 0, buffer.size)
            if (n <= 0) continue

            var peak = 0
            var sumSquares = 0.0
            for (i in 0 until n) {
                val v = abs(buffer[i].toInt())
                if (v > peak) peak = v
                sumSquares += v.toDouble() * v
            }
            val peakLevel = peak / 32768f
            val rmsLevel = (sqrt(sumSquares / n) / 32768.0).toFloat()

            val threshold = prefs.getFloat("threshold", 0.30f)
            val now = SystemClock.elapsedRealtime()
            val sharp = peakLevel > threshold && peakLevel > rmsLevel * 6

            if (sharp && now - lastSkip > 1000) {
                lastSkip = now
                skipToNext()
            }
        }
        recorder.stop()
        recorder.release()
    }

    private fun skipToNext() {
        val am = getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }
}

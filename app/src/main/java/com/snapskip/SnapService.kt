package com.snapskip

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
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
import kotlin.math.max
import kotlin.math.sqrt

class SnapService : Service() {

    companion object {
        @Volatile var listening = false
        @Volatile var level = 0f
        @Volatile var snaps = 0
        @Volatile var ignored = 0
        @Volatile var calibrating = false
        @Volatile var calibCount = 0
    }

    private val frameSize = 512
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
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            listening = false
            running = false
            stopSelf()
            return
        }

        val frame = ShortArray(frameSize)
        val window = ShortArray(frameSize * 3)
        val prefs = getSharedPreferences("snap", MODE_PRIVATE)
        val samples = ArrayList<FloatArray>()
        var noise = 0.01f
        var captured = 0
        var lastEvent = 0L
        var lastSkip = 0L

        recorder.startRecording()
        listening = true
        while (running) {
            val n = recorder.read(frame, 0, frameSize)
            if (n <= 0) continue

            var peak = 0
            var sumSq = 0.0
            for (i in 0 until n) {
                val v = abs(frame[i].toInt())
                if (v > peak) peak = v
                sumSq += v.toDouble() * v
            }
            val peakLevel = peak / 32768f
            val rms = (sqrt(sumSq / n) / 32768.0).toFloat()
            level = max(peakLevel, level * 0.97f)
            val now = SystemClock.elapsedRealtime()

            if (captured == 0) {
                val start = max(0.04f, noise * 6f)
                if (peakLevel > start && now - lastEvent > 600) {
                    System.arraycopy(frame, 0, window, 0, n)
                    captured = 1
                } else {
                    noise = max(noise * 0.97f + rms * 0.03f, 0.003f)
                }
            } else {
                System.arraycopy(frame, 0, window, captured * frameSize, n)
                captured++
                if (captured == 3) {
                    captured = 0
                    lastEvent = now
                    val f = features(window)
                    if (calibrating) {
                        if (calibCount == 0 && samples.isNotEmpty()) samples.clear()
                        samples.add(f)
                        calibCount = samples.size
                        if (samples.size >= 6) {
                            saveTemplate(samples, prefs)
                            samples.clear()
                            calibrating = false
                        }
                    } else if (prefs.getBoolean("calibrated", false)) {
                        if (matches(f, prefs)) {
                            if (now - lastSkip > 1000) {
                                lastSkip = now
                                snaps = snaps + 1
                                skipToNext()
                            }
                        } else {
                            ignored = ignored + 1
                        }
                    }
                }
            }
        }
        recorder.stop()
        recorder.release()
        listening = false
    }

    private fun features(w: ShortArray): FloatArray {
        var peak = 0
        var sumSq = 0.0
        var sumDiff = 0.0
        var tailSq = 0.0
        for (i in w.indices) {
            val v = w[i].toInt()
            val a = abs(v)
            if (a > peak) peak = a
            sumSq += v.toDouble() * v
            if (i > 0) {
                val d = v - w[i - 1].toInt()
                sumDiff += d.toDouble() * d
            }
            if (i >= 2 * frameSize) tailSq += v.toDouble() * v
        }
        val rms = sqrt(sumSq / w.size)
        val peakN = peak / 32768f
        val crest = (peak / (rms + 1.0)).toFloat()
        val hf = sqrt(sumDiff / (sumSq + 1.0)).toFloat()
        val tail = (

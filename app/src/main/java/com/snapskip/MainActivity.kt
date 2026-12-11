package com.snapskip

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var toggle: Switch
    private lateinit var status: TextView
    private lateinit var levelBar: ProgressBar
    private lateinit var statsText: TextView
    private lateinit var calibText: TextView
    private lateinit var calibButton: Button
    private lateinit var tolText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var updatingUi = false

    private val refresh = object : Runnable {
        override fun run() {
            val on = SnapService.listening
            updatingUi = true
            toggle.isChecked = on
            updatingUi = false
            status.text = if (on) "LISTENING for snaps" else "NOT listening"
            status.setTextColor(if (on) Color.rgb(0, 150, 0) else Color.RED)
            levelBar.progress = (SnapService.level * 100).roundToInt()
            statsText.text = "Skips: " + SnapService.snaps + "     Ignored sounds: " + SnapService.ignored

            val done = prefs.getBoolean("calibrated", false)
            calibText.text = if (SnapService.calibrating) {
                "Snap now! " + SnapService.calibCount + " of 6 recorded"
            } else if (done) {
                "Your snap is saved"
            } else {
                "Not calibrated: tap Record my snaps"
            }
            calibButton.isEnabled = !SnapService.calibrating
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("snap", MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Snap to Skip"
            textSize = 28f
            gravity = Gravity.CENTER
        }

        status = TextView(this).apply {
            textSize = 22f
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 32)
        }

        toggle = Switch(this).apply {
            text = "Listen for snaps  "
            textSize = 20f
            setOnCheckedChangeListener { _, checked ->
                if (!updatingUi) {
                    if (checked) {
                        requestAndStart()
                    } else {
                        SnapService.calibrating = false
                        stopService(Intent(this@MainActivity, SnapService::class.java))
                    }
                }
            }
        }

        val levelLabel = TextView(this).apply {
            text = "Live mic level"
            gravity = Gravity.CENTER
            setPadding(0, 48, 0, 8)
        }

        levelBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
        }

        statsText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 24)
        }

        calibText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
        }

        calibButton = Button(this).apply {
            text = "Record my snaps"
            setOnClickListener {
                SnapService.calibCount = 0
                SnapService.calibrating = true
                if (!SnapService.listening) requestAndStart()
            }
        }

        val scale = prefs.getFloat("scale", 1.0f)

        tolText = TextView(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 16)
            text = "Match tolerance: " + "%.2f".format(scale) + " (left = stricter)"
        }

        val seek = SeekBar(this).apply {
            max = 100
            progress = ((scale - 0.5f) / 1.5f * 100).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    val s = 0.5f + value / 100f * 1.5f
                    prefs.edit().putFloat("scale", s).apply()
                    tolText.text = "Match tolerance: " + "%.2f".format(s) + " (left = stricter)"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }

        root.addView(title)
        root.addView(status)
        root.addView(toggle)
        root.addView(levelLabel)
        root.addView(levelBar)
        root.addView(statsText)
        root.addView(calibText)
        root.addView(calibButton)
        root.addView(tolText)
        root.addView(seek)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }

    private fun requestAndStart() {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isEmpty()) beginListening() else requestPermissions(missing.toTypedArray(), 1)
    }

    private fun beginListening() {
        startForegroundService(Intent(this, SnapService::class.java))
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginListening()
        }
    }
}

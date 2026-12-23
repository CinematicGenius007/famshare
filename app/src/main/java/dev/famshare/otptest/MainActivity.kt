package dev.famshare.otptest

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var log: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 2000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 64, 32, 32)
        }
        status = TextView(this).apply { textSize = 15f }
        val grant = Button(this).apply {
            text = "1. Grant SMS permission"
            setOnClickListener { requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), 1) }
        }
        val battery = Button(this).apply {
            text = "2. Exempt from battery optimization"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
            }
        }
        log = TextView(this).apply { textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE }
        root.addView(status); root.addView(grant); root.addView(battery)
        root.addView(ScrollView(this).apply { addView(log) })
        setContentView(root)
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }

    private fun render() {
        val perm = checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val bat = pm.isIgnoringBatteryOptimizations(packageName)
        status.text = "SMS permission: ${if (perm) "OK" else "MISSING"}\n" +
            "Battery exempt: ${if (bat) "OK" else "NO"}\n" +
            "Watching sender containing: ${SmsReceiver.SENDER_FILTER}\n" +
            "Close this app (swipe away), then trigger an OTP.\n"
        log.text = getSharedPreferences("log", MODE_PRIVATE).getString("lines", "(no SMS yet)")
    }
}

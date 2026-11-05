package com.metavitae.fieldrig

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Start screen: what each permission is for, in plain words, then the two experiments. */
class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var permText: TextView
    private var clearArmed = false

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = Ui.column(this)
        col.addView(Ui.title(this, "Field Rig"))
        col.addView(Ui.text(this, "A test tool, not the game. It measures three things with real phones. " +
                "Nothing is photographed, filmed or recorded: only numbers go into small log files."))
        col.addView(Ui.heading(this, "Permissions"))
        col.addView(Ui.text(this,
            "• Camera: to find a person's body and the coloured marker while you aim. Nothing is saved.\n" +
            "• Location: Android asks for it before phones can find each other nearby. Your position is not used or saved.\n" +
            "• Nearby devices: so the phones can talk to each other over Bluetooth and Wi-Fi, with no internet."))
        permText = Ui.text(this, "")
        col.addView(permText)
        col.addView(Ui.button(this, "Allow permissions") { ask.launch(needed(this).toTypedArray()) })
        col.addView(Ui.heading(this, "Experiments"))
        col.addView(Ui.button(this, "1 + 2 · Body finder and marker reader") { startActivity(Intent(this, CameraActivity::class.java)) })
        col.addView(Ui.button(this, "3 · Phone-to-phone link") { startActivity(Intent(this, LinkActivity::class.java)) })
        col.addView(Ui.heading(this, "Logs"))
        status = Ui.text(this, "")
        col.addView(status)
        col.addView(Ui.button(this, "Save logs to Downloads") { status.text = Logbook.saveToDownloads(this) })
        col.addView(Ui.button(this, "Send logs (Drive, WhatsApp…)") { Logbook.shareIntent(this)?.let { startActivity(it) } ?: run { status.text = "No logs yet." } })
        col.addView(Ui.button(this, "Clear logs") {
            if (!clearArmed) { clearArmed = true; status.text = "Tap Clear logs again to delete them. Save or send them first." }
            else { Logbook.clear(this); clearArmed = false; refresh() }
        })
        col.addView(Ui.text(this, "Version ${packageManager.getPackageInfo(packageName, 0).versionName} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}").apply { alpha = 0.6f })
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(col) })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val missing = needed(this).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        permText.text = if (missing.isEmpty()) "All permissions allowed ✓" else "Still needed: " + missing.joinToString { it.substringAfterLast('.') }
        permText.setTextColor(if (missing.isEmpty()) Color.rgb(0x86, 0xef, 0xac) else Color.rgb(0xfa, 0xcc, 0x15))
        status.text = Logbook.summary(this)
    }

    companion object {
        fun needed(ctx: Context): List<String> {
            val l = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 31) l += listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.NEARBY_WIFI_DEVICES
            if (Build.VERSION.SDK_INT <= 28) l += Manifest.permission.WRITE_EXTERNAL_STORAGE
            return l
        }
    }
}

/** Plain building blocks so every screen looks the same. */
object Ui {
    val BG = Color.rgb(0x14, 0x16, 0x1c)
    private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 24)) }
    fun title(c: Context, s: String) = TextView(c).apply { text = s; textSize = 24f; setTextColor(Color.WHITE) }
    fun heading(c: Context, s: String) = TextView(c).apply { text = s; textSize = 17f; setTextColor(Color.WHITE); setPadding(0, dp(c, 16), 0, dp(c, 4)) }
    fun text(c: Context, s: String) = TextView(c).apply { text = s; textSize = 14f; setTextColor(Color.rgb(0xcb, 0xd5, 0xe1)); setPadding(0, dp(c, 4), 0, dp(c, 4)) }
    fun button(c: Context, s: String, onClick: (View) -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 15f; setOnClickListener(onClick)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 4) }
    }
}

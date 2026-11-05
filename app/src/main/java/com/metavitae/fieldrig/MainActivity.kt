package com.metavitae.fieldrig

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Start screen, Lurcher look: permissions in plain words, the three experiment screens, and the logs. */
class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var permText: TextView
    private lateinit var linkLine: TextView
    private var clearArmed = false
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    private fun dp(v: Int) = Hud.dpi(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(22), dp(16), dp(28)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(Hud.header(this, TestPlan.t("Kithe · Lurcher test tool · not the game", "Kithe · herramienta de prueba de Lurcher"), "FIELD RIG"), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(Hud.ghost(this, "?") { Help.show(this, Help.START) }.apply { textSize = 20f }, LinearLayout.LayoutParams(dp(56), dp(56)))
        col.addView(head)
        // SOLO RUN: one person, two phones (founder, Nov 5)
        col.addView(Hud.lab(this, TestPlan.t("Solo run · on your own with two phones", "Prueba solo · tú solo con dos teléfonos")).apply { setPadding(0, dp(16), 0, dp(6)) })
        col.addView(Hud.act(this, TestPlan.t("THIS PHONE STAYS · base", "ESTE TELÉFONO SE QUEDA · base")) {
            LinkHub.start(this, LinkHub.Role.HOST, LinkHub.Type.B)
            startActivity(Intent(this, CameraActivity::class.java).putExtra("base", true))
        }.apply { minHeight = dp(76); textSize = 18f })
        col.addView(Hud.act(this, TestPlan.t("THIS PHONE GOES WITH ME", "ESTE TELÉFONO VA CONMIGO")) { startActivity(Intent(this, SoloActivity::class.java)) }.apply { minHeight = dp(76); textSize = 18f }, Hud.lp(c = this, top = 8))
        col.addView(Hud.text(this, TestPlan.t("Measures what Lurcher needs, with real phones. Nothing is photographed, filmed or recorded: only numbers go into small log files.",
            "Mide lo que Lurcher necesita, con teléfonos reales. No se graba nada: solo números en archivos pequeños."), 14f, Hud.DIM), Hud.lp(c = this, top = 8))

        val perm = Hud.panel(this)
        perm.addView(Hud.lab(this, TestPlan.t("Permissions", "Permisos")))
        perm.addView(Hud.text(this, TestPlan.t(
            "• Camera: find a body and the coloured marker while you aim. Nothing is saved.\n• Location: phones need it to find each other, and the satellite count comes from it. Your position is not saved.\n• Nearby devices: phones talk over Bluetooth and Wi-Fi, no internet.\n• Physical activity: the step counter, for still / walking / running.",
            "• Cámara: encontrar el cuerpo y el marcador al apuntar. No se guarda nada.\n• Ubicación: para que los teléfonos se encuentren y contar satélites. No se guarda tu posición.\n• Dispositivos cercanos: Bluetooth y Wi-Fi, sin internet.\n• Actividad física: el contador de pasos."), 13f, Hud.INK), Hud.lp(c = this, top = 6))
        permText = Hud.lab(this, ""); perm.addView(permText, Hud.lp(c = this, top = 8))
        perm.addView(Hud.ghost(this, TestPlan.t("Allow permissions", "Permitir")) { ask.launch(needed(this).toTypedArray()) }, Hud.lp(c = this, top = 8))
        col.addView(perm, Hud.lp(c = this, top = 14))

        fun card(n: String, title: String, sub: String, cls: Class<*>) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            background = Hud.Glass(this@MainActivity); setPadding(dp(12), dp(12), dp(12), dp(12)); isClickable = true
            setOnClickListener { startActivity(Intent(this@MainActivity, cls)) }
            addView(Hud.num(this@MainActivity, n, 30f, Hud.ACT), LinearLayout.LayoutParams(dp(44), -2))
            addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL
                addView(Hud.text(this@MainActivity, title, 19f, Hud.INK, true)); addView(Hud.text(this@MainActivity, sub, 12f, Hud.DIM)) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Hud.text(this@MainActivity, "›", 26f, Hud.LINE))
        }
        col.addView(Hud.lab(this, TestPlan.t("Single tests · with a helper", "Pruebas sueltas · con ayudante")).apply { setPadding(0, dp(18), 0, dp(6)) })
        col.addView(card("1", TestPlan.t("Camera", "Cámara"), TestPlan.t("live · at SHOOT burst · marker · tests D Z M B", "en vivo · ráfaga al disparar · marcador · pruebas D Z M B"), CameraActivity::class.java))
        col.addView(card("2", TestPlan.t("Phone link", "Enlace"), TestPlan.t("A Bluetooth · B Wi-Fi direct · C hotspot · no internet", "A Bluetooth · B Wi-Fi directo · C hotspot"), LinkActivity::class.java), Hud.lp(c = this, top = 8))
        col.addView(card("3", TestPlan.t("Still & sound", "Quieto y sonido"), TestPlan.t("standing still · speaker outdoors", "quieto · bocina en exterior"), SensorsActivity::class.java), Hud.lp(c = this, top = 8))
        linkLine = Hud.lab(this, ""); col.addView(linkLine, Hud.lp(c = this, top = 8))

        val logs = Hud.panel(this)
        logs.addView(Hud.lab(this, TestPlan.t("Results on this phone", "Resultados en este teléfono")))
        status = Hud.num(this, "", 13f, Hud.INK); logs.addView(status, Hud.lp(c = this, top = 6))
        logs.addView(Hud.row(this, Hud.act(this, TestPlan.t("Save to Downloads", "Guardar en Descargas")) { status.text = Logbook.saveToDownloads(this) }.apply { textSize = 13f },
            Hud.ghost(this, TestPlan.t("Send…", "Enviar…")) { Logbook.shareIntent(this)?.let { startActivity(it) } ?: run { status.text = "No logs yet." } }.apply { minHeight = dp(60) }, gap = 8), Hud.lp(c = this, top = 8))
        logs.addView(Hud.ghost(this, TestPlan.t("Clear results", "Borrar resultados")) {
            if (!clearArmed) { clearArmed = true; status.text = TestPlan.t("Tap Clear again to delete. Save or send first.", "Toca otra vez para borrar. Guarda o envía antes.") } else { Logbook.clear(this); clearArmed = false; refresh() }
        }, Hud.lp(c = this, top = 8))
        col.addView(logs, Hud.lp(c = this, top = 18))
        col.addView(Hud.lab(this, "v${packageManager.getPackageInfo(packageName, 0).versionName} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}").apply { alpha = 0.7f }, Hud.lp(c = this, top = 14))
        setContentView(hudPage(this, ScrollView(this).apply { addView(col) }))
        Help.firstRun(this)
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val missing = needed(this).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        permText.text = if (missing.isEmpty()) TestPlan.t("✓ all allowed", "✓ todo permitido") else "STILL NEEDED: " + missing.joinToString { it.substringAfterLast('.') }
        permText.setTextColor(if (missing.isEmpty()) Hud.OK else Hud.ACT)
        status.text = Logbook.summary(this)
        linkLine.text = if (LinkHub.running) "● LINK ON · ${LinkHub.role.title} · ${LinkHub.type.code} ${LinkHub.type.title} · ${LinkHub.peers.size} linked" else "● LINK OFF"
        linkLine.setTextColor(if (LinkHub.running) Hud.OK else Hud.DIM)
        linkLine.visibility = View.VISIBLE
    }

    companion object {
        fun needed(ctx: Context): List<String> {
            val l = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 29) l += Manifest.permission.ACTIVITY_RECOGNITION
            if (Build.VERSION.SDK_INT >= 31) l += listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.NEARBY_WIFI_DEVICES
            if (Build.VERSION.SDK_INT <= 28) l += Manifest.permission.WRITE_EXTERNAL_STORAGE
            return l
        }
    }
}

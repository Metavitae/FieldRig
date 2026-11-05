package com.metavitae.fieldrig

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.util.Locale

/**
 * Experiment 3 in the Lurcher look. The link itself lives in LinkHub, so it keeps running while you open the
 * camera (movement test) or the sound test. The TEST runs on the Receiver, the phone that walks.
 */
class LinkActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var voice: Voice
    private lateinit var roleChips: List<Button>
    private lateinit var typeChips: List<Button>
    private lateinit var status: TextView
    private lateinit var big1: TextView; private lateinit var big2: TextView; private lateinit var big3: TextView
    private lateinit var lab1: TextView; private lateinit var lab2: TextView; private lateinit var lab3: TextView
    private lateinit var events: TextView
    private lateinit var relayOnly: CheckBox
    private lateinit var testBox: LinearLayout
    private lateinit var testCode: TextView
    private lateinit var testWords: TextView
    private lateinit var ring: Ring
    private lateinit var goBtn: Button
    private lateinit var testResult: TextView
    private lateinit var hotspotHelp: TextView

    private var role = LinkHub.Role.HOST
    private var type = LinkHub.Type.B
    private val lines = ArrayDeque<String>()

    private var testOn = false; private var testIdx = 0; private var testRun = 0
    private var winStartGot = 0; private val winDelays = mutableListOf<Long>(); private val winHops = mutableSetOf<Int>(); private var winBat = -1
    private val testLines = mutableListOf<String>()

    private fun dp(v: Int) = Hud.dpi(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        voice = Voice(this)
        if (LinkHub.running) { role = LinkHub.role; type = LinkHub.type }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(28)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(Hud.header(this, TestPlan.t("Experiment 3 · no internet", "Experimento 3 · sin internet"), TestPlan.t("Phone link", "Enlace entre teléfonos")), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(Hud.ghost(this, "?") { Help.show(this, Help.LINK) }.apply { textSize = 20f }, LinearLayout.LayoutParams(dp(56), dp(56)))
        col.addView(head)

        col.addView(Hud.lab(this, TestPlan.t("This phone is", "Este teléfono es")).apply { setPadding(0, dp(16), 0, dp(6)) })
        roleChips = LinkHub.Role.values().map { r -> Hud.chip(this, r.title.uppercase(), r == role) { pickRole(r) }.apply { minHeight = dp(56) } }
        col.addView(Hud.row(this, *roleChips.toTypedArray(), gap = 6))

        col.addView(Hud.lab(this, TestPlan.t("Link type · same on both phones", "Tipo de enlace · igual en los dos")).apply { setPadding(0, dp(14), 0, dp(6)) })
        typeChips = LinkHub.Type.values().map { t -> Hud.chip(this, "${t.code} · ${t.title.uppercase()}", t == type) { pickType(t) }.apply { minHeight = dp(56); textSize = 12f } }
        col.addView(Hud.row(this, *typeChips.toTypedArray(), gap = 6))
        hotspotHelp = Hud.text(this, TestPlan.t("Hotspot: on the Host phone turn mobile data OFF, then turn its hotspot ON. On the other phone join that hotspot in Wi-Fi settings. Then Start on both.",
            "Hotspot: en el Anfitrión apaga los datos móviles y enciende su hotspot. En el otro teléfono únete a ese hotspot en Wi-Fi. Luego Start en los dos."), 13f, Hud.DIM)
        col.addView(hotspotHelp, Hud.lp(c = this, top = 6))

        relayOnly = CheckBox(this).apply { text = TestPlan.t("Count only messages that came through the relay", "Contar solo mensajes que pasaron por el relevo"); setTextColor(Hud.INK); typeface = Hud.label(this@LinkActivity)
            setOnCheckedChangeListener { _, b -> LinkHub.relayOnly = b } }
        col.addView(relayOnly, Hud.lp(c = this, top = 6))

        col.addView(Hud.row(this, Hud.act(this, "START") { start() }, Hud.ghost(this, "STOP") { LinkHub.stop(); refresh() }.apply { minHeight = dp(60) }, gap = 8), Hud.lp(c = this, top = 14))

        val st = Hud.panel(this)
        status = Hud.lab(this, "", Hud.DIM); st.addView(status)
        big1 = Hud.num(this, "–", 28f); lab1 = Hud.lab(this, ""); big2 = Hud.num(this, "–", 28f); lab2 = Hud.lab(this, ""); big3 = Hud.num(this, "–", 28f); lab3 = Hud.lab(this, "")
        fun stack(a: TextView, b: TextView) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(a); addView(b) }
        st.addView(Hud.row(this, stack(big1, lab1), stack(big2, lab2), stack(big3, lab3)), Hud.lp(c = this, top = 8))
        events = Hud.num(this, "", 12f, Hud.DIM); st.addView(events, Hud.lp(c = this, top = 8))
        col.addView(st, Hud.lp(c = this, top = 14))

        col.addView(Hud.act(this, TestPlan.t("TEST · on the Receiver (the phone that walks)", "TEST · en el Receptor (el que camina)")) { startTest() }.apply { textSize = 14f }, Hud.lp(c = this, top = 14))

        testBox = Hud.panel(this).apply { visibility = View.GONE }
        testCode = Hud.lab(this, "", Hud.ACT); testBox.addView(testCode)
        testWords = Hud.text(this, "", 22f, Hud.INK, true); testBox.addView(testWords, Hud.lp(c = this, top = 6))
        ring = Ring(this); testBox.addView(ring, LinearLayout.LayoutParams(dp(130), dp(130)).apply { topMargin = dp(8); gravity = android.view.Gravity.CENTER_HORIZONTAL })
        goBtn = Hud.act(this, TestPlan.t("I'm there · go", "Ya llegué · empezar")) { go() }; testBox.addView(goBtn, Hud.lp(c = this, top = 8))
        testBox.addView(Hud.row(this, Hud.ghost(this, TestPlan.t("Skip", "Saltar")) { skip() }, Hud.ghost(this, TestPlan.t("Stop test", "Parar prueba")) { stopTest() }, gap = 6), Hud.lp(c = this, top = 8))
        testResult = Hud.num(this, "", 13f, Hud.ACT); testBox.addView(testResult, Hud.lp(c = this, top = 8))
        col.addView(testBox, Hud.lp(c = this, top = 10))

        col.addView(Hud.text(this, TestPlan.t("Signal strength cannot be read with Nearby, so the log keeps the link kind instead (Bluetooth or Wi-Fi). Volume goes to high while linked and comes back after.",
            "La intensidad de señal no se puede leer con Nearby; el registro guarda el tipo de enlace. El volumen sube al máximo mientras hay enlace y regresa después."), 12f, Hud.DIM), Hud.lp(c = this, top = 14))

        setContentView(hudPage(this, ScrollView(this).apply { addView(col) }))
        pickType(type); refresh()
    }

    private val statusL: (String) -> Unit = { s -> if (s != "tick") { lines.addFirst("${Logbook.now().substring(11, 19)}  $s"); while (lines.size > 8) lines.removeLast() }; refresh() }
    private val msgL: (String, List<String>) -> Unit = { kind, f -> if (testOn && kind == "M") { LinkHub.hostRtt.takeIf { it >= 0 }?.let { winDelays += it / 2 }; f.getOrNull(3)?.toIntOrNull()?.let { winHops += it } } }
    override fun onResume() { super.onResume(); LinkHub.listeners += statusL; LinkHub.messageListeners += msgL; ui.post(ticker) }
    override fun onPause() { super.onPause(); LinkHub.listeners -= statusL; LinkHub.messageListeners -= msgL; ui.removeCallbacks(ticker) }
    private val ticker = object : Runnable { override fun run() { refresh(); ui.postDelayed(this, 1000) } }
    override fun onDestroy() { testRun++; voice.close(); super.onDestroy() } // the link keeps running for the other screens

    private fun pickRole(r: LinkHub.Role) { role = r; roleChips.forEachIndexed { i, b -> Hud.setOn(b, LinkHub.Role.values()[i] == r) }; relayOnly.visibility = if (r == LinkHub.Role.RECEIVER) View.VISIBLE else View.GONE }
    private fun pickType(t: LinkHub.Type) { type = t; typeChips.forEachIndexed { i, b -> Hud.setOn(b, LinkHub.Type.values()[i] == t) }; hotspotHelp.visibility = if (t == LinkHub.Type.C) View.VISIBLE else View.GONE; pickRole(role) }
    private fun start() { LinkHub.start(this, role, type); refresh() }

    private fun refresh() {
        val h = LinkHub
        status.text = if (h.running) "● ${h.role.title} · ${h.type.code} ${h.type.title} · ${h.place} · battery ${h.batteryStart}% → ${h.battery(this)}% in ${(SystemClock.elapsedRealtime() - h.startedAt) / 60000} min".uppercase(Locale.US)
            else TestPlan.t("● stopped", "● detenido").uppercase()
        status.setTextColor(if (h.running && h.peers.isNotEmpty()) Hud.OK else if (h.running) Hud.ACT else Hud.DIM)
        when (h.role) {
            LinkHub.Role.HOST -> { big1.text = "${h.sent}"; lab1.text = "SENT"; big2.text = "${h.answered}"; lab2.text = "ANSWERED"; big3.text = if (h.answered > 0) "${h.rttSum / h.answered}" else "–"; lab3.text = "MS ROUND TRIP" }
            LinkHub.Role.RECEIVER -> { val exp = if (h.firstSeq < 0) 0 else h.maxSeq - h.firstSeq + 1
                big1.text = "${h.got}/$exp"; lab1.text = "ARRIVED"; big2.text = if (h.hostRtt >= 0) "${h.hostRtt / 2}" else "–"; lab2.text = "MS DELAY"
                big3.text = if (h.lastHops < 0) "–" else if (h.lastHops == 0) "direct" else "relay"; lab3.text = "VIA" }
            LinkHub.Role.RELAY -> { big1.text = "${h.passed}"; lab1.text = "PASSED ON"; big2.text = "${h.peers.size}"; lab2.text = "LINKED"; big3.text = "–"; lab3.text = "" }
        }
        events.text = (if (h.peers.isNotEmpty()) "linked: ${h.peers.values.joinToString()} · ${h.linkKind()}\n" else "") + lines.joinToString("\n")
    }

    // ---------------- TEST on the Receiver ----------------

    private fun startTest() {
        if (testOn) return
        if (!LinkHub.running || LinkHub.role != LinkHub.Role.RECEIVER) {
            val w = TestPlan.t("First: Host phone on Start. This phone: Receiver, same link type, then Start. Then TEST.", "Primero: el Anfitrión en Start. Este teléfono: Receptor, mismo tipo de enlace y Start. Luego TEST.")
            lines.addFirst(w); voice.say(w); refresh(); return
        }
        testOn = true; testRun++; testIdx = 0; testLines.clear(); testBox.visibility = View.VISIBLE; testResult.text = ""
        prompt()
    }
    private fun code() = "${LinkHub.type.code}-${TestPlan.LINK_STEPS[testIdx].code}"
    private fun prompt() {
        val st = TestPlan.LINK_STEPS[testIdx]
        val w = TestPlan.t(st.en, st.es) + " " + TestPlan.t("Then tap: I'm there.", "Luego toca: Ya llegué.")
        testCode.text = "${code()} · ${LinkHub.type.title.uppercase()} · ${testIdx + 1} / ${TestPlan.LINK_STEPS.size}"
        testWords.text = w; goBtn.visibility = View.VISIBLE; ring.label = ""; ring.progress = 0f
        voice.say(w)
    }
    private fun go() {
        if (!testOn || goBtn.visibility != View.VISIBLE) return
        goBtn.visibility = View.GONE
        val st = TestPlan.LINK_STEPS[testIdx]
        LinkHub.place = st.place; LinkHub.relayOnly = st.code == "LR"; relayOnly.isChecked = LinkHub.relayOnly
        voice.say(TestPlan.t("Stand still for one minute. Starting in 3.", "Quédate quieto un minuto. Empieza en 3."))
        countdown(testRun, 3)
    }
    private fun countdown(run: Int, n: Int) {
        if (run != testRun) return
        if (n == 0) { voice.buzz(250); winStartGot = LinkHub.got; winDelays.clear(); winHops.clear(); winBat = LinkHub.battery(this)
            LinkHub.log("test-start:${code()}", -1, -1, -1); measuring(run, TestPlan.LINK_STEPS[testIdx].seconds); return }
        ring.label = "$n"; ring.progress = n / 3f; voice.buzz(60)
        ui.postDelayed({ countdown(run, n - 1) }, 1000)
    }
    private fun measuring(run: Int, left: Int) {
        if (run != testRun) return
        val st = TestPlan.LINK_STEPS[testIdx]
        if (left <= 0) { finishStep(); return }
        ring.progress = left / st.seconds.toFloat(); ring.label = "$left"; ring.sub = "s"
        testWords.text = TestPlan.t("Measuring · arrived ${LinkHub.got - winStartGot}", "Midiendo · llegaron ${LinkHub.got - winStartGot}")
        if (left == 30) voice.say(TestPlan.t("Half way.", "Vamos a la mitad."))
        ui.postDelayed({ measuring(run, left - 1) }, 1000)
    }
    private fun finishStep() {
        val st = TestPlan.LINK_STEPS[testIdx]
        val n = LinkHub.got - winStartGot; val expected = st.seconds / 2; val pass = TestPlan.linkPass(n, expected)
        val delay = if (winDelays.isEmpty()) -1L else winDelays.sorted()[winDelays.size / 2]
        val via = when { winHops.isEmpty() -> ""; winHops.all { it == 0 } -> "direct"; winHops.all { it > 0 } -> "relay"; else -> "both" }
        val bat = LinkHub.battery(this)
        Logbook.append(this, "link-tests", "time,phone,link_type,code,place,seconds,expected,got,got_pc,delay_median_ms,came_via,link_kind,battery_start,battery_end,pass",
            listOf(Logbook.now(), android.os.Build.MODEL, LinkHub.type.code, code(), st.place, st.seconds, expected, n, n * 100 / expected, if (delay < 0) "" else delay, via, LinkHub.linkKind(), winBat, bat, pass))
        testLines += "%-7s %2d/%d %s %s".format(code(), n, expected, if (pass) "✓" else "✗", if (delay >= 0) "${delay}ms" else "")
        testResult.text = testLines.takeLast(5).joinToString("\n"); ring.sub = ""
        voice.say(TestPlan.t("Got $n of $expected.", "Llegaron $n de $expected."))
        next()
    }
    private fun next() {
        testIdx++; LinkHub.relayOnly = false; relayOnly.isChecked = false
        val run = testRun
        if (testIdx >= TestPlan.LINK_STEPS.size) {
            testOn = false; testRun++
            val ok = testLines.count { it.contains("✓") }
            val w = TestPlan.t("${LinkHub.type.title} finished. $ok of ${testLines.size} places passed. Come back, switch both phones to the next link type and run TEST again.",
                "${LinkHub.type.title} terminado. Pasaron $ok de ${testLines.size}. Regresa, cambia los dos teléfonos al siguiente tipo de enlace y corre TEST otra vez.")
            testWords.text = w; goBtn.visibility = View.GONE; ui.postDelayed({ voice.say(w) }, 1500); return
        }
        ui.postDelayed({ if (run == testRun) prompt() }, 1800)
    }
    private fun skip() { if (!testOn) return; testRun++; testLines += "%-7s skipped".format(code()); testResult.text = testLines.takeLast(5).joinToString("\n"); next() }
    private fun stopTest() { testRun++; testOn = false; LinkHub.relayOnly = false; relayOnly.isChecked = false; testBox.visibility = View.GONE; voice.say(TestPlan.t("Test stopped.", "Prueba detenida.")) }
}

package com.metavitae.fieldrig

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.util.Locale

/**
 * Two field checks Chat added (Nov 5):
 *  S  – Standing still: can this phone's motion sensors tell reliably that its holder stands still? (medical kit rule: still 3 s)
 *  SP – Speaker: when the OTHER phone plays a miss at full volume, can you hear it outdoors, and how far?
 */
class SensorsActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var voice: Voice
    private lateinit var motion: Motion
    private lateinit var live: TextView
    private lateinit var liveBig: TextView
    private lateinit var testBox: LinearLayout
    private lateinit var testCode: TextView
    private lateinit var testWords: TextView
    private lateinit var ring: Ring
    private lateinit var goBtn: Button
    private lateinit var heardRow: LinearLayout
    private lateinit var testResult: TextView

    private enum class Plan { S, SP }
    private var plan: Plan? = null
    private var idx = 0; private var run = 0
    private val done = mutableListOf<String>()
    // S window
    private var samples = 0; private var stillSamples = 0; private var firstStill3s = -1L; private var t0 = 0L
    // SP
    private var play = 0; private var heard = 0; private var askedAt = 0L; private var ackMs = -1L; private var pendingId = ""

    private fun dp(v: Int) = Hud.dpi(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        voice = Voice(this); motion = Motion(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(28)) }
        col.addView(Hud.header(this, TestPlan.t("Chat's new field checks", "Nuevas pruebas de campo"), TestPlan.t("Still & sound", "Quieto y sonido")))

        val p = Hud.panel(this)
        p.addView(Hud.lab(this, TestPlan.t("This phone right now", "Este teléfono ahora")))
        liveBig = Hud.num(this, "–", 34f, Hud.ACT); p.addView(liveBig)
        live = Hud.num(this, "", 13f, Hud.DIM); p.addView(live)
        col.addView(p, Hud.lp(c = this, top = 14))

        fun card(code: String, title: String, sub: String, go: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Hud.Glass(this@SensorsActivity, Hud.LINE_DIM, 0x1A5CE1E6, 8f); setPadding(dp(12), dp(10), dp(12), dp(10))
            isClickable = true; setOnClickListener { go() }
            addView(Hud.text(this@SensorsActivity, "$code · $title", 18f, Hud.INK, true)); addView(Hud.text(this@SensorsActivity, sub, 13f, Hud.DIM))
        }
        col.addView(card("S", TestPlan.t("Standing still", "Quieto"), TestPlan.t("On the HELPER's phone, nothing else needed. 8 runs of 12 s: still or walking, phone in hand or pocket.", "En el teléfono del AYUDANTE. 8 corridas de 12 s: quieto o caminando, en mano o bolsillo.")) { startPlan(Plan.S) }, Hud.lp(c = this, top = 14))
        col.addView(card("SP", TestPlan.t("Speaker outdoors", "Bocina en exterior"), TestPlan.t("On YOUR phone, link running. The other phone plays a miss at full volume; you say if you heard it, at 5 to 100 m.", "En TU teléfono, con enlace. El otro teléfono suena un fallo a todo volumen; dices si lo oíste, de 5 a 100 m.")) { startPlan(Plan.SP) }, Hud.lp(c = this, top = 10))
        col.addView(Hud.ghost(this, TestPlan.t("Play a miss here (check the sound)", "Sonar un fallo aquí (probar)")) { SoundFx.miss() }, Hud.lp(c = this, top = 10))

        testBox = Hud.panel(this).apply { visibility = View.GONE }
        testCode = Hud.lab(this, "", Hud.ACT); testBox.addView(testCode)
        testWords = Hud.text(this, "", 22f, Hud.INK, true); testBox.addView(testWords, Hud.lp(c = this, top = 6))
        ring = Ring(this); testBox.addView(ring, LinearLayout.LayoutParams(dp(130), dp(130)).apply { topMargin = dp(8); gravity = android.view.Gravity.CENTER_HORIZONTAL })
        goBtn = Hud.act(this, TestPlan.t("Ready · go", "Listo · ya")) { go() }; testBox.addView(goBtn, Hud.lp(c = this, top = 8))
        heardRow = Hud.row(this, Hud.act(this, TestPlan.t("HEARD IT", "LO OÍ")) { answer(true) }, Hud.ghost(this, TestPlan.t("NOT HEARD", "NO LO OÍ")) { answer(false) }.apply { minHeight = dp(60) }, gap = 8).apply { visibility = View.GONE }
        testBox.addView(heardRow, Hud.lp(c = this, top = 8))
        testBox.addView(Hud.row(this, Hud.ghost(this, TestPlan.t("Skip", "Saltar")) { skip() }, Hud.ghost(this, TestPlan.t("Stop test", "Parar prueba")) { stop() }, gap = 6), Hud.lp(c = this, top = 8))
        testResult = Hud.num(this, "", 13f, Hud.ACT); testBox.addView(testResult, Hud.lp(c = this, top = 8))
        col.addView(testBox, Hud.lp(c = this, top = 12))
        setContentView(hudPage(this, ScrollView(this).apply { addView(col) }))
    }

    private val ack: (String, List<String>) -> Unit = { kind, f -> if (kind == "A" && f.getOrNull(1) == pendingId) ackMs = SystemClock.elapsedRealtime() - askedAt }
    override fun onResume() { super.onResume(); motion.start(); ui.post(ticker); LinkHub.messageListeners += ack }
    override fun onPause() { super.onPause(); motion.stop(); ui.removeCallbacks(ticker); LinkHub.messageListeners -= ack }
    override fun onDestroy() { run++; voice.close(); super.onDestroy() }

    private val ticker = object : Runnable { override fun run() {
        val r = motion.report()
        liveBig.text = r.state.uppercase(Locale.US) + if (r.stillMs > 0) "  %.1f s".format(Locale.US, r.stillMs / 1000f) else ""
        live.text = "steps ${r.steps} · shake %.2f · turn %.2f · GPS %s · step sensor %s".format(Locale.US, r.shake, r.turn,
            if (r.gpsSpeed >= 0) "%.1f m/s".format(Locale.US, r.gpsSpeed) else "–", if (motion.hasStepSensor) "yes" else "no")
        if (plan == Plan.S && t0 > 0) { samples++; if (r.state == "still") stillSamples++; if (r.stillMs >= 3000 && firstStill3s < 0) firstStill3s = SystemClock.elapsedRealtime() - t0 }
        ui.postDelayed(this, 250)
    } }

    private fun startPlan(p: Plan) {
        if (p == Plan.SP && !LinkHub.running) {
            val w = TestPlan.t("Start the link first (Phone link, both phones, Start). The other phone must stay on the Phone link screen or here.", "Primero inicia el enlace (Phone link, los dos, Start).")
            testWords.text = w; testBox.visibility = View.VISIBLE; voice.say(w); return
        }
        plan = p; idx = 0; run++; done.clear(); testBox.visibility = View.VISIBLE; testResult.text = ""; prompt()
    }
    private fun total() = if (plan == Plan.S) TestPlan.STILL_STEPS.size else TestPlan.SPEAK_STEPS.size
    private fun prompt() {
        heardRow.visibility = View.GONE; goBtn.visibility = View.VISIBLE; ring.label = ""; ring.progress = 0f
        val w = if (plan == Plan.S) { val st = TestPlan.STILL_STEPS[idx]
            testCode.text = "${st.code} · ${idx + 1} / ${total()}"
            val where = if (st.where == "hand") TestPlan.t("phone in your hand", "teléfono en la mano") else TestPlan.t("phone in a pocket", "teléfono en el bolsillo")
            if (st.truth == "still") TestPlan.t("Stand still, $where, for 12 seconds. Tap go, then put it in place.", "Quédate quieto, $where, 12 segundos. Toca ya y acomódalo.")
            else TestPlan.t("Walk slowly, $where, for 12 seconds. Tap go, then put it in place.", "Camina despacio, $where, 12 segundos. Toca ya y acomódalo.")
        } else { val st = TestPlan.SPEAK_STEPS[idx]
            testCode.text = "${st.code} · ${idx + 1} / ${total()}"
            TestPlan.t("Walk to ${st.metres} metres from the other phone. Tap go: it plays a miss three times.", "Camina a ${st.metres} metros del otro teléfono. Toca ya: sonará un fallo tres veces.") }
        testWords.text = w; voice.say(w)
    }
    private fun go() {
        goBtn.visibility = View.GONE; val r = run
        if (plan == Plan.S) countdown(r, 5) { samples = 0; stillSamples = 0; firstStill3s = -1; t0 = SystemClock.elapsedRealtime(); measure(r, 12) }
        else { play = 0; heard = 0; nextPlay(r) }
    }
    private fun countdown(r: Int, n: Int, then: () -> Unit) {
        if (r != run) return
        if (n == 0) { voice.buzz(250); then(); return }
        ring.label = "$n"; ring.progress = n / 5f; voice.buzz(50)
        ui.postDelayed({ countdown(r, n - 1, then) }, 1000)
    }
    private fun measure(r: Int, left: Int) {
        if (r != run) return
        if (left <= 0) { finishS(); return }
        ring.label = "$left"; ring.progress = left / 12f; ring.sub = "s"
        ui.postDelayed({ measure(r, left - 1) }, 1000)
    }
    private fun finishS() {
        val st = TestPlan.STILL_STEPS[idx]; t0 = 0
        val pc = if (samples == 0) 0 else stillSamples * 100 / samples
        val pass = if (st.truth == "still") firstStill3s in 0..6000 else stillSamples * 10 <= samples   // walking: at most 10% called still
        Logbook.append(this, "still-tests", "time,phone,code,truth,where,samples,still_pc,first_still3s_ms,step_sensor,pass",
            listOf(Logbook.now(), android.os.Build.MODEL, st.code, st.truth, st.where, samples, pc, firstStill3s, motion.hasStepSensor, pass))
        result("${st.code} still $pc% of the time · 3 s still ${if (firstStill3s >= 0) "after %.1f s".format(Locale.US, firstStill3s / 1000f) else "never"} ${if (pass) "✓" else "✗"}", pass)
    }
    private fun nextPlay(r: Int) {
        if (r != run) return
        if (play >= TestPlan.SPEAK_PLAYS) { finishSP(); return }
        play++; ackMs = -1
        testWords.text = TestPlan.t("Listen… play $play of ${TestPlan.SPEAK_PLAYS}", "Escucha… sonido $play de ${TestPlan.SPEAK_PLAYS}")
        ui.postDelayed({ if (r != run) return@postDelayed; askedAt = SystemClock.elapsedRealtime(); pendingId = LinkHub.askPlay(); heardRow.visibility = View.VISIBLE }, 1500)
    }
    private fun answer(yes: Boolean) {
        if (plan != Plan.SP || heardRow.visibility != View.VISIBLE) return
        heardRow.visibility = View.GONE; if (yes) heard++
        val st = TestPlan.SPEAK_STEPS[idx]
        Logbook.append(this, "speaker-plays", "time,phone,code,metres,play,heard,ack_ms,link_type",
            listOf(Logbook.now(), android.os.Build.MODEL, st.code, st.metres, play, yes, ackMs, LinkHub.type.code))
        nextPlay(run)
    }
    private fun finishSP() {
        val st = TestPlan.SPEAK_STEPS[idx]; val pass = heard * 3 >= TestPlan.SPEAK_PLAYS * 2
        Logbook.append(this, "speaker-tests", "time,phone,code,metres,plays,heard,link_type,pass", listOf(Logbook.now(), android.os.Build.MODEL, st.code, st.metres, TestPlan.SPEAK_PLAYS, heard, LinkHub.type.code, pass))
        result("${st.code} ${st.metres} m · heard $heard of ${TestPlan.SPEAK_PLAYS} ${if (pass) "✓" else "✗"}", pass)
    }
    private fun result(line: String, pass: Boolean) {
        done += line; testResult.text = done.takeLast(5).joinToString("\n"); ring.sub = ""
        voice.say(if (pass) TestPlan.t("Got it.", "Bien.") else TestPlan.t("Missed.", "Fallado."))
        idx++; val r = run
        if (idx >= total()) { val ok = done.count { it.contains("✓") }; val w = TestPlan.t("Test finished. $ok of ${done.size} passed.", "Prueba terminada. Pasaron $ok de ${done.size}.")
            ui.postDelayed({ testWords.text = w; voice.say(w); plan = null }, 1500); return }
        ui.postDelayed({ if (r == run) prompt() }, 1800)
    }
    private fun skip() { if (plan == null) return; run++; done += "${testCode.text.toString().substringBefore(" ·")} skipped"; testResult.text = done.takeLast(5).joinToString("\n"); idx++; if (idx >= total()) { plan = null; testWords.text = "Done." } else prompt() }
    private fun stop() { run++; plan = null; t0 = 0; testBox.visibility = View.GONE; voice.say(TestPlan.t("Test stopped.", "Prueba detenida.")) }
}

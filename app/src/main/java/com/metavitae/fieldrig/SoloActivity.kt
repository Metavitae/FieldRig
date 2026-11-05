package com.metavitae.fieldrig

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.util.Locale

/**
 * SOLO RUN, on the phone that goes with you (founder, Nov 5: "I'm alone and have to do it myself").
 * One START. The base phone stays on a stand and watches; this phone tells you where to walk, tells the base phone
 * what to measure, and writes everything down. Every step is spoken; you only tap the one big button.
 */
class SoloActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var voice: Voice
    private lateinit var motion: Motion
    private lateinit var section: TextView
    private lateinit var code: TextView
    private lateinit var bar: View
    private lateinit var words: TextView
    private lateinit var ring: Ring
    private lateinit var big: Button
    private lateinit var no: Button
    private lateinit var results: TextView
    private lateinit var linkLine: TextView

    /** One step of the solo script. */
    private class Step(val sec: String, val code: String, val say: String, val button: String, val act: (SoloActivity, Step) -> Unit)
    private val steps = mutableListOf<Step>()
    private var idx = -1
    private var run = 0
    private var waitingFor: String? = null      // command id we wait for
    private var onResult: ((List<String>) -> Unit)? = null
    private val lines = mutableListOf<String>()
    private var passCount = 0; private var doneCount = 0

    private fun dp(v: Int) = Hud.dpi(this, v)
    private fun t(en: String, es: String) = TestPlan.t(en, es)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        voice = Voice(this); motion = Motion(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(24)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Hud.header(this, t("Solo run · this phone goes with you", "Prueba solo · este teléfono va contigo"), t("WITH ME", "CONMIGO")), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(Hud.ghost(this, "?") { Help.show(this, Help.SOLO) }.apply { textSize = 20f }, LinearLayout.LayoutParams(dp(56), dp(56)))
        col.addView(head)
        linkLine = Hud.lab(this, ""); col.addView(linkLine, Hud.lp(c = this, top = 8))

        val card = Hud.panel(this, pad = 14)
        section = Hud.lab(this, "", Hud.LINE); card.addView(section)
        code = Hud.lab(this, "", Hud.ACT); card.addView(code, Hud.lp(c = this, top = 4))
        val track = FrameLayout(this).apply { background = android.graphics.drawable.ColorDrawable(0xFF16343A.toInt()) }
        bar = View(this).apply { setBackgroundColor(Hud.ACT) }; track.addView(bar, FrameLayout.LayoutParams(0, -1))
        card.addView(track, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) })
        words = Hud.text(this, t("Put the other phone on its stand first and tap THIS PHONE STAYS on it. Then press START here.",
            "Primero pon el otro teléfono en su soporte y toca ESTE TELÉFONO SE QUEDA. Luego presiona START aquí."), 24f, Hud.INK, true)
        card.addView(words, Hud.lp(c = this, top = 12))
        ring = Ring(this); card.addView(ring, LinearLayout.LayoutParams(dp(140), dp(140)).apply { topMargin = dp(10); gravity = Gravity.CENTER_HORIZONTAL })
        big = Hud.act(this, "START") { bigPressed() }.apply { textSize = 22f; minHeight = dp(84) }
        card.addView(big, Hud.lp(c = this, top = 10)); Motion2.pulse(big)
        no = Hud.ghost(this, t("NOT HEARD", "NO LO OÍ")) { answer(false) }.apply { minHeight = dp(70); textSize = 18f; visibility = View.GONE }
        card.addView(no, Hud.lp(c = this, top = 8))
        card.addView(Hud.row(this, Hud.ghost(this, t("Skip step", "Saltar paso")) { skip() }, Hud.ghost(this, t("Repeat", "Repetir")) { voice.say(words.text.toString()) }, Hud.ghost(this, t("Stop", "Parar")) { stopRun() }, gap = 6), Hud.lp(c = this, top = 10))
        col.addView(card, Hud.lp(c = this, top = 12))

        val res = Hud.panel(this)
        res.addView(Hud.lab(this, t("Results so far", "Resultados")))
        results = Hud.num(this, "–", 13f, Hud.INK); res.addView(results, Hud.lp(c = this, top = 6))
        col.addView(res, Hud.lp(c = this, top = 12))
        setContentView(hudPage(this, ScrollView(this).apply { addView(col) }))
        buildScript()
    }

    private val msg: (String, List<String>) -> Unit = { kind, f ->
        if (kind == "Y" && f.getOrNull(1) == waitingFor) { waitingFor = null; val cb = onResult; onResult = null; cb?.invoke(f.drop(5)) }
        if (kind == "A" && f.getOrNull(1) == playId) playAck = SystemClock.elapsedRealtime() - playAt
    }
    override fun onResume() { super.onResume(); motion.start(); LinkHub.messageListeners += msg; ui.post(tick) }
    override fun onPause() { super.onPause(); motion.stop(); LinkHub.messageListeners -= msg; ui.removeCallbacks(tick) }
    override fun onDestroy() { run++; voice.close(); super.onDestroy() }
    private val tick = object : Runnable { override fun run() {
        linkLine.text = if (!LinkHub.running) t("● LINK OFF", "● SIN ENLACE") else if (LinkHub.peers.isEmpty()) t("● LOOKING FOR THE BASE PHONE…", "● BUSCANDO EL TELÉFONO BASE…")
            else "● ${t("BASE LINKED", "BASE ENLAZADA")} · ${LinkHub.type.code} ${LinkHub.linkKind()} · ${t("messages", "mensajes")} ${LinkHub.got}"
        linkLine.setTextColor(if (LinkHub.running && LinkHub.peers.isNotEmpty()) Hud.OK else Hud.ACT)
        ui.postDelayed(this, 700)
    } }

    // ---------------- the script ----------------

    private fun buildScript() {
        fun add(sec: String, code: String, say: String, button: String, act: (SoloActivity, Step) -> Unit) { steps += Step(sec, code, say, button, act) }
        val sCam = t("1 · Camera finds you", "1 · La cámara te encuentra")
        for (m in listOf(5, 10, 20, 30, 50)) add(sCam, "D%02d".format(m),
            t("Walk to $m metres in front of the base phone. Face it and stand still. Then tap I'm there.", "Camina a $m metros frente al teléfono base. Míralo y quédate quieto. Luego toca Ya llegué."),
            t("I'M THERE", "YA LLEGUÉ")) { a, s -> a.cmdDistance(s, m) }
        val sZone = t("2 · Head or neck?", "2 · ¿Cabeza o cuello?")
        for (m in listOf(10, 20, 30)) add(sZone, "Z%02d".format(m),
            t("Stand at $m metres facing the base phone, arms relaxed, very still. Tap I'm there.", "Párate a $m metros frente al teléfono base, brazos relajados, muy quieto. Toca Ya llegué."),
            t("I'M THERE", "YA LLEGUÉ")) { a, s -> a.cmdZones(s, m) }
        val sMove = t("3 · Are you moving?", "3 · ¿Te mueves?")
        for (truth in listOf("still", "walk", "jog")) for (where in listOf("hand", "pocket")) {
            val how = when (truth) { "still" -> t("stand still", "quédate quieto"); "walk" -> t("walk across", "camina de lado a lado"); else -> t("jog across", "trota de lado a lado") }
            val w = if (where == "hand") t("this phone in your hand", "este teléfono en la mano") else t("this phone in a pocket", "este teléfono en el bolsillo")
            add(sMove, "M-${truth.uppercase()}-${where.uppercase()}",
                t("Go to the 10 metre mark. When I say go, $how in front of the base, $w. Tap ready.", "Ve a la marca de 10 metros. Cuando diga ya, $how frente a la base, $w. Toca listo."),
                t("READY", "LISTO")) { a, s -> a.cmdMove(s, truth, where) }
        }
        val sStill = t("4 · Standing still", "4 · Quieto")
        for (where in listOf("hand", "pocket")) for (truth in listOf("still", "walk")) add(sStill, "S-${where.uppercase()}-${truth.uppercase()}",
            (if (truth == "still") t("Stand still for 12 seconds", "Quédate quieto 12 segundos") else t("Walk slowly for 12 seconds", "Camina despacio 12 segundos")) + ", " +
                (if (where == "hand") t("phone in your hand. Tap go.", "teléfono en la mano. Toca ya.") else t("phone in a pocket. Tap go, then pocket it.", "teléfono en el bolsillo. Toca ya y guárdalo.")),
            t("GO", "YA")) { a, s -> a.stillRun(s, truth, where) }
        val sSound = t("5 · Hear a miss · link range", "5 · Oír un fallo · alcance")
        for (m in listOf(5, 10, 25, 50, 75, 100)) add(sSound, "SP%03d".format(m),
            t("Walk to $m metres from the base phone. Tap I'm there. Then listen.", "Camina a $m metros del teléfono base. Toca Ya llegué. Luego escucha."),
            t("I'M THERE", "YA LLEGUÉ")) { a, s -> a.soundAndLink(s, m) }
        val sBt = t("6 · Bluetooth only", "6 · Solo Bluetooth")
        add(sBt, "A-SWITCH", t("Come back next to the base phone. Tap go: both phones switch to Bluetooth only.", "Regresa junto al teléfono base. Toca ya: los dos cambian a solo Bluetooth."), t("GO", "YA")) { a, s -> a.switchToA(s) }
        for (m in listOf(10, 25, 50, 100)) add(sBt, "A-L%03d".format(m),
            t("Walk to $m metres. Tap I'm there and stand still for 30 seconds.", "Camina a $m metros. Toca Ya llegué y quédate quieto 30 segundos."),
            t("I'M THERE", "YA LLEGUÉ")) { a, s -> a.linkOnly(s, m) }
        val sJudge = t("7 · Shot judge", "7 · Juez del disparo")
        val judgeAt = mapOf("crossbow" to 15, "longbow" to 30, "pistol" to 10, "longrifle" to 30, "shotgun" to 10, "scoped" to 40)
        for (wp in ShotJudge.WEAPONS) for (truth in listOf("still", "walk")) { val m = judgeAt[wp.id] ?: 15
            add(sJudge, "J-${wp.id.uppercase()}-${truth.uppercase()}",
                t("${wp.name} at $m metres. Go to the $m metre mark. When I say go, " + (if (truth == "still") "stand still" else "walk across") + ". Tap ready.",
                  "${wp.name} a $m metros. Ve a la marca de $m metros. Cuando diga ya, " + (if (truth == "still") "quédate quieto" else "camina de lado a lado") + ". Toca listo."),
                t("READY", "LISTO")) { a, st -> a.cmdJudge(st, wp, m, truth) } }
        add(t("Done", "Fin"), "SAVE", t("Walk back to the base phone. Tap save: both phones save their results.", "Regresa al teléfono base. Toca guardar: los dos guardan resultados."), t("SAVE", "GUARDAR")) { a, s -> a.saveAll(s) }
    }

    private fun bigPressed() {
        if (idx < 0) { startRun(); return }
        val st = steps.getOrNull(idx) ?: return
        if (big.tag == "answer") { answer(true); return }
        if (big.tag != "step") return
        big.tag = "busy"; big.isEnabled = false; big.alpha = 0.5f
        st.act(this, st)
    }

    private fun startRun() {
        if (!LinkHub.running || LinkHub.role != LinkHub.Role.RECEIVER) LinkHub.start(this, LinkHub.Role.RECEIVER, LinkHub.Type.B)
        run++; idx = -1; lines.clear(); passCount = 0; doneCount = 0
        big.isEnabled = false; big.alpha = 0.5f; big.text = "…"
        words.text = t("Looking for the base phone…", "Buscando el teléfono base…"); voice.say(words.text.toString())
        val r = run
        fun wait(n: Int) {
            if (r != run) return
            if (LinkHub.peers.isNotEmpty()) { voice.say(t("Base phone found.", "Teléfono base encontrado.")); ui.postDelayed({ next() }, 1500); return }
            if (n > 45) { words.text = t("I can't find the base phone. On it, open Field Rig and tap THIS PHONE STAYS. Bluetooth and Location on, on both.", "No encuentro el teléfono base. En él abre Field Rig y toca ESTE TELÉFONO SE QUEDA. Bluetooth y Ubicación encendidos."); voice.say(words.text.toString()); big.isEnabled = true; big.alpha = 1f; big.text = "START"; idx = -1; return }
            ui.postDelayed({ wait(n + 1) }, 1000)
        }
        wait(0)
    }

    private fun next() {
        idx++
        val st = steps.getOrNull(idx) ?: return
        section.text = st.sec; code.text = "${st.code} · ${idx + 1} / ${steps.size}"
        (bar.layoutParams as FrameLayout.LayoutParams).width = (bar.parent as View).width * idx / steps.size; bar.requestLayout()
        Motion2.swapText(words, st.say); Motion2.swapText(section, st.sec); ring.label = ""; ring.sub = ""; ring.progress = 0f
        big.text = st.button; big.tag = "step"; big.isEnabled = true; big.alpha = 1f; no.visibility = View.GONE
        voice.say(st.say)
    }

    private fun done(line: String, pass: Boolean?, spoken: String) {
        lines += line; if (pass != null) { doneCount++; if (pass) passCount++ }
        results.text = lines.takeLast(8).joinToString("\n")
        voice.say(spoken)
        val r = run
        waitVoice(r) { ui.postDelayed({ if (r == run) next() }, 900) }
    }
    private fun waitVoice(r: Int, then: () -> Unit) { if (r != run) return; if (voice.speaking) ui.postDelayed({ waitVoice(r, then) }, 200) else then() }

    private fun countdown(r: Int, n: Int, then: () -> Unit) {
        if (r != run) return
        if (n == 0) { voice.buzz(250); then(); return }
        ring.label = "$n"; ring.progress = n / 3f; voice.buzz(60)
        ui.postDelayed({ countdown(r, n - 1, then) }, 1000)
    }

    /** Sends a command to the base and waits for its answer (or gives up after [timeoutS]). */
    private fun ask(cmd: String, vararg args: Any, timeoutS: Int = 30, cb: (List<String>?) -> Unit) {
        if (LinkHub.peers.isEmpty()) { cb(null); return }
        val id = LinkHub.command(cmd, *args); waitingFor = id; onResult = { cb(it) }
        val r = run; val t0 = SystemClock.elapsedRealtime()
        words.text = t("The base phone is measuring…", "El teléfono base está midiendo…")
        fun spin() { if (r != run || waitingFor != id) return
            val el = (SystemClock.elapsedRealtime() - t0) / 1000f; ring.progress = 1 - el / timeoutS; ring.label = ""
            if (el > timeoutS) { waitingFor = null; onResult = null; cb(null); return }
            ui.postDelayed({ spin() }, 200) }
        spin()
    }
    private fun f(v: List<String>?, i: Int) = v?.getOrNull(i)?.toFloatOrNull() ?: -1f

    private fun log(st: Step, vararg cols: Any?) = Logbook.append(this, "solo", "time,phone,code,a,b,c,d,e,f,g,h,i,j", listOf(Logbook.now(), android.os.Build.MODEL, st.code) + cols.toList())

    // ---- 1 camera finds you ----
    private fun cmdDistance(st: Step, m: Int) = ask("D", m) { r ->
        if (r == null) { log(st, "no answer"); done("${st.code} base did not answer", false, t("The base phone did not answer.", "El teléfono base no contestó.")); return@ask }
        val one = f(r, 0); val oneD = f(r, 2); val max = f(r, 3); val maxD = f(r, 5); val mk = f(r, 1)
        val pass = one >= 50 || max >= 50
        log(st, m, one, mk, oneD, max, f(r, 4), maxD, f(r, 6))
        done("${st.code}  1× ${one.toInt()}%  zoom ${max.toInt()}%  dist ${if (oneD > 0) "%.1f".format(Locale.US, oneD) else "–"} / ${if (maxD > 0) "%.1f".format(Locale.US, maxD) else "–"} m ${if (pass) "✓" else "✗"}", pass,
            t("At $m metres the base saw your whole body ${one.toInt()} percent at normal zoom and ${max.toInt()} percent zoomed in.", "A $m metros la base vio tu cuerpo ${one.toInt()} por ciento normal y ${max.toInt()} por ciento con zoom."))
    }

    // ---- 2 head or neck ----
    private fun cmdZones(st: Step, m: Int) = ask("Z", m) { r ->
        if (r == null) { log(st, "no answer"); done("${st.code} base did not answer", false, t("The base phone did not answer.", "El teléfono base no contestó.")); return@ask }
        val names = listOf("head", "neck", "heart", "shoulder", "lower")
        val vals = names.indices.map { f(r, it) }
        val found = f(r, 5).toInt()
        val pass = vals[0] >= 0.8f && vals[1] >= 0.6f && vals[2] >= 0.6f
        log(st, m, *vals.map { "%.2f".format(Locale.US, it) }.toTypedArray(), found, f(r, 6), f(r, 7))
        done("${st.code}  head ${(vals[0] * 100).toInt()} neck ${(vals[1] * 100).toInt()} heart ${(vals[2] * 100).toInt()} shoulder ${(vals[3] * 100).toInt()} chest ${(vals[4] * 100).toInt()}% · body in $found/15 ${if (pass) "✓" else "✗"}", pass,
            t("At $m metres: head held ${(vals[0] * 100).toInt()} percent, neck ${(vals[1] * 100).toInt()}, heart ${(vals[2] * 100).toInt()}.", "A $m metros: cabeza ${(vals[0] * 100).toInt()} por ciento, cuello ${(vals[1] * 100).toInt()}, corazón ${(vals[2] * 100).toInt()}."))
    }

    // ---- 3 are you moving ----
    private fun cmdMove(st: Step, truth: String, where: String) {
        val r0 = run
        words.text = t("Get ready…", "Prepárate…")
        countdown(r0, 3) {
            voice.say(t("Go.", "Ya."))
            ui.postDelayed({
                if (r0 != run) return@postDelayed
                val mine = motion.report()
                ask("M", 10, timeoutS = 15) { r ->
                    val said = mine.state; val pass = said == TestPlan.truthWord(truth)
                    log(st, truth, where, said, mine.steps, mine.shake, mine.gpsSpeed, f(r, 0), f(r, 1))
                    done("${st.code}  phone said $said · camera ${if (f(r, 1) >= 0) "%.1f m/s".format(Locale.US, f(r, 1)) else "–"} ${if (pass) "✓" else "✗"}", pass,
                        t("You were ${TestPlan.truthWord(truth)}. This phone said $said.", "Ibas ${truth}. Este teléfono dijo $said."))
                }
            }, 3500)
        }
    }

    // ---- 7 shot judge: the base shoots you with each weapon, the judge says hit/miss and why ----
    private fun cmdJudge(st: Step, wp: ShotJudge.Weapon, m: Int, truth: String) {
        val r0 = run
        countdown(r0, 3) {
            voice.say(t("Go.", "Ya."))
            ui.postDelayed({
                if (r0 != run) return@postDelayed
                val mine = motion.report()
                ask("J", m, wp.id, timeoutS = 15) { r ->
                    if (r == null) { log(st, "no answer"); done("${st.code} base did not answer", false, t("The base phone did not answer.", "El teléfono base no contestó.")); return@ask }
                    val hit = r.getOrNull(0) == "true"; val zone = r.getOrNull(1) ?: ""; val why = r.getOrNull(2) ?: ""
                    log(st, wp.id, m, truth, mine.state, hit, zone, why, f(r, 3), f(r, 7))
                    done("${st.code}  ${if (hit) "HIT $zone" else "MISS"} · $why", null,
                        if (hit) t("${wp.name}: hit, $zone.", "${wp.name}: impacto, $zone.") else t("${wp.name}: miss. $why", "${wp.name}: fallado. $why"))
                }
            }, if (truth == "walk") 2500 else 800)
        }
    }

    // ---- 4 standing still (this phone alone) ----
    private fun stillRun(st: Step, truth: String, where: String) {
        val r0 = run
        countdown(r0, 3) {
            var samples = 0; var still = 0; var first3 = -1L; val t0 = SystemClock.elapsedRealtime()
            fun s() {
                if (r0 != run) return
                val el = SystemClock.elapsedRealtime() - t0; val rep = motion.report()
                samples++; if (rep.state == "still") still++; if (rep.stillMs >= 3000 && first3 < 0) first3 = el
                ring.progress = 1 - el / 12000f; ring.label = "${12 - el / 1000}"
                if (el < 12000) { ui.postDelayed({ s() }, 250); return }
                val pc = if (samples == 0) 0 else still * 100 / samples
                val pass = if (truth == "still") first3 in 0..6000 else still * 10 <= samples
                log(st, truth, where, samples, pc, first3)
                done("${st.code}  still $pc% · 3 s still ${if (first3 >= 0) "after %.1f s".format(Locale.US, first3 / 1000f) else "never"} ${if (pass) "✓" else "✗"}", pass,
                    if (pass) t("Got it.", "Bien.") else t("Missed.", "Fallado."))
            }
            voice.say(if (truth == "still") t("Stay still.", "Quieto.") else t("Walk.", "Camina."))
            s()
        }
    }

    // ---- 5 hear a miss + link range (link type B) ----
    private var playId = ""; private var playAt = 0L; private var playAck = -1L
    private var heardN = 0; private var playN = 0; private var linkGot0 = 0; private var curStep: Step? = null; private var curM = 0; private var linkPc = 0
    private fun soundAndLink(st: Step, m: Int) {
        val r0 = run; curStep = st; curM = m
        words.text = t("Measuring the link for 20 seconds…", "Midiendo el enlace 20 segundos…"); voice.say(words.text.toString())
        linkGot0 = LinkHub.got; val t0 = SystemClock.elapsedRealtime()
        fun l() {
            if (r0 != run) return
            val el = SystemClock.elapsedRealtime() - t0; ring.progress = 1 - el / 20000f; ring.label = "${20 - el / 1000}"
            if (el < 20000) { ui.postDelayed({ l() }, 250); return }
            linkPc = ((LinkHub.got - linkGot0) * 100 / 10).coerceAtMost(100)
            heardN = 0; playN = 0; nextPlay(r0)
        }
        l()
    }
    private fun nextPlay(r0: Int) {
        if (r0 != run) return
        val st = curStep ?: return
        if (playN >= 3) {
            val pass = heardN >= 2
            log(st, curM, "link_pc", linkPc, "heard", heardN, LinkHub.linkKind())
            big.tag = "busy"; no.visibility = View.GONE
            done("${st.code}  link $linkPc% · heard $heardN/3 ${if (pass) "✓" else "✗"}", pass,
                t("At $curM metres: link $linkPc percent, you heard $heardN of 3.", "A $curM metros: enlace $linkPc por ciento, oíste $heardN de 3."))
            return
        }
        playN++
        words.text = t("Listen… sound $playN of 3. Did you hear it?", "Escucha… sonido $playN de 3. ¿Lo oíste?")
        ui.postDelayed({
            if (r0 != run) return@postDelayed
            playAck = -1; playAt = SystemClock.elapsedRealtime(); playId = LinkHub.askPlay()
            big.text = t("HEARD IT", "LO OÍ"); big.tag = "answer"; big.isEnabled = true; big.alpha = 1f; no.visibility = View.VISIBLE
        }, 1500)
    }
    private fun answer(yes: Boolean) {
        if (big.tag != "answer") return
        big.tag = "busy"; big.isEnabled = false; big.alpha = 0.5f; no.visibility = View.GONE
        if (yes) heardN++
        Logbook.append(this, "speaker-plays", "time,phone,code,metres,play,heard,ack_ms,link_type",
            listOf(Logbook.now(), android.os.Build.MODEL, curStep?.code ?: "", curM, playN, yes, playAck, LinkHub.type.code))
        nextPlay(run)
    }

    // ---- 6 bluetooth only ----
    private fun switchToA(st: Step) {
        val r0 = run
        ask("LINK", "A", timeoutS = 8) { _ ->
            LinkHub.switchType(this, LinkHub.Type.A)
            words.text = t("Switching to Bluetooth only…", "Cambiando a solo Bluetooth…")
            fun w(n: Int) {
                if (r0 != run) return
                if (LinkHub.peers.isNotEmpty()) { log(st, "linked after s", n); done("${st.code}  Bluetooth only linked after $n s", true, t("Linked on Bluetooth only.", "Enlazados solo por Bluetooth.")); return }
                if (n > 60) { log(st, "no link"); done("${st.code}  Bluetooth only did not link", false, t("Bluetooth only did not link. Skipping.", "Solo Bluetooth no enlazó.")); return }
                ring.label = "$n"; ui.postDelayed({ w(n + 1) }, 1000)
            }
            w(0)
        }
    }
    private fun linkOnly(st: Step, m: Int) {
        val r0 = run; val g0 = LinkHub.got; val t0 = SystemClock.elapsedRealtime()
        words.text = t("Stand still. Measuring 30 seconds…", "Quieto. Midiendo 30 segundos…"); voice.say(words.text.toString())
        fun l() {
            if (r0 != run) return
            val el = SystemClock.elapsedRealtime() - t0; ring.progress = 1 - el / 30000f; ring.label = "${30 - el / 1000}"
            if (el < 30000) { ui.postDelayed({ l() }, 250); return }
            val got = LinkHub.got - g0; val pass = TestPlan.linkPass(got, 15)
            log(st, m, got, 15, LinkHub.linkKind(), LinkHub.hostRtt)
            done("${st.code}  $got/15 ${if (pass) "✓" else "✗"}", pass, t("Got $got of 15.", "Llegaron $got de 15."))
        }
        l()
    }

    // ---- done ----
    private fun saveAll(st: Step) {
        ask("SAVE", timeoutS = 10) { r ->
            val mine = Logbook.saveToDownloads(this)
            log(st, "base", r?.getOrNull(0) ?: "no answer")
            val w = t("All done. $passCount of $doneCount passed. Both phones saved their results. Tell Claude the run is done.", "Listo. Pasaron $passCount de $doneCount. Los dos guardaron. Dile a Claude que terminaste.")
            lines += "SAVED · this phone: $mine · base: ${r?.getOrNull(0) ?: "no answer"}"
            results.text = lines.takeLast(8).joinToString("\n"); words.text = w; voice.say(w)
            big.text = t("FINISHED", "TERMINADO"); big.tag = "end"; big.isEnabled = false
        }
    }

    private fun skip() {
        if (idx < 0) return
        run++; waitingFor = null; onResult = null; no.visibility = View.GONE
        lines += "${steps.getOrNull(idx)?.code ?: ""} skipped"; results.text = lines.takeLast(8).joinToString("\n")
        if (idx + 1 >= steps.size) return
        next()
    }
    private fun stopRun() {
        run++; waitingFor = null; onResult = null; idx = -1; no.visibility = View.GONE
        big.text = "START"; big.tag = null; big.isEnabled = true; big.alpha = 1f
        words.text = t("Stopped. Press START to begin again.", "Detenido. Presiona START para empezar de nuevo."); voice.say(words.text.toString())
    }
}

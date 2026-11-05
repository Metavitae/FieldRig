package com.metavitae.fieldrig

import java.util.Locale
import kotlin.math.abs

/**
 * The self-tests (same idea as Handloft's and LightComm's TEST): one list of coded steps per plan; the phone says
 * what to do, counts down, measures by itself, says "got it" or "missed", and writes every result to a CSV.
 * Codes match the printed plan in The Hunt's CC/Log.
 */
object TestPlan {
    fun es() = Locale.getDefault().language == "es"
    fun t(en: String, es: String) = if (es()) es else en

    // ---------- D: distances (live body finder) ----------
    data class CamStep(val code: String, val metres: Int, val maxZoom: Boolean, val tryNo: Int)
    val DISTANCES = listOf(5, 10, 20, 30, 50)
    const val TRIES = 3
    const val SAMPLE_MS = 4_000L
    val CAM_STEPS: List<CamStep> = DISTANCES.flatMap { m ->
        listOf(false, true).flatMap { z -> (1..TRIES).map { i -> CamStep("D%02d-%s-%d".format(Locale.US, m, if (z) "MAX" else "1X", i), m, z, i) } }
    }
    class CamSample {
        var frames = 0; var allFour = 0; var head = 0; var torso = 0; var arms = 0; var legs = 0
        var markerFrames = 0; var markerSeen = 0
        val dists = mutableListOf<Float>()
        fun addBody(b: BodyRead?) {
            frames++
            if (b == null) return
            if (b.allFour) allFour++; if (b.head) head++; if (b.torso) torso++; if (b.arms) arms++; if (b.legs) legs++
            if (b.distM > 0) dists += b.distM
        }
        fun addMarker(m: MarkerRead) { markerFrames++; if (m.seen) markerSeen++ }
        fun pc(n: Int, of: Int) = if (of == 0) 0 else n * 100 / of
        fun median(): Float = if (dists.isEmpty()) -1f else dists.sorted()[dists.size / 2]
        fun errorPc(real: Int): Int? = median().takeIf { it > 0 }?.let { Math.round((it - real) / real * 100) }
    }
    fun camPass(s: CamSample) = s.frames > 0 && s.allFour * 2 >= s.frames

    // ---------- Z: hit zones at SHOOT (head or heart versus neck, shoulder, lower chest) ----------
    data class ZoneStep(val code: String, val metres: Int, val aim: String, val tryNo: Int)
    val ZONE_DISTANCES = listOf(10, 20, 30)
    val ZONE_AIMS = listOf("head", "neck", "heart", "shoulder", "lower chest")
    val ZONE_STEPS: List<ZoneStep> = ZONE_DISTANCES.flatMap { m -> ZONE_AIMS.flatMap { z -> (1..2).map { i ->
        ZoneStep("Z%02d-%s-%d".format(Locale.US, m, z.replace(" ", "").uppercase().take(5), i), m, z, i) } } }
    fun zoneEs(z: String) = when (z) { "head" -> "la cabeza"; "neck" -> "el cuello"; "heart" -> "el corazón"; "shoulder" -> "el hombro"; "lower chest" -> "el pecho bajo"; else -> z }
    /** Most frequent zone in a burst (ignores frames with no body). */
    fun majority(zones: List<String>): String = zones.filter { it != "none" }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "none"

    // ---------- M: movement at SHOOT (target phone's report versus the truth) ----------
    data class MoveStep(val code: String, val truth: String, val where: String, val tryNo: Int)
    val MOVE_STEPS: List<MoveStep> = listOf("still", "walk", "jog").flatMap { tr -> listOf("hand", "pocket").flatMap { w -> (1..3).map { i ->
        MoveStep("M-${tr.uppercase()}-${w.uppercase()}-$i", tr, w, i) } } }
    /** The target phone's word for the truth. */
    fun truthWord(t: String) = when (t) { "still" -> "still"; "walk" -> "walking"; else -> "running" }

    // ---------- B: battery ----------
    data class BatStep(val code: String, val mode: String, val minutes: Int)
    val BAT_STEPS = listOf(BatStep("B-LIVE", "live", 10), BatStep("B-SHOT", "shot", 10))

    // ---------- S: standing-still check (medical kit rule: still 3 s), on the helper's phone ----------
    data class StillStep(val code: String, val truth: String, val where: String, val seconds: Int = 12)
    val STILL_STEPS = listOf("hand", "pocket").flatMap { w -> listOf("still", "walk").flatMap { tr -> (1..2).map { i ->
        StillStep("S-${w.uppercase()}-${tr.uppercase()}-$i", tr, w) } } }

    // ---------- SP: can a miss on the other phone's speaker be heard outdoors? ----------
    data class SpeakStep(val code: String, val metres: Int)
    val SPEAK_STEPS = listOf(5, 10, 25, 50, 75, 100).map { SpeakStep("SP%03d".format(Locale.US, it), it) }
    const val SPEAK_PLAYS = 3

    // ---------- L: link places, run once per link type (A, B, C) ----------
    data class LinkStep(val code: String, val place: String, val en: String, val es: String, val seconds: Int = 60)
    val LINK_STEPS = listOf(
        LinkStep("L00", "Side by side", "Phones side by side.", "Teléfonos lado a lado."),
        LinkStep("L10", "10 m", "Walk 10 metres away from the host phone.", "Aléjate 10 metros del teléfono anfitrión."),
        LinkStep("L25", "25 m", "Walk to 25 metres.", "Camina hasta 25 metros."),
        LinkStep("L50", "50 m", "Walk to 50 metres.", "Camina hasta 50 metros."),
        LinkStep("L100", "100 m", "Walk to 100 metres.", "Camina hasta 100 metros."),
        LinkStep("LB", "Body between", "Come back to 25 metres and turn your back to the host: your body between the phones.", "Regresa a 25 metros y dale la espalda al anfitrión: tu cuerpo entre los teléfonos."),
        LinkStep("LT", "Behind a tree", "Stand behind a tree or a wall, about 25 metres away.", "Párate detrás de un árbol o una pared, a unos 25 metros."),
        LinkStep("LR", "Via relay", "Only with a third phone: relay phone in the middle, you go past the furthest point that worked. Tap Skip if there is no third phone.", "Solo con un tercer teléfono: el relevo en medio, tú pasa del punto más lejano que funcionó. Toca Saltar si no hay tercer teléfono."),
    )
    fun linkPass(got: Int, expected: Int) = expected > 0 && got * 10 >= expected * 9

    @Suppress("unused") private fun near(a: Float, b: Float) = abs(a - b) < 1e-3
}

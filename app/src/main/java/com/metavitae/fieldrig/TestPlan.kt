package com.metavitae.fieldrig

import java.util.Locale
import kotlin.math.abs

/**
 * The self-tests (same idea as Handloft's and LightComm's TEST button): one list of coded steps; the phone says
 * what to do, counts down, measures by itself, says "got it" or "missed", and writes every result to tests.csv.
 * Codes match the printed plan in The Hunt's CC/Log.
 */
object TestPlan {
    fun es() = Locale.getDefault().language == "es"
    fun t(en: String, es: String) = if (es()) es else en

    // ---------- camera test (experiments 1 and 2) ----------

    /** One measuring try: helper at [metres], zoom 1x or the phone's highest. */
    data class CamStep(val code: String, val metres: Int, val maxZoom: Boolean, val tryNo: Int)

    val DISTANCES = listOf(5, 10, 20, 30, 50)
    const val TRIES = 3
    const val SAMPLE_MS = 4_000L

    /** D05-1X-1 … D50-MAX-3: 5 distances × (3 tries at 1x + 3 at the highest zoom) = 30 tries. */
    val CAM_STEPS: List<CamStep> = DISTANCES.flatMap { m ->
        listOf(false, true).flatMap { z -> (1..TRIES).map { i -> CamStep("D%02d-%s-%d".format(Locale.US, m, if (z) "MAX" else "1X", i), m, z, i) } }
    }

    /** What one 4-second try saw. */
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
        /** Distance error in percent of the real distance (+ = estimate too far), or null when no estimate. */
        fun errorPc(real: Int): Int? = median().takeIf { it > 0 }?.let { Math.round((it - real) / real * 100) }
    }

    /** A try passes when all four body parts were found in at least half the pictures. */
    fun camPass(s: CamSample) = s.frames > 0 && s.allFour * 2 >= s.frames

    // ---------- link test (experiment 3), run on the Receiver phone ----------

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

    /** A link step passes when at least 90% of the expected messages arrived. */
    fun linkPass(got: Int, expected: Int) = expected > 0 && got * 10 >= expected * 9
}

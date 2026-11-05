package com.metavitae.fieldrig

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One body point from the pose model, in 0..1 picture coordinates (upright picture). */
data class P(val x: Float, val y: Float, val vis: Float)

/** Which body parts were found, and the distance estimates. */
data class BodyRead(
    val head: Boolean, val torso: Boolean, val arms: Boolean, val legs: Boolean,
    /** Nose-to-ankle span as a share of picture height, or -1 when the feet or head are missing. */
    val bodyFrac: Float,
    /** Shoulder-middle to hip-middle span as a share of picture height, or -1. */
    val torsoFrac: Float,
    val distBodyM: Float, val distTorsoM: Float,
) {
    val allFour get() = head && torso && arms && legs
    /** Best single estimate: whole body when seen, otherwise torso. */
    val distM get() = if (distBodyM > 0) distBodyM else distTorsoM
}

/** Marker search result: largest patch of the chosen colour. */
data class MarkerRead(val seen: Boolean, val pixels: Int, val heightFrac: Float, val box: FloatArray?)

object Geometry {
    // MediaPipe pose landmark numbers.
    const val NOSE = 0; const val L_EYE = 2; const val R_EYE = 5
    const val L_SH = 11; const val R_SH = 12; const val L_EL = 13; const val R_EL = 14; const val L_WR = 15; const val R_WR = 16
    const val L_HIP = 23; const val R_HIP = 24; const val L_KN = 25; const val R_KN = 26; const val L_AN = 27; const val R_AN = 28

    /** Same threshold Orbgroove's framing coach uses. */
    const val MIN_VIS = 0.6f

    /** Nose to ankle is about 0.89 of standing height; shoulder-middle to hip-middle about 0.30.
     * Rough adult averages; the field test is what tells us how far off they are. */
    const val NOSE_ANKLE_SHARE = 0.89f
    const val TORSO_SHARE = 0.30f

    /** Upright fix from Orbgroove (POCO M6 Pro returned poses upside down): if the shoulders sit
     * below the hips, turn the pose 180 degrees. A standing target never trips it. */
    fun upright(pose: List<P>): List<P> {
        if (pose.size < 25) return pose
        val sh = (pose[L_SH].y + pose[R_SH].y) / 2; val hp = (pose[L_HIP].y + pose[R_HIP].y) / 2
        return if (sh <= hp) pose else pose.map { P(1 - it.x, 1 - it.y, it.vis) }
    }

    /**
     * focalPx: the lens focal length in picture pixels along the picture's height, already
     * multiplied by the zoom. heightM: the target's real height.
     * distance = real size * focal / size in picture.
     */
    fun read(pose: List<P>, picH: Int, focalPx: Float, heightM: Float): BodyRead {
        fun ok(vararg i: Int) = i.all { pose[it].vis >= MIN_VIS }
        val head = ok(NOSE) || ok(L_EYE, R_EYE)
        val torso = ok(L_SH, R_SH, L_HIP, R_HIP)
        val arms = ok(L_EL, L_WR) || ok(R_EL, R_WR)
        val legs = ok(L_KN, L_AN) || ok(R_KN, R_AN)
        var bodyFrac = -1f; var torsoFrac = -1f
        if (ok(NOSE) && (ok(L_AN) || ok(R_AN))) {
            val ank = max(if (ok(L_AN)) pose[L_AN].y else 0f, if (ok(R_AN)) pose[R_AN].y else 0f)
            bodyFrac = ank - pose[NOSE].y
        }
        if (torso) torsoFrac = abs((pose[L_HIP].y + pose[R_HIP].y) / 2 - (pose[L_SH].y + pose[R_SH].y) / 2)
        fun dist(frac: Float, share: Float) = if (frac > 0.01f && focalPx > 0) heightM * share * focalPx / (frac * picH) else -1f
        return BodyRead(head, torso, arms, legs, bodyFrac, torsoFrac, dist(bodyFrac, NOSE_ANKLE_SHARE), dist(torsoFrac, TORSO_SHARE))
    }

    /** Hue ranges (degrees) for the four marker colours, plus minimum saturation and brightness. */
    data class Colour(val name: String, val hueLo: Float, val hueHi: Float, val minSat: Float, val minVal: Float, val argb: Int)
    val COLOURS = listOf(
        Colour("Orange", 8f, 35f, 0.55f, 0.45f, 0xFFFF8C00.toInt()),
        Colour("Green", 80f, 160f, 0.45f, 0.30f, 0xFF22C55E.toInt()),
        Colour("Pink", 300f, 345f, 0.35f, 0.45f, 0xFFFF4FA3.toInt()),
        Colour("Blue", 195f, 250f, 0.50f, 0.30f, 0xFF3B82F6.toInt()),
    )

    fun matches(c: Colour, argb: Int): Boolean {
        val r = (argb shr 16 and 255) / 255f; val g = (argb shr 8 and 255) / 255f; val b = (argb and 255) / 255f
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
        if (mx < c.minVal || mx == 0f || d / mx < c.minSat) return false
        var h = when (mx) { r -> 60f * (((g - b) / d) % 6f); g -> 60f * ((b - r) / d + 2f); else -> 60f * ((r - g) / d + 4f) }
        if (h < 0) h += 360f
        return h in c.hueLo..c.hueHi
    }

    /** Largest connected patch of the colour in a small w x h picture (pixels as ARGB ints). */
    fun findMarker(px: IntArray, w: Int, h: Int, c: Colour, minPixels: Int = 6): MarkerRead {
        val hit = BooleanArray(w * h) { matches(c, px[it]) }
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var best = 0; var bx0 = 0; var by0 = 0; var bx1 = 0; var by1 = 0
        for (start in 0 until w * h) {
            if (!hit[start] || seen[start]) continue
            var sp = 0; stack[sp++] = start; seen[start] = true
            var n = 0; var x0 = w; var y0 = h; var x1 = 0; var y1 = 0
            while (sp > 0) {
                val i = stack[--sp]; val x = i % w; val y = i / w
                n++; x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                if (x > 0 && hit[i - 1] && !seen[i - 1]) { seen[i - 1] = true; stack[sp++] = i - 1 }
                if (x < w - 1 && hit[i + 1] && !seen[i + 1]) { seen[i + 1] = true; stack[sp++] = i + 1 }
                if (y > 0 && hit[i - w] && !seen[i - w]) { seen[i - w] = true; stack[sp++] = i - w }
                if (y < h - 1 && hit[i + w] && !seen[i + w]) { seen[i + w] = true; stack[sp++] = i + w }
            }
            if (n > best) { best = n; bx0 = x0; by0 = y0; bx1 = x1; by1 = y1 }
        }
        if (best < minPixels) return MarkerRead(false, best, 0f, null)
        return MarkerRead(true, best, (by1 - by0 + 1f) / h,
            floatArrayOf(bx0.toFloat() / w, by0.toFloat() / h, (bx1 + 1f) / w, (by1 + 1f) / h))
    }
}

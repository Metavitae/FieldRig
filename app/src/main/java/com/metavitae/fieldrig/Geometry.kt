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

/** Which body zone sits under the aim point (for the head-or-heart versus neck/shoulder/lower-chest question). */
data class ZoneRead(val zone: String, val headPx: Float, val heartPx: Float, val neckPx: Float)

object Zones {
    val NAMES = listOf("head", "neck", "heart", "shoulder", "lower chest", "torso", "arm", "leg", "miss")
    private fun d(ax: Float, ay: Float, bx: Float, by: Float) = kotlin.math.hypot(ax - bx, ay - by)
    /** Distance from point to segment. */
    private fun seg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax; val vy = by - ay; val l2 = vx * vx + vy * vy
        val t = if (l2 == 0f) 0f else (((px - ax) * vx + (py - ay) * vy) / l2).coerceIn(0f, 1f)
        return d(px, py, ax + t * vx, ay + t * vy)
    }
    /**
     * pose: upright picture coordinates 0..1; w,h: picture size in pixels; aim: aim point 0..1 (centre = 0.5,0.5).
     * Zones are drawn from the body's own proportions: head from the ears, heart a small disc left of the chest
     * centre (the person's left), neck between chin and shoulders.
     */
    fun at(pose: List<P>, w: Int, h: Int, aimX: Float = 0.5f, aimY: Float = 0.5f): ZoneRead {
        fun X(i: Int): Float = pose[i].x * w
        fun Y(i: Int): Float = pose[i].y * h
        val ax = aimX * w; val ay = aimY * h
        val shW = d(X(11), Y(11), X(12), Y(12)).coerceAtLeast(4f)
        val smx = (X(11) + X(12)) / 2; val smy = (Y(11) + Y(12)) / 2
        val hmx = (X(23) + X(24)) / 2; val hmy = (Y(23) + Y(24)) / 2
        val earW = d(X(7), Y(7), X(8), Y(8))
        val headR = maxOf(earW * 0.62f, shW * 0.3f)
        val hcx = X(0); val hcy = Y(0) - headR * 0.15f
        // heart: 35% down the torso, shifted toward the person's left shoulder (landmark 11)
        val hx = smx + (hmx - smx) * 0.32f + (X(11) - smx) * 0.28f
        val hy = smy + (hmy - smy) * 0.32f
        val heartR = shW * 0.11f
        val neckTop = hcy + headR; val neckR = headR * 0.55f
        val zone = when {
            d(ax, ay, hcx, hcy) <= headR -> "head"
            seg(ax, ay, hcx, neckTop, smx, smy) <= neckR && ay < smy + shW * 0.05f -> "neck"
            d(ax, ay, hx, hy) <= heartR -> "heart"
            d(ax, ay, X(11), Y(11)) <= shW * 0.2f || d(ax, ay, X(12), Y(12)) <= shW * 0.2f -> "shoulder"
            inTorso(ax, ay, X(11), Y(11), X(12), Y(12), X(24), Y(24), X(23), Y(23)) -> if (ay > hy + heartR && ay < smy + (hmy - smy) * 0.65f) "lower chest" else "torso"
            seg(ax, ay, X(11), Y(11), X(13), Y(13)) <= shW * 0.13f || seg(ax, ay, X(13), Y(13), X(15), Y(15)) <= shW * 0.11f ||
                seg(ax, ay, X(12), Y(12), X(14), Y(14)) <= shW * 0.13f || seg(ax, ay, X(14), Y(14), X(16), Y(16)) <= shW * 0.11f -> "arm"
            seg(ax, ay, X(23), Y(23), X(25), Y(25)) <= shW * 0.16f || seg(ax, ay, X(25), Y(25), X(27), Y(27)) <= shW * 0.13f ||
                seg(ax, ay, X(24), Y(24), X(26), Y(26)) <= shW * 0.16f || seg(ax, ay, X(26), Y(26), X(28), Y(28)) <= shW * 0.13f -> "leg"
            else -> "miss"
        }
        return ZoneRead(zone, headR * 2, heartR * 2, neckR * 2)
    }
    /** Aim points at the middle of each zone, in 0..1 picture coordinates (from one pose). */
    fun centers(pose: List<P>): Map<String, Pair<Float, Float>> {
        val sm = (pose[11].x + pose[12].x) / 2 to (pose[11].y + pose[12].y) / 2
        val hm = (pose[23].x + pose[24].x) / 2 to (pose[23].y + pose[24].y) / 2
        val head = pose[0].x to pose[0].y
        val neck = (head.first + sm.first) / 2 to (head.second * 0.35f + sm.second * 0.65f)
        val heart = (sm.first + (hm.first - sm.first) * 0.32f + (pose[11].x - sm.first) * 0.28f) to (sm.second + (hm.second - sm.second) * 0.32f)
        val shoulder = (pose[12].x + (sm.first - pose[12].x) * 0.15f) to pose[12].y
        val lower = (sm.first + (pose[12].x - sm.first) * 0.3f) to (sm.second + (hm.second - sm.second) * 0.55f)
        return mapOf("head" to head, "neck" to neck, "heart" to heart, "shoulder" to shoulder, "lower chest" to lower)
    }
    /**
     * Would a shot aimed at the middle of each zone still read as that zone a moment later? Aim points come from the
     * first frame; each later frame of the burst is checked. Returns zone -> share of frames that agree (0..1).
     */
    fun stability(frames: List<List<P>>, w: Int, h: Int): Map<String, Float> {
        if (frames.isEmpty()) return emptyMap()
        val aims = centers(frames.first())
        return aims.mapValues { (zone, a) -> frames.count { at(it, w, h, a.first, a.second).zone == zone }.toFloat() / frames.size }
    }

    private fun inTorso(px: Float, py: Float, vararg q: Float): Boolean {
        var inside = false; var j = 3
        for (i in 0 until 4) {
            val xi = q[i * 2]; val yi = q[i * 2 + 1]; val xj = q[j * 2]; val yj = q[j * 2 + 1]
            if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
}

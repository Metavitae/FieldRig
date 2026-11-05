package com.metavitae.fieldrig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {
    private fun standing(top: Float, bottom: Float): List<P> {
        // A simple standing figure: nose at top, ankles at bottom, everything visible.
        val span = bottom - top
        val pts = MutableList(33) { P(0.5f, top + span * 0.5f, 1f) }
        pts[Geometry.NOSE] = P(0.5f, top, 1f)
        pts[Geometry.L_SH] = P(0.45f, top + span * 0.17f, 1f); pts[Geometry.R_SH] = P(0.55f, top + span * 0.17f, 1f)
        pts[Geometry.L_HIP] = P(0.46f, top + span * 0.17f + span * (0.30f / 0.89f), 1f)
        pts[Geometry.R_HIP] = P(0.54f, top + span * 0.17f + span * (0.30f / 0.89f), 1f)
        pts[Geometry.L_AN] = P(0.47f, bottom, 1f); pts[Geometry.R_AN] = P(0.53f, bottom, 1f)
        return pts
    }

    @Test fun distanceFromHeight() {
        // 1.7 m person, focal 500 px, picture 640 px tall, body spans 0.2 of the picture.
        // Nose-ankle = 1.513 m -> 1.513 * 500 / 128 = 5.91 m.
        val r = Geometry.read(standing(0.4f, 0.6f), 640, 500f, 1.7f)
        assertTrue(r.allFour)
        assertEquals(5.91f, r.distBodyM, 0.02f)
        assertEquals(r.distBodyM, r.distTorsoM, 0.05f)
    }

    @Test fun twiceAsFarIsHalfTheSize() {
        val near = Geometry.read(standing(0.3f, 0.7f), 640, 500f, 1.7f).distM
        val far = Geometry.read(standing(0.4f, 0.6f), 640, 500f, 1.7f).distM
        assertEquals(2f, far / near, 0.01f)
    }

    @Test fun noFeetFallsBackToTorso() {
        val p = standing(0.2f, 0.9f).toMutableList()
        p[Geometry.L_AN] = P(0.47f, 0.9f, 0.1f); p[Geometry.R_AN] = P(0.53f, 0.9f, 0.1f)
        val r = Geometry.read(p, 640, 500f, 1.7f)
        assertFalse(r.legs)
        assertTrue(r.distBodyM < 0)
        assertTrue(r.distM > 0)
    }

    @Test fun upsideDownPoseIsTurned() {
        val flipped = standing(0.3f, 0.7f).map { P(1 - it.x, 1 - it.y, it.vis) }
        val fixed = Geometry.upright(flipped)
        assertTrue(fixed[Geometry.NOSE].y < fixed[Geometry.L_AN].y)
    }

    @Test fun findsOrangePatch() {
        val w = 40; val h = 30
        val px = IntArray(w * h) { 0xFF808080.toInt() }
        for (y in 10 until 16) for (x in 5 until 9) px[y * w + x] = 0xFFFF7A00.toInt()
        for (y in 2 until 4) for (x in 30 until 32) px[y * w + x] = 0xFFFF7A00.toInt() // small one
        val orange = Geometry.COLOURS.first { it.name == "Orange" }
        val m = Geometry.findMarker(px, w, h, orange)
        assertTrue(m.seen)
        assertEquals(24, m.pixels)
        assertEquals(6f / 30f, m.heightFrac, 0.001f)
        val blue = Geometry.COLOURS.first { it.name == "Blue" }
        assertFalse(Geometry.findMarker(px, w, h, blue).seen)
    }

    @Test fun greyIsNoColour() {
        Geometry.COLOURS.forEach { assertFalse(Geometry.matches(it, 0xFF9A9A9A.toInt())) }
        assertTrue(Geometry.matches(Geometry.COLOURS.first { it.name == "Pink" }, 0xFFFF4FA3.toInt()))
        assertTrue(Geometry.matches(Geometry.COLOURS.first { it.name == "Green" }, 0xFF22C55E.toInt()))
    }
}

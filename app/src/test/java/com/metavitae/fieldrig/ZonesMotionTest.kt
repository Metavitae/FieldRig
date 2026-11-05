package com.metavitae.fieldrig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZonesMotionTest {
    /** A standing figure 400 px tall in a 480 x 640 picture, facing the camera (person's left = picture right). */
    private fun body(): List<P> {
        val W = 480f; val H = 640f
        val p = MutableList(33) { P(0.5f, 0.5f, 1f) }
        fun set(i: Int, x: Float, y: Float) { p[i] = P(x / W, y / H, 1f) }
        set(0, 240f, 140f); set(2, 232f, 132f); set(5, 248f, 132f); set(7, 222f, 138f); set(8, 258f, 138f)
        set(12, 200f, 190f); set(11, 280f, 190f)   // shoulders: 11 is the person's left (picture right)
        set(14, 190f, 250f); set(13, 290f, 250f); set(16, 186f, 300f); set(15, 294f, 300f)
        set(24, 212f, 320f); set(23, 268f, 320f); set(26, 212f, 420f); set(25, 268f, 420f); set(28, 212f, 520f); set(27, 268f, 520f)
        return p
    }
    private fun at(x: Float, y: Float) = Zones.at(body(), 480, 640, x / 480f, y / 640f).zone

    @Test fun zones() {
        assertEquals("head", at(240f, 140f))
        assertEquals("neck", at(240f, 172f))
        assertEquals("shoulder", at(200f, 190f))
        assertEquals("torso", at(225f, 300f))
        assertEquals("leg", at(212f, 470f))
        assertEquals("miss", at(60f, 60f))
        // heart: 32% down the torso, shifted toward the person's left (picture right)
        val hx = 240f + (240f - 240f) * 0.32f + (280f - 240f) * 0.28f; val hy = 190f + (320f - 190f) * 0.32f
        assertEquals("heart", at(hx, hy))
        assertEquals("lower chest", at(225f, 260f))
    }

    @Test fun zoneSizes() {
        val z = Zones.at(body(), 480, 640)
        assertTrue(z.headPx > 20 && z.heartPx > 10 && z.heartPx < z.headPx)
    }

    @Test fun motionRules() {
        assertEquals("still", MotionRules.classify(0, 0.05f, -1f))
        assertEquals("walking", MotionRules.classify(2, 1.0f, -1f))
        assertEquals("running", MotionRules.classify(6, 2.0f, -1f))
        assertEquals("running", MotionRules.classify(0, 4.0f, -1f))
        assertEquals(0f, MotionRules.spread(listOf(9.8f, 9.8f, 9.8f)), 1e-4f)
        assertEquals("walking", MotionRules.classify(0, 0.05f, 1.2f)) // GPS says moving
    }

    @Test fun plans() {
        assertEquals(30, TestPlan.ZONE_STEPS.size)
        assertEquals(18, TestPlan.MOVE_STEPS.size)
        assertEquals(8, TestPlan.STILL_STEPS.size)
        assertEquals(6, TestPlan.SPEAK_STEPS.size)
        assertEquals("neck", TestPlan.majority(listOf("neck", "head", "neck", "none", "none")))
        assertEquals(TestPlan.ZONE_STEPS.size, TestPlan.ZONE_STEPS.map { it.code }.toSet().size)
    }

    @Test fun motionReportRoundTrip() {
        val r = MotionReport("walking", 3, 0.42f, 0.08f, 1.3f, 0)
        assertEquals(r, MotionReport.decode(r.encode().split("|")))
    }
}

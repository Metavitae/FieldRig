package com.metavitae.fieldrig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotJudgeTest {
    /** A standing figure centred in a 480 x 640 picture, chest centre on the aim point. */
    private fun body(): List<P> {
        val W = 480f; val H = 640f
        val p = MutableList(33) { P(0.5f, 0.5f, 1f) }
        fun set(i: Int, x: Float, y: Float) { p[i] = P(x / W, y / H, 1f) }
        set(0, 240f, 150f); set(7, 222f, 148f); set(8, 258f, 148f)
        set(12, 200f, 220f); set(11, 280f, 220f); set(14, 190f, 300f); set(13, 290f, 300f); set(16, 186f, 360f); set(15, 294f, 360f)
        set(24, 212f, 400f); set(23, 268f, 400f); set(26, 212f, 500f); set(25, 268f, 500f); set(28, 212f, 600f); set(27, 268f, 600f)
        return p
    }
    private val f = 500f  // focal px; shoulder 80 px wide at 10 m ≈ 1.6 m… fine for the maths
    private fun w(id: String) = ShotJudge.WEAPONS.first { it.id == id }

    @Test fun stillSteadyTargetIsHit() {
        val v = ShotJudge.judge(w("scoped"), body(), 30f, 0f, 0f, "still", 480, 640, f)
        assertTrue(v.hit); assertEquals("clean hit", v.reason)
    }
    @Test fun outOfRange() {
        val v = ShotJudge.judge(w("pistol"), body(), 35f, 0f, 0f, "still", 480, 640, f)
        assertFalse(v.hit); assertTrue(v.reason.startsWith("out of range"))
    }
    @Test fun slowBoltMissesARunner() {
        // crossbow bolt 60 m/s, 30 m: 0.5 s flight; runner at 3 m/s moves 1.5 m — far more than a body width
        val v = ShotJudge.judge(w("crossbow"), body(), 30f, 0f, 3f, "running", 480, 640, f)
        assertFalse(v.hit); assertTrue(v.reason.contains("moved")); assertEquals(1.5f, v.leadM, 0.01f)
    }
    @Test fun fastRifleStillHitsAWalker() {
        // rifle 800 m/s at 30 m: 0.0375 s; walker 1.3 m/s moves 5 cm — still on the body
        val v = ShotJudge.judge(w("scoped"), body(), 30f, 0f, 1.3f, "walking", 480, 640, f)
        assertTrue(v.hit)
    }
    @Test fun shakyHandMisses() {
        val v = ShotJudge.judge(w("longrifle"), body(), 60f, 2.5f, 0f, "still", 480, 640, f, 0.0f)
        assertFalse(v.hit); assertTrue(v.reason.contains("shook"))
    }
    @Test fun phoneWordUsedWhenCameraBlind() {
        val v = ShotJudge.judge(w("longbow"), body(), 30f, 0f, null, "running", 480, 640, f, 0.2f)
        assertEquals(3f * 30f / 55f, v.leadM, 0.01f)
    }
    @Test fun noBody() { assertFalse(ShotJudge.judge(w("crossbow"), null, 10f, 0f, 0f, null, 480, 640, f).hit) }
}

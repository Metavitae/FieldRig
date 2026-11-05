package com.metavitae.fieldrig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TestPlanTest {
    @Test fun cameraPlanHas30CodedTries() {
        assertEquals(30, TestPlan.CAM_STEPS.size)
        assertEquals("D05-1X-1", TestPlan.CAM_STEPS.first().code)
        assertEquals("D50-MAX-3", TestPlan.CAM_STEPS.last().code)
        assertEquals(30, TestPlan.CAM_STEPS.map { it.code }.toSet().size)
        // each distance: three at 1x, then three zoomed
        assertEquals(listOf(false, false, false, true, true, true), TestPlan.CAM_STEPS.take(6).map { it.maxZoom })
    }

    @Test fun cameraJudge() {
        val s = TestPlan.CamSample()
        val all = BodyRead(true, true, true, true, 0.3f, 0.1f, 10.4f, 10.0f)
        val part = BodyRead(true, true, false, false, -1f, 0.1f, -1f, 9.0f)
        repeat(6) { s.addBody(all) }; repeat(4) { s.addBody(part) }; repeat(2) { s.addBody(null) }
        assertTrue(TestPlan.camPass(s))       // 6 of 12 = half
        assertEquals(50, s.pc(s.allFour, s.frames))
        assertEquals(4, s.errorPc(10))        // median 10.4 m vs 10 m
        val empty = TestPlan.CamSample()
        assertFalse(TestPlan.camPass(empty))
        assertEquals(null, empty.errorPc(10))
    }

    @Test fun linkJudge() {
        assertTrue(TestPlan.linkPass(27, 30))
        assertFalse(TestPlan.linkPass(26, 30))
        assertFalse(TestPlan.linkPass(0, 0))
        assertEquals(8, TestPlan.LINK_STEPS.size)
    }
}

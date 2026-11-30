package com.mcarplay.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LacrosseProjectionPolicyTest {
    @Test fun identityIsConservative() {
        assertTrue(LacrosseProjectionPolicy.matches("e2lb", "General Motors"))
        assertFalse(LacrosseProjectionPolicy.matches("E2LB", "unknown"))
        assertFalse(LacrosseProjectionPolicy.matches("other", "General Motors"))
    }

    @Test fun explicitGeometryIsRequired() {
        assertFalse(LacrosseProjectionPolicy.reportedGeometry(null, 720L))
        assertFalse(LacrosseProjectionPolicy.reportedGeometry(Long.MAX_VALUE, 720L))
        assertTrue(LacrosseProjectionPolicy.reportedGeometry(1280L, 720L))
        assertNull(LacrosseProjectionPolicy.choose(1280, 720, false, 100, 60, 60))
        assertNull(LacrosseProjectionPolicy.choose(6008, 934, true, 100, 60, 60))
    }

    @Test fun noUpscalingAndNegotiatedFps() {
        assertEquals(LacrosseProjectionPolicy.Output(1280, 720, 100, 60), LacrosseProjectionPolicy.choose(1280, 720, true, 160, 60, 60))
        assertEquals(24, LacrosseProjectionPolicy.choose(1920, 1080, true, 100, 60, 24)?.fps)
    }

    @Test fun largeSurfacesAreBounded() {
        val p = requireNotNull(LacrosseProjectionPolicy.choose(3840, 2160, true, 100, 60, 60))
        assertEquals(1920, p.width)
        assertEquals(1080, p.height)
        assertEquals(50, p.scalePercent)
        assertEquals(15_000_000, LacrosseProjectionPolicy.bitrate(p.width, p.height, p.fps))
    }

    @Test fun highRateRequiresValidReceiverReport() {
        for (cap in listOf(-1, 0, 241, Int.MAX_VALUE)) {
            assertEquals(30, LacrosseProjectionPolicy.choose(1920, 1080, true, 100, 60, cap)?.fps)
        }
        for (cap in listOf(15, 24, 30, 40, 45, 50, 60, 120)) {
            assertEquals(minOf(60, cap), LacrosseProjectionPolicy.choose(1920, 1080, true, 100, 60, cap)?.fps)
        }
        assertEquals(30, LacrosseProjectionPolicy.choose(1920, 1080, true, 100, 30, 60)?.fps)
    }

    @Test fun bitrateBudgetAndLocalEncoderFallback() {
        assertEquals(8_000_000, LacrosseProjectionPolicy.bitrate(1920, 1080, 30))
        assertEquals(11_500_000, LacrosseProjectionPolicy.bitrate(1920, 1080, 45))
        assertEquals(15_000_000, LacrosseProjectionPolicy.bitrate(1920, 1080, 60))
        assertEquals(30, LacrosseProjectionPolicy.fallbackFps(60))
        assertEquals(30, LacrosseProjectionPolicy.fallbackFps(45))
        assertNull(LacrosseProjectionPolicy.fallbackFps(30))
        assertNull(LacrosseProjectionPolicy.fallbackFps(24))
    }

    @Test fun wideLayoutUsesSharedTouchGeometry() {
        val l = ProjectedDashboardLayout(2400, 800, 1920, 1080, true)
        val standard = ProjectedDashboardLayout(2400, 800, 1920, 1080)
        assertTrue(l.content.width > standard.content.width)
        assertEquals(0 to 0, l.sourcePoint(l.video.left, l.video.top, 1920, 1080))
        assertTrue(l.video.right < l.panel.left)
        assertTrue(l.controls.all { it.second.width > 0 && it.second.height > 0 })
    }
}

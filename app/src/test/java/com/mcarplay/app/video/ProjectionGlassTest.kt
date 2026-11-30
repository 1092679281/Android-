package com.mcarplay.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ProjectionGlassTest {
    @Test
    fun motionIsMonotonicAndClamped() {
        assertEquals(0f, ProjectionMotion.ease(-100L, 220L))
        assertEquals(1f, ProjectionMotion.ease(220L, 220L))
        assertEquals(1f, ProjectionMotion.ease(Long.MAX_VALUE, 220L))
        for (duration in listOf(100L, 220L)) {
            var previous = 0f
            for (i in 0..duration) {
                val next = ProjectionMotion.ease(i, duration)
                assertTrue(next in previous..1f)
                previous = next
            }
        }
    }

    @Test
    fun materialBoundsMatchActualPageGeometry() {
        val random = Random(36)
        var count = 0
        repeat(5000) {
            val h = random.nextInt(360, 1001)
            val w = random.nextInt(640, 3001)
            if (!ProjectedDashboardLayout.supports(w, h)) return@repeat
            val base = ProjectedDashboardLayout(w, h, 1920, 1080, true, shell = true)
            for (page in ProjectionPage.entries) {
                val layout = base.withPage(page)
                val panels = ProjectionGlass.panels(layout)
                assertTrue(panels.size in 2..3)
                assertEquals(layout.rail, panels.first())
                for (panel in panels) {
                    val n = ProjectionGlass.normalized(panel, h)
                    assertTrue(n[0] >= 0f && n[1] >= 0f && n[2] <= w.toFloat() / h && n[3] <= 1f)
                    assertTrue(n[2] > n[0] && n[3] > n[1])
                }
                count++
            }
        }
        assertTrue(ProjectionGlass.normalized(null, 800).all { it < 0f })
        println("Glass geometry: $count page configurations")
    }

    @Test
    fun pressFeedbackFollowsCapturedBoundsAndCancelsOutside() {
        val l = ProjectedDashboardLayout(2400, 800, 1920, 1080, true, shell = true)
        for (page in ProjectionPage.entries) {
            val layout = l.withPage(page)
            for ((_, r) in layout.dock + layout.tiles) {
                val router = DashboardTouchRouter()
                router.route(layout, r.left, r.top, true, 1920, 1080)
                assertEquals(r, router.pressedBounds())
                router.route(layout, -1, -1, true, 1920, 1080)
                assertNull(router.pressedBounds())
                assertNull(router.route(layout, r.left, r.top, false, 1920, 1080).page)
                assertNull(router.pressedBounds())
            }
            for ((action, r) in layout.controls) {
                val router = DashboardTouchRouter()
                router.route(layout, r.left, r.top, true, 1920, 1080)
                assertEquals(r, router.pressedBounds())
                assertEquals(action, router.route(layout, r.left, r.top, false, 1920, 1080).action)
                assertNull(router.pressedBounds())
            }
        }
        val router = DashboardTouchRouter()
        router.route(l, l.video.left, l.video.top, true, 1920, 1080)
        assertNull(router.pressedBounds())
        assertTrue(router.reset())
        assertFalse(router.reset())
    }
}

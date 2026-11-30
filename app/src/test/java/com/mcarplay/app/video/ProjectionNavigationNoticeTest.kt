package com.mcarplay.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class ProjectionNavigationNoticeTest {
    @Test
    fun onlyExplicitOngoingNavigationFromSupportedPackages() {
        val pkg = "com.autonavi.minimap"
        assertNotNull(ProjectionNavigationNoticePolicy.provider(pkg, "navigation", true, false, false))
        for (category in listOf(null, "msg", "call", "service", "transport", "Navigation")) {
            assertNull(ProjectionNavigationNoticePolicy.provider(pkg, category, true, false, false))
        }
        assertNull(ProjectionNavigationNoticePolicy.provider("evil.$pkg", "navigation", true, false, false))
        assertNull(ProjectionNavigationNoticePolicy.provider(pkg, "navigation", false, false, false))
        assertNull(ProjectionNavigationNoticePolicy.provider(pkg, "navigation", true, true, false))
        assertNull(ProjectionNavigationNoticePolicy.provider(pkg, "navigation", true, false, true))
    }

    @Test
    fun textIsBoundedAndControlCharactersAreRemoved() {
        val n = ProjectionNavigationNoticePolicy.notice("map", "前方\n右转\u202e", "  800 米\t")!!
        assertEquals("前方 右转", n.title)
        assertEquals("800 米", n.body)
        assertEquals("", ProjectionNavigationNoticePolicy.notice("map", "same", "same")!!.body)
        assertNull(ProjectionNavigationNoticePolicy.notice("map", " \n\t", null))
        assertEquals(160, ProjectionNavigationNoticePolicy.notice("map", "a".repeat(10000), null)!!.title.length)
    }

    @Test
    fun consentAndListenerLifecycleGateData() {
        val store = ProjectionNavigationNoticeStore()
        val owner = Any()
        val newer = Any()
        val n = ProjectionNavigationNotice("map", "right", "")
        assertNull(store.requestEpoch())
        store.attach(owner)
        store.setConnected(true)
        assertNull(store.requestEpoch())
        store.setEnabled(true)
        val epoch = store.requestEpoch()!!
        store.publish(epoch, n)
        assertEquals(n, store.snapshot(owner))
        store.publish(epoch, null)
        assertNull(store.snapshot(owner))
        store.setEnabled(false)
        store.publish(epoch, n)
        assertNull(store.snapshot(owner))
        store.setEnabled(true)
        store.publish(epoch, n)
        assertNull(store.snapshot(owner))
        val next = store.requestEpoch()!!
        store.attach(newer)
        store.publish(next, n)
        assertNull(store.snapshot(newer))
        store.detach(owner)
        store.publish(store.requestEpoch()!!, n)
        assertEquals(n, store.snapshot(newer))
        store.detach(newer)
        assertNull(store.requestEpoch())
        assertNull(store.snapshot(newer))
    }

    @Test
    fun randomizedConsentAndConnectionTransitions() {
        val store = ProjectionNavigationNoticeStore()
        val owner = Any()
        store.attach(owner)
        val random = Random(43)
        var enabled = false
        var connected = false
        var expected: ProjectionNavigationNotice? = null
        repeat(10000) {
            when (random.nextInt(4)) {
                0 -> {
                    enabled = random.nextBoolean()
                    store.setEnabled(enabled)
                    if (!enabled) expected = null
                }
                1 -> {
                    connected = random.nextBoolean()
                    store.setConnected(connected)
                    expected = null
                }
                else -> {
                    val n = if (random.nextBoolean()) ProjectionNavigationNotice("map", "$it", "") else null
                    store.requestEpoch()?.let { epoch -> store.publish(epoch, n) }
                    if (enabled && connected) expected = n
                }
            }
            assertEquals(expected, store.snapshot(owner))
            assertEquals(enabled && connected, store.requestEpoch() != null)
        }
        println("navigation consent transitions: 10000")
    }
}

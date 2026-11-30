package com.mcarplay.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class ProjectionCallNoticeTest {
    private val dialer = "com.example.dialer"

    @Test
    fun rejectsUnknownOrUntrustedCallNotices() {
        val random = Random(44)
        repeat(10_000) {
            val pkg = if (random.nextBoolean()) dialer else "com.example.other"
            val default = if (random.nextBoolean()) dialer else null
            val category = if (random.nextBoolean()) "call" else "missed_call"
            val type = random.nextInt(5)
            val ongoing = random.nextBoolean()
            val secret = random.nextBoolean()
            val summary = random.nextBoolean()
            val expected =
                if (pkg == default && category == "call" && !secret && !summary) {
                    when {
                        type == 1 -> ProjectionCallNotice.INCOMING
                        type == 2 && ongoing -> ProjectionCallNotice.ONGOING
                        else -> null
                    }
                } else {
                    null
                }
            assertEquals(expected, ProjectionCallNoticePolicy.classify(pkg, default, category, type, ongoing, secret, summary))
        }
        println("call classification combinations: 10000")
    }

    @Test
    fun prioritizesIncomingWithoutHidingRecovery() {
        val incoming = ProjectionCallNotice.INCOMING
        val ongoing = ProjectionCallNotice.ONGOING
        assertNull(ProjectionCallNoticePolicy.prioritize(emptyList()))
        assertEquals(ongoing, ProjectionCallNoticePolicy.prioritize(listOf(ongoing)))
        assertEquals(incoming, ProjectionCallNoticePolicy.prioritize(listOf(ongoing, incoming)))
        assertEquals(incoming, ProjectionCallNoticePolicy.prioritize(listOf(incoming, ongoing)))
        for (status in ProjectionSourceStatus.entries) {
            val expected = incoming.takeUnless { status == ProjectionSourceStatus.RECOVERING }
            assertEquals(expected, ProjectionCallNoticePolicy.visible(incoming, status))
            assertNull(ProjectionCallNoticePolicy.visible(null, status))
        }
    }

    @Test
    fun rejectsOldOwnerAndConsentEpochs() {
        val store = ProjectionNoticeStore<ProjectionCallNotice>()
        val a = Any()
        val b = Any()
        store.attach(a)
        store.setConnected(true)
        assertNull(store.requestEpoch())
        store.setEnabled(true)
        val first = store.requestEpoch()!!
        store.publish(first, ProjectionCallNotice.INCOMING)
        assertEquals(ProjectionCallNotice.INCOMING, store.snapshot(a))
        store.attach(b)
        store.detach(a)
        store.publish(first, ProjectionCallNotice.INCOMING)
        assertNull(store.snapshot(a))
        assertNull(store.snapshot(b))
        val second = store.requestEpoch()!!
        store.publish(second, ProjectionCallNotice.ONGOING)
        assertEquals(ProjectionCallNotice.ONGOING, store.snapshot(b))
        store.setEnabled(false)
        store.publish(second, ProjectionCallNotice.INCOMING)
        assertNull(store.snapshot(b))
        store.setEnabled(true)
        store.publish(second, ProjectionCallNotice.INCOMING)
        assertNull(store.snapshot(b))
        store.detach(b)
        assertNull(store.requestEpoch())
    }

    @Test
    fun randomizedSessionTransitionsNeverExposeStaleStatus() {
        val store = ProjectionNoticeStore<ProjectionCallNotice>()
        val owners = List(3) { Any() }
        val random = Random(440)
        var owner: Any? = null
        var enabled = false
        var connected = false
        var expected: ProjectionCallNotice? = null
        var staleEpoch: Long? = null
        repeat(10_000) {
            when (random.nextInt(6)) {
                0 -> {
                    val next = random.nextBoolean()
                    if (next != enabled) {
                        staleEpoch = store.requestEpoch() ?: staleEpoch
                        expected = null
                    }
                    enabled = next
                    store.setEnabled(enabled)
                }
                1 -> {
                    staleEpoch = store.requestEpoch() ?: staleEpoch
                    connected = random.nextBoolean()
                    store.setConnected(connected)
                    expected = null
                }
                2 -> {
                    staleEpoch = store.requestEpoch() ?: staleEpoch
                    owner = owners.random(random)
                    store.attach(owner!!)
                    expected = null
                }
                3 -> {
                    val target = owners.random(random)
                    if (owner === target) {
                        staleEpoch = store.requestEpoch() ?: staleEpoch
                        owner = null
                        expected = null
                    }
                    store.detach(target)
                }
                4 -> {
                    val n = listOf(null, ProjectionCallNotice.INCOMING, ProjectionCallNotice.ONGOING).random(random)
                    store.requestEpoch()?.let {
                        store.publish(it, n)
                        expected = n
                    }
                }
                5 -> staleEpoch?.let { store.publish(it, ProjectionCallNotice.INCOMING) }
            }
            for (candidate in owners) {
                assertEquals(expected.takeIf { candidate === owner && enabled && connected }, store.snapshot(candidate))
            }
        }
        println("call lifecycle transitions: 10000")
    }
}

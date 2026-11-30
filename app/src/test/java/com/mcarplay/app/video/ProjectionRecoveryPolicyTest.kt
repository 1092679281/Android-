package com.mcarplay.app.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ProjectionRecoveryPolicyTest {
    @Test
    fun cooldownIsLimitedToFailedPeerAndExpires() {
        val policy = ProjectionRecoveryPolicy()
        policy.recordLocalFailure("AA", 100L)
        assertFalse(policy.allowsDashboard("aa", 600099L))
        assertTrue(policy.allowsDashboard("AA", 600100L))
        assertTrue(policy.allowsDashboard("BB", 101L))
        assertTrue(policy.allowsDashboard(null, 101L))
    }

    @Test
    fun failuresOfDifferentPeersDoNotClearEachOthersCooldown() {
        val policy = ProjectionRecoveryPolicy(100L)
        policy.recordLocalFailure("AA", 10L)
        policy.recordLocalFailure("bb", 30L)
        assertFalse(policy.allowsDashboard(" aa ", 40L))
        assertFalse(policy.allowsDashboard("BB", 40L))
        assertTrue(policy.allowsDashboard("AA", 110L))
        assertFalse(policy.allowsDashboard("BB", 110L))
        assertTrue(policy.allowsDashboard("BB", 130L))
    }

    @Test
    fun expiredAndOldestEntriesAreRemovedFromBoundedCache() {
        val policy = ProjectionRecoveryPolicy(100L)
        repeat(17) { policy.recordLocalFailure("peer-$it", it.toLong()) }
        assertTrue(policy.allowsDashboard("peer-0", 17L))
        assertFalse(policy.allowsDashboard("peer-1", 17L))
        assertFalse(policy.allowsDashboard("peer-16", 17L))
        assertTrue(policy.allowsDashboard("peer-16", 116L))
        policy.recordLocalFailure("peer-1", 120L)
        assertFalse(policy.allowsDashboard("peer-1", 121L))
    }

    @Test
    fun codecWindowUsesOffsetAndDoesNotMutateOriginal() {
        val buffer = ByteBuffer.wrap(byteArrayOf(0, 1, 2, 3, 4))
        buffer.position(1)
        val view = requireNotNull(codecOutputWindow(buffer, 2, 2))
        assertArrayEquals(byteArrayOf(2, 3), ByteArray(view.remaining()).also(view::get))
        assertTrue(buffer.position() == 1 && buffer.limit() == 5)
        assertNull(codecOutputWindow(buffer, Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(codecOutputWindow(buffer, -1, 2))
    }
}

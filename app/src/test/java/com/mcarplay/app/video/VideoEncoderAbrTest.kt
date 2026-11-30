package com.mcarplay.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEncoderAbrTest {
    @Test
    fun dropsBitrateOnSevereStallAndEnforcesCooldown() {
        val abr = VideoEncoderAbr(minBitrateBps = 2_000_000, maxBitrateBps = 10_000_000, initialBitrateBps = 8_000_000)

        val drop = abr.onFrameWritten(frameBytes = 32_000, writeNanos = 30_000_000L, nowMs = 1_000L)
        assertNotNull(drop)
        assertEquals(5_200_000, drop!!.bitrateBps)
        assertTrue(drop.reason.startsWith("severe-stall"))

        // 决策本身不能修改状态：只有 MediaCodec 接受后才提交。
        assertEquals(8_000_000, abr.currentBitrate)
        assertTrue(abr.onApplied(drop, 1_000L))
        assertEquals(5_200_000, abr.currentBitrate)
        // 成功提交后 1500ms 内抑制重复调整。
        assertNull(abr.onFrameWritten(frameBytes = 32_000, writeNanos = 35_000_000L, nowMs = 2_000L))

        // 冷却结束后再次严重阻塞可继续下探并受下限保护
        val secondDrop = abr.onFrameWritten(frameBytes = 32_000, writeNanos = 35_000_000L, nowMs = 2_600L)
        assertNotNull(secondDrop)
        assertEquals(3_380_000, secondDrop!!.bitrateBps)
        assertTrue(abr.onApplied(secondDrop, 2_600L))
        assertEquals(3_380_000, abr.currentBitrate)
    }

    @Test
    fun recoversGraduallyAfterSustainedHealthyFrames() {
        val abr = VideoEncoderAbr(minBitrateBps = 2_000_000, maxBitrateBps = 8_000_000, initialBitrateBps = 6_000_000)
        var decision: VideoEncoderAbr.Decision? = null
        var now = 1_000L
        repeat(200) {
            now += 17L
            val next = abr.onFrameWritten(frameBytes = 12_000, writeNanos = 1_000_000L, nowMs = now)
            if (next != null) {
                decision = next
                assertTrue(abr.onApplied(next, now))
            }
        }
        assertNotNull(decision)
        assertEquals(6_750_000, decision!!.bitrateBps)
        assertTrue(decision!!.reason.startsWith("recovery"))
        assertEquals(6_750_000, abr.currentBitrate)
    }

    @Test
    fun rejectedCodecRequestDoesNotFalsifyCurrentBitrate() {
        val abr = VideoEncoderAbr(minBitrateBps = 2_000_000, maxBitrateBps = 10_000_000, initialBitrateBps = 8_000_000)
        val proposal = requireNotNull(abr.onFrameWritten(32_000, 30_000_000L, 1_000L))
        assertEquals(5_200_000, proposal.bitrateBps)
        // Simulates MediaCodec.setParameters() throwing before the new bitrate is accepted.
        abr.onRejected(1_000L)
        assertEquals(8_000_000, abr.currentBitrate)
        assertNull(abr.onFrameWritten(32_000, 30_000_000L, 1_100L))
        val retry = requireNotNull(abr.onFrameWritten(32_000, 30_000_000L, 2_600L))
        assertEquals(5_200_000, retry.bitrateBps)
        assertEquals(8_000_000, abr.currentBitrate)
        assertTrue(abr.onApplied(retry, 2_600L))
        assertEquals(5_200_000, abr.currentBitrate)
    }

    @Test
    fun staleDecisionCannotOverwriteLaterSuccessfulCommit() {
        val abr = VideoEncoderAbr(minBitrateBps = 2_000_000, maxBitrateBps = 10_000_000, initialBitrateBps = 8_000_000)
        val first = requireNotNull(abr.onFrameWritten(32_000, 30_000_000L, 1_000L))
        val duplicate = requireNotNull(abr.onFrameWritten(32_000, 30_000_000L, 1_001L))
        assertTrue(abr.onApplied(first, 1_002L))
        assertTrue(!abr.onApplied(duplicate, 1_003L))
        assertEquals(5_200_000, abr.currentBitrate)
    }
}

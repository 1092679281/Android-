package com.mcarplay.app.video

/**
 * 线程安全的闭环 AIMD 编码码率决策器（纯状态机，JVM 单测直测）。
 *
 * 仅用于手机端 MediaCodec 编码/转码路径：
 *  - 根据每帧写入耗时 EWMA 与瞬时有效吞吐，在 5GHz 干扰/弱网下主动降码率以保 60fps；
 *  - 拥塞阶段**绝不**额外请求 IDR 关键帧，避免巨帧进一步挤爆内核 TCP 队列；
 *  - 连续 180 帧健康后再小步爬坡恢复画质，并带 1500ms 调节冷却防 QP 呼吸闪烁。
 */
internal class VideoEncoderAbr(
    private val minBitrateBps: Int,
    private val maxBitrateBps: Int,
    initialBitrateBps: Int,
    private val congestThresholdMs: Float = 9.0f,
    private val severeStallMs: Float = 24.0f,
    private val healthyThresholdMs: Float = 3.0f,
    private val minStepIntervalMs: Long = 1_500L,
) {
    data class Decision(
        val bitrateBps: Int,
        val reason: String,
        /** Applied bitrate when this decision was calculated; protects against stale commits. */
        val fromBitrateBps: Int,
    )

    private val lock = Any()
    private var currentBitrateBps = initialBitrateBps.coerceIn(minBitrateBps, maxBitrateBps)
    private var ewmaWriteMs = 1.0f
    private var consecutiveHealthyFrames = 0
    private var lastAdjustAtMs = 0L
    private var lastRejectedAtMs: Long? = null

    val currentBitrate: Int get() = synchronized(lock) { currentBitrateBps }

    /** Update the model only AFTER MediaCodec.setParameters() returns successfully. */
    fun onApplied(
        decision: Decision,
        nowMs: Long,
    ): Boolean =
        synchronized(lock) {
            if (currentBitrateBps != decision.fromBitrateBps) return@synchronized false
            currentBitrateBps = decision.bitrateBps
            lastAdjustAtMs = nowMs
            lastRejectedAtMs = null
            if (decision.reason.startsWith("recovery(")) consecutiveHealthyFrames = 0
            true
        }

    /** Hardware rejected bitrate update: retain the old rate and throttle retries. */
    fun onRejected(nowMs: Long) {
        synchronized(lock) { lastRejectedAtMs = nowMs }
    }

    fun onFrameWritten(
        frameBytes: Int,
        writeNanos: Long,
        nowMs: Long,
        runtimeCeilingBps: Int = maxBitrateBps,
    ): Decision? =
        synchronized(lock) {
            val writeMs = writeNanos / 1_000_000f
            ewmaWriteMs = ewmaWriteMs * 0.82f + writeMs * 0.18f

            val linkStarved =
                writeMs > 4.0f &&
                    frameBytes > 4_096 &&
                    ((frameBytes * 8_000.0) / writeMs) < (currentBitrateBps * 0.75)

            if (writeMs < healthyThresholdMs && ewmaWriteMs < healthyThresholdMs && !linkStarved) {
                consecutiveHealthyFrames++
            } else {
                consecutiveHealthyFrames = 0
            }

            if (lastAdjustAtMs > 0L && nowMs - lastAdjustAtMs < minStepIntervalMs) return@synchronized null
            val rejectedAt = lastRejectedAtMs
            if (rejectedAt != null && nowMs - rejectedAt < minStepIntervalMs) return@synchronized null

            val ceiling = runtimeCeilingBps.coerceIn(minBitrateBps, maxBitrateBps)
            val nextBps: Int
            val reason: String
            when {
                currentBitrateBps > ceiling -> {
                    nextBps = ceiling
                    reason = "runtime-budget"
                }
                writeMs >= severeStallMs || ewmaWriteMs >= congestThresholdMs * 1.6f -> {
                    nextBps = (currentBitrateBps * 0.65f).toInt().coerceAtLeast(minBitrateBps)
                    reason = "severe-stall(write=${"%.1f".format(writeMs)}ms,ewma=${"%.1f".format(ewmaWriteMs)}ms)"
                }

                ewmaWriteMs >= congestThresholdMs || linkStarved -> {
                    nextBps = (currentBitrateBps * 0.82f).toInt().coerceAtLeast(minBitrateBps)
                    reason = "congestion(ewma=${"%.1f".format(ewmaWriteMs)}ms,starved=$linkStarved)"
                }

                consecutiveHealthyFrames >= 180 && currentBitrateBps < ceiling -> {
                    nextBps = (currentBitrateBps + 750_000).coerceAtMost(ceiling)
                    reason = "recovery(ewma=${"%.1f".format(ewmaWriteMs)}ms)"
                }

                else -> return@synchronized null
            }

            if (nextBps == currentBitrateBps) return@synchronized null
            Decision(nextBps, reason, currentBitrateBps)
        }
}

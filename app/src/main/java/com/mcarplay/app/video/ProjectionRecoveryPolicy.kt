package com.mcarplay.app.video

import java.util.Locale

/** Local dashboard failure only: never infer a codec fault from a network disconnect. */
internal class ProjectionRecoveryPolicy(
    private val cooldownMs: Long = 600_000L,
) {
    private val failedPeers = LinkedHashMap<String, Long>()

    @Synchronized
    fun recordLocalFailure(
        peer: String?,
        nowMs: Long,
    ) {
        val key = peerKey(peer) ?: return
        failedPeers.entries.removeAll { (_, failedAt) -> !isCoolingDown(failedAt, nowMs) }
        failedPeers.remove(key)
        failedPeers[key] = nowMs
        while (failedPeers.size > MAX_TRACKED_PEERS) {
            failedPeers.remove(failedPeers.keys.first())
        }
    }

    @Synchronized
    fun allowsDashboard(
        peer: String?,
        nowMs: Long,
    ): Boolean {
        val key = peerKey(peer) ?: return true
        val failedAt = failedPeers[key] ?: return true
        if (isCoolingDown(failedAt, nowMs)) return false
        failedPeers.remove(key)
        return true
    }

    private fun peerKey(peer: String?): String? = peer?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)

    private fun isCoolingDown(
        failedAt: Long,
        nowMs: Long,
    ): Boolean = nowMs >= failedAt && nowMs - failedAt < cooldownMs

    private companion object {
        const val MAX_TRACKED_PEERS = 16
    }
}

/** MediaCodec BufferInfo describes the actual output window, not the full capacity. */
internal fun codecOutputWindow(
    buffer: java.nio.ByteBuffer,
    offset: Int,
    size: Int,
): java.nio.ByteBuffer? {
    if (offset < 0 || size < 0 || offset.toLong() + size > buffer.capacity()) return null
    return buffer
        .duplicate()
        .apply {
            clear()
            position(offset)
            limit(offset + size)
        }.slice()
}

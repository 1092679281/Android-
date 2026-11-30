package com.mcarplay.app.audio

/**
 * Reassemble partial stereo-16-bit PCM frames without silently discarding
 * the 1–3 trailing bytes of a producer chunk. Producers must feed chunks in
 * source order; the AudioSender serializes append + queue publication.
 */
internal class ExternalPcmAligner(
    private val frameAlignment: Int = 4,
) {
    init {
        require(frameAlignment > 0)
    }

    private var pending = ByteArray(0)

    fun append(chunk: ByteArray): ByteArray? {
        if (chunk.isEmpty()) return null
        if (pending.isEmpty() && chunk.size % frameAlignment == 0) return chunk
        val size = pending.size + chunk.size
        val completeSize = size - size % frameAlignment
        if (completeSize == 0) {
            pending += chunk
            return null
        }
        val ready = ByteArray(completeSize)
        pending.copyInto(ready)
        val fromChunk = completeSize - pending.size
        chunk.copyInto(ready, pending.size, 0, fromChunk)
        val trailing = chunk.size - fromChunk
        pending = if (trailing == 0) ByteArray(0) else chunk.copyOfRange(fromChunk, chunk.size)
        return ready
    }

    fun reset() {
        pending = ByteArray(0)
    }
}

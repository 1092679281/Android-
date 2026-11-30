package com.mcarplay.app.video

/** Whole-second media timestamps. Unknown or invalid duration is never displayed as 0:00. */
internal data class ProjectionPlaybackTime(
    val elapsedSeconds: Long,
    val durationSeconds: Long,
) {
    val elapsed: String get() = format(elapsedSeconds)
    val duration: String get() = format(durationSeconds)

    companion object {
        fun from(
            positionMs: Long,
            durationMs: Long,
        ): ProjectionPlaybackTime? {
            if (durationMs <= 0L || positionMs < 0L) return null
            return ProjectionPlaybackTime(positionMs.coerceAtMost(durationMs) / 1_000L, durationMs / 1_000L)
        }

        private fun format(seconds: Long): String {
            val minutes = (seconds / 60) % 60
            val secondText = (seconds % 60).toString().padStart(2, '0')
            return if (seconds >= 3_600L) {
                "${seconds / 3_600}:${minutes.toString().padStart(2, '0')}:$secondText"
            } else {
                "$minutes:$secondText"
            }
        }
    }
}

/** Extrapolate from the media provider's monotonic update timestamp, not the polling time. */
internal object ProjectionMediaClock {
    fun positionAt(
        positionMs: Long,
        durationMs: Long,
        playing: Boolean,
        speed: Float,
        anchorMs: Long,
        nowMs: Long,
    ): Long {
        if (positionMs < 0L || durationMs <= 0L) return -1L
        val base = positionMs.coerceAtMost(durationMs)
        if (!playing || !speed.isFinite() || anchorMs <= 0L || nowMs <= anchorMs) return base
        // Double arithmetic avoids Long overflow even with corrupted provider timestamps or speed.
        val delta = (nowMs - anchorMs).toDouble() * speed
        return (base.toDouble() + delta).coerceIn(0.0, durationMs.toDouble()).toLong().coerceAtMost(durationMs)
    }
}

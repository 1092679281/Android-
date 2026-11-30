package com.mcarplay.app.video

/** Explicit preference 30/60, bounded by a valid positive receiver maxFPS. */
internal object SourceFpsPolicy {
    /** Validate the wire value before narrowing Long to Int. Missing/malformed is conservative. */
    fun reportedMaxOrDefault(raw: Long?): Int = raw?.takeIf { it in 1L..240L }?.toInt() ?: 30

    fun effective(
        requested: Int,
        receiverMax: Int,
    ): Int {
        val selected = if (requested >= 60) 60 else 30
        val cap = receiverMax.takeIf { it in 1..240 } ?: selected
        return minOf(selected, cap)
    }
}

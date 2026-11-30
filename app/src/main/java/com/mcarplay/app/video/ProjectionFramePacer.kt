package com.mcarplay.app.video

/** GL-thread-only output budget. A late render never schedules a catch-up burst. */
internal class ProjectionFramePacer(
    fps: Int,
) {
    private var rate = fps.coerceIn(1, 120)
    val intervalNs get() = (1_000_000_000L + rate - 1) / rate
    private var nextAllowedNs: Long? = null
    private var lastRenderNs: Long? = null

    fun updateRate(fps: Int) {
        val next = fps.coerceIn(1, 120)
        if (next == rate) return
        rate = next
        nextAllowedNs = lastRenderNs?.plus(intervalNs)
    }

    var sourcePending = false
        private set
    var coalesced = 0L
        private set

    fun sourceArrived() {
        if (sourcePending) coalesced++
        sourcePending = true
    }

    fun delayMs(nowNs: Long): Long {
        val remaining = ((nextAllowedNs ?: nowNs) - nowNs).coerceAtLeast(0L)
        return (remaining + 999_999L) / 1_000_000L
    }

    fun rendered(startNs: Long) {
        sourcePending = false
        val previous = nextAllowedNs
        // Preserve sub-ms phase despite Handler rounding; large stalls rebase, never burst.
        val lateness = previous?.let { startNs - it } ?: Long.MAX_VALUE
        nextAllowedNs = if (previous != null && lateness in 0..999_999L) previous + intervalNs else startNs + intervalNs
        lastRenderNs = startNs
    }
}

/** Only visible changes require a texture upload. Album art identity is checked by the caller. */
internal data class DashboardVisualKey(
    val clock: String,
    val date: String,
    val title: String?,
    val artist: String?,
    val playing: Boolean,
    val hasAccess: Boolean,
    val progressPixels: Int,
    val art: Any?,
    val mediaIdentity: Any? = null,
    val widgets: ProjectionWidgetStatus? = null,
    val playbackTime: ProjectionPlaybackTime? = null,
    val capabilities: ProjectionMediaCapabilities = ProjectionMediaCapabilities.NONE,
) {
    fun widgetsChangedFrom(old: DashboardVisualKey?): Boolean =
        old == null || clock != old.clock || date != old.date || widgets != old.widgets

    fun changesFrom(old: DashboardVisualKey?): DashboardDirty {
        if (old == null) return DashboardDirty(true, true, true)
        val panel =
            date != old.date ||
                title != old.title ||
                artist != old.artist ||
                playing != old.playing ||
                hasAccess != old.hasAccess ||
                art !== old.art ||
                mediaIdentity != old.mediaIdentity ||
                capabilities != old.capabilities
        val progress = !panel && (progressPixels != old.progressPixels || playbackTime != old.playbackTime)
        return DashboardDirty(clock != old.clock, panel, progress)
    }
}

internal data class DashboardDirty(
    val rail: Boolean,
    val panel: Boolean,
    val progress: Boolean,
) {
    val any get() = rail || panel || progress
}

/** Preserve the established bitrate budget; do not force an impossible AVC level at high FPS. */
internal object ProjectionEncoderPolicy {
    fun initialBitrate(
        width: Int,
        height: Int,
        fps: Int,
    ): Int {
        val pixels = (width.toLong() * height).coerceIn(0L, 10_000_000L)
        val base = (pixels * 6L).coerceIn(2_000_000L, 10_000_000L)
        return (if (fps >= 60) base * 3 / 2 else base).coerceAtMost(15_000_000L).toInt()
    }

    fun fitsAvcLevel4(
        width: Int,
        height: Int,
        fps: Int,
    ): Boolean {
        if (width <= 0 || height <= 0 || fps <= 0) return false
        val blocks = ((width.toLong() + 15) / 16) * ((height.toLong() + 15) / 16)
        return blocks <= 8192 && blocks * fps <= 245760 && initialBitrate(width, height, fps) <= 20_000_000
    }
}

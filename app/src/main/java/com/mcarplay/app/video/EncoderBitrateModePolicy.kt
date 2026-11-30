package com.mcarplay.app.video

/**
 * Prefer constant bitrate for the local AVC encoder when the selected hardware encoder advertises it.
 * VBR remains a compatibility fallback because some OEM codecs reject CBR at configure time.
 */
internal object EncoderBitrateModePolicy {
    enum class Mode { CBR, VBR }

    fun attempts(cbrSupported: Boolean): List<Mode> = if (cbrSupported) listOf(Mode.CBR, Mode.VBR) else listOf(Mode.VBR)
}

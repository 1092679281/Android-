package com.mcarplay.app.video

import org.junit.Assert.assertEquals
import org.junit.Test

class EncoderBitrateModePolicyTest {
    @Test
    fun prefersCbrAndKeepsVbrAsConfigureFallbackWhenSupported() {
        assertEquals(
            listOf(EncoderBitrateModePolicy.Mode.CBR, EncoderBitrateModePolicy.Mode.VBR),
            EncoderBitrateModePolicy.attempts(cbrSupported = true),
        )
    }

    @Test
    fun usesVbrOnlyWhenHardwareDoesNotAdvertiseCbr() {
        assertEquals(
            listOf(EncoderBitrateModePolicy.Mode.VBR),
            EncoderBitrateModePolicy.attempts(cbrSupported = false),
        )
    }
}

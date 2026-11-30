package com.mcarplay.app.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalPcmAlignerTest {
    @Test
    fun joinsUnalignedProducerChunksWithoutLosingOrDuplicatingBytes() {
        val pcm = ByteArray(128) { it.toByte() }
        val aligner = ExternalPcmAligner(4)
        val output = java.io.ByteArrayOutputStream()
        val sizes = listOf(1, 2, 3, 5, 7, 31, 17, 19, 43)
        var offset = 0
        for (size in sizes) {
            if (offset >= pcm.size) break
            val end = minOf(offset + size, pcm.size)
            aligner.append(pcm.copyOfRange(offset, end))?.let(output::write)
            offset = end
        }
        if (offset < pcm.size) aligner.append(pcm.copyOfRange(offset, pcm.size))?.let(output::write)
        assertArrayEquals(pcm, output.toByteArray())
    }

    @Test
    fun resetDoesNotLeakPartialSampleIntoNextAudioSession() {
        val aligner = ExternalPcmAligner(4)
        assertNull(aligner.append(byteArrayOf(1, 2, 3)))
        aligner.reset()
        assertArrayEquals(byteArrayOf(9, 8, 7, 6), aligner.append(byteArrayOf(9, 8, 7, 6)))
    }

    @Test
    fun alignedFastPathRetainsChunkDataAndNoExtraPadding() {
        val aligner = ExternalPcmAligner(4)
        val chunk = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        assertArrayEquals(chunk, aligner.append(chunk))
        assertNull(aligner.append(byteArrayOf(9)))
        assertArrayEquals(byteArrayOf(9, 10, 11, 12), aligner.append(byteArrayOf(10, 11, 12)))
    }
}

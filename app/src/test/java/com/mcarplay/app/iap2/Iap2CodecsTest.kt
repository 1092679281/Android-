package com.mcarplay.app.iap2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Iap2CodecsTest {
    // ---- 链路层 ----

    @Test
    fun linkPacketChecksumSumsToZero() {
        val packet =
            Iap2LinkPacket.encode(
                Iap2LinkPacket.LinkPacket(
                    control = Iap2LinkPacket.CTRL_ACK,
                    seq = 3,
                    ack = 7,
                    sessionId = Iap2LinkPacket.SESSION_CONTROL,
                    payload = byteArrayOf(0x40, 0x40, 0x00, 0x08, 0x1D, 0x00),
                ),
            )
        assertTrue(Iap2LinkPacket.verify(packet))
    }

    @Test
    fun linkPacketRoundTrip() {
        val original =
            Iap2LinkPacket.LinkPacket(
                control = 0xC0,
                seq = 11,
                ack = 22,
                sessionId = 1,
                payload = "hello iap2".encodeToByteArray(),
            )
        val decoded = Iap2LinkPacket.decode(Iap2LinkPacket.encode(original))
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }

    @Test
    fun linkPacketRejectsCorruptedChecksum() {
        val bytes =
            Iap2LinkPacket.encode(
                Iap2LinkPacket.LinkPacket(0x40, 1, 1, 0, byteArrayOf(1, 2, 3)),
            )
        bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte()
        assertNull(Iap2LinkPacket.decode(bytes))
    }

    // ---- CSM 分帧 ----

    @Test
    fun csmFrameHeaderIs4040LengthAndId() {
        val frame = Iap2Csm.encode(Iap2MessageIds.START_IDENTIFICATION)
        assertEquals(0x40, frame[0].toInt() and 0xFF)
        assertEquals(0x40, frame[1].toInt() and 0xFF)
        assertEquals(frame.size, ((frame[2].toInt() and 0xFF) shl 8) or (frame[3].toInt() and 0xFF))
        assertEquals(
            Iap2MessageIds.START_IDENTIFICATION,
            ((frame[4].toInt() and 0xFF) shl 8) or (frame[5].toInt() and 0xFF),
        )
    }

    @Test
    fun csmParserReassemblesFramesAcrossChunks() {
        val frameA = Iap2Csm.encode(0x1D00)
        val frameB = Iap2Csm.encode(0x1D02, Iap2Csm.u8(1, 2))
        val stream = frameA + frameB
        val parser = Iap2Csm.Parser()

        // 按字节喂入，模拟最极端的分片
        val frames = stream.flatMap { byte -> parser.offer(byteArrayOf(byte)) }

        assertEquals(2, frames.size)
        assertEquals(0x1D00, frames[0].messageId)
        assertEquals(0x1D02, frames[1].messageId)
        assertArrayEquals(frameA, Iap2Csm.encode(frames[0].messageId, frames[0].body))
    }

    @Test
    fun csmParserSkipsGarbageBeforeFrame() {
        val parser = Iap2Csm.Parser()
        val frames = parser.offer(byteArrayOf(0x12, 0x34, 0x56) + Iap2Csm.encode(0x4300))
        assertEquals(1, frames.size)
        assertEquals(0x4300, frames[0].messageId)
    }

    // ---- TLV 参数体 ----

    @Test
    fun tlvParamsRoundTrip() {
        val body =
            Iap2Csm.group(
                17,
                Iap2Csm.u16(0, 0),
                Iap2Csm.string(1, "blue"),
                Iap2Csm.param(3, byteArrayOf(1, 2, 3, 4, 5, 6)),
            ) + Iap2Csm.string(0, "Sonata") + Iap2Csm.u16List(6, intArrayOf(0x5000, 0x4301))

        val params = Iap2Csm.parseParams(body)
        assertEquals(3, params.size)
        assertEquals(17, params[0].id)
        assertEquals("Sonata", params[1].asString())
        assertEquals(listOf(0x5000, 0x4301), params[2].asU16List())

        val children = Iap2Csm.parseParams(params[0].value)
        assertEquals(3, children.size)
        assertEquals(0, children[0].id)
        assertEquals("blue", children[1].asString())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), children[2].value)
    }

    @Test
    fun strictTlvParserAcceptsEmptyAndCompleteStreams() {
        val empty = Iap2Csm.parseParamsStrict(byteArrayOf())
        assertTrue(empty.isValid)
        assertTrue(empty.params!!.isEmpty())

        val body = Iap2Csm.string(1, "MockAP") + Iap2Csm.u32(2, 49_152L)
        val parsed = Iap2Csm.parseParamsStrict(body)
        assertTrue(parsed.isValid)
        assertEquals(listOf(1, 2), parsed.params!!.map { it.id })
    }

    @Test
    fun strictTlvParserRejectsEveryIncompleteHeaderTailLength() {
        val valid = Iap2Csm.string(1, "MockAP")
        for (tailSize in 1..3) {
            val result = Iap2Csm.parseParamsStrict(valid + ByteArray(tailSize))
            assertEquals("truncated_parameter_header", result.error)
            assertFalse(result.isValid)
        }
    }

    @Test
    fun strictTlvParserRejectsInvalidLengthsAndTruncatedValues() {
        assertEquals("invalid_parameter_length", Iap2Csm.parseParamsStrict(byteArrayOf(0, 3, 0, 1)).error)
        assertEquals("truncated_parameter_value", Iap2Csm.parseParamsStrict(byteArrayOf(0, 8, 0, 1, 7)).error)
    }

    @Test
    fun strictTlvParserDoesNotSilentlyDropValidPrefixBeforeMalformedTail() {
        val body = Iap2Csm.string(1, "MockAP") + byteArrayOf(0, 4, 0)
        val compatibility = Iap2Csm.parseParams(body)
        assertEquals(1, compatibility.size)
        val strict = Iap2Csm.parseParamsStrict(body)
        assertFalse(strict.isValid)
        assertEquals("truncated_parameter_header", strict.error)
        assertNull(strict.params)
    }

    @Test
    fun strictTlvParserRejectsDuplicateCriticalFieldsButAllowsRepeatedAddressFields() {
        val duplicatePort = Iap2Csm.u32(2, 49_152L) + Iap2Csm.u32(2, 49_153L)
        val rejected = Iap2Csm.parseParamsStrict(duplicatePort, uniqueParameterIds = setOf(1, 2, 3, 4, 5))
        assertFalse(rejected.isValid)
        assertEquals("duplicate_parameter_id", rejected.error)
        assertEquals(2, rejected.duplicateParameterId ?: -1)

        val addresses = Iap2Csm.string(3, "192.168.49.1") + Iap2Csm.string(3, "fd00::1")
        val accepted = Iap2Csm.parseParamsStrict(addresses, uniqueParameterIds = setOf(0, 1, 2, 4))
        assertTrue(accepted.isValid)
        assertEquals(2, accepted.params!!.size)
    }

    @Test
    fun redactedParameterSummaryNeverIncludesValues() {
        val nested =
            Iap2Csm.group(
                1,
                Iap2Csm.string(0, "MockAP"),
                Iap2Csm.string(1, "secret-passphrase"),
                Iap2Csm.string(3, "192.168.49.1"),
            )
        val body = nested + Iap2Csm.string(3, "mock-device-id") + Iap2Csm.string(4, "publickeyhex")
        val summary = Iap2Csm.redactedParamsSummary(body)
        val wireless =
            Iap2Csm
                .parseParamsStrict(body)
                .params!!
                .single { it.id == 1 }
                .value
        val wirelessSummary = Iap2Csm.redactedParamsSummary(wireless)
        for (secret in listOf("MockAP", "secret-passphrase", "192.168.49.1", "mock-device-id", "publickeyhex")) {
            assertFalse("redacted summary leaked $secret", summary.contains(secret) || wirelessSummary.contains(secret))
        }
        assertTrue(summary.contains("#1("))
        assertTrue(wirelessSummary.contains("#0("))
    }

    @Test
    fun stringParamRejectsEmbeddedNul() {
        try {
            Iap2Csm.string(1, "bad" + 0.toChar())
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}

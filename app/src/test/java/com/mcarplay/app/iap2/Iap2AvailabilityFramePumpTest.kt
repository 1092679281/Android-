package com.mcarplay.app.iap2

import org.junit.Assert.assertEquals
import org.junit.Test

class Iap2AvailabilityFramePumpTest {
    @Test
    fun captures4301AfterAckAndDefersOtherFrames() {
        val deferred = ArrayList<Iap2Csm.Frame>()
        val logs = ArrayList<String>()
        val pump = Iap2AvailabilityFramePump(null, { deferred += it }, { logs += it })
        val unrelated = Iap2Csm.Frame(0x5000, byteArrayOf(1))
        val startSession = Iap2Csm.Frame(Iap2MessageIds.CARPLAY_START_SESSION, byteArrayOf(2))

        pump.accept(unrelated)
        pump.accept(startSession)
        pump.accept(Iap2Csm.Frame(Iap2MessageIds.CARPLAY_START_SESSION, byteArrayOf(3)))

        assertEquals(startSession, pump.startSession)
        assertEquals(listOf(unrelated), deferred)
        assertEquals(2, logs.size)
    }
}

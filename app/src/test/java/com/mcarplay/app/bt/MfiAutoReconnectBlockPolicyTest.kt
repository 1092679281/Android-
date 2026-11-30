package com.mcarplay.app.bt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MfiAutoReconnectBlockPolicyTest {
    @Test
    fun blockIsPeerScopedAndCaseInsensitive() {
        val blocked = MfiAutoReconnectBlockPolicy.block(emptySet(), "aa:bb:cc:dd:ee:01")

        assertEquals(setOf("AA:BB:CC:DD:EE:01"), blocked)
        assertTrue(MfiAutoReconnectBlockPolicy.isBlocked(blocked, "AA:BB:CC:DD:EE:01"))
        assertFalse(MfiAutoReconnectBlockPolicy.isBlocked(blocked, "AA:BB:CC:DD:EE:02"))
    }

    @Test
    fun unknownAddressNeverBlocksEveryReceiver() {
        val blocked = MfiAutoReconnectBlockPolicy.block(emptySet(), null)

        assertTrue(blocked.isEmpty())
        assertFalse(MfiAutoReconnectBlockPolicy.isBlocked(blocked, null))
        assertFalse(MfiAutoReconnectBlockPolicy.isBlocked(setOf("AA:BB:CC:DD:EE:01"), null))
    }

    @Test
    fun authenticatedEndpointClearsOnlyItsOwnBlock() {
        val blocked =
            MfiAutoReconnectBlockPolicy
                .block(emptySet(), "AA:BB:CC:DD:EE:01")
                .let { MfiAutoReconnectBlockPolicy.block(it, "AA:BB:CC:DD:EE:02") }

        val afterAuthentication = MfiAutoReconnectBlockPolicy.clear(blocked, "aa:bb:cc:dd:ee:01")

        assertEquals(setOf("AA:BB:CC:DD:EE:02"), afterAuthentication)
        assertFalse(MfiAutoReconnectBlockPolicy.isBlocked(afterAuthentication, "AA:BB:CC:DD:EE:01"))
        assertTrue(MfiAutoReconnectBlockPolicy.isBlocked(afterAuthentication, "AA:BB:CC:DD:EE:02"))
    }
}

package com.mcarplay.app.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec

class ControllerIdentityStoreTest {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val seed = ByteArray(32) { (it + 32).toByte() }

    @Test
    fun encryptsWithFreshIvAndPreservesPairingSeed() {
        val encrypted = ControllerIdentityStore.encrypt(key, "pairing", seed)
        assertNotEquals(encrypted, ControllerIdentityStore.encrypt(key, "pairing", seed))
        assertArrayEquals(seed, ControllerIdentityStore.decrypt(key, "pairing", encrypted))
    }

    @Test
    fun rejectsEnvelopeForAnotherPairingId() {
        val encrypted = ControllerIdentityStore.encrypt(key, "pairing", seed)
        assertThrows(AEADBadTagException::class.java) { ControllerIdentityStore.decrypt(key, "different", encrypted) }
    }
}

package com.mcarplay.app.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class CarWifiStateTest {
    @Test
    fun credentialSnapshotReplacesSsidAndPassphraseTogether() {
        val state = CarWifiState()
        state.remember("Car-A", "secret-A")
        assertEquals(CarWifiState.Credential("Car-A", "secret-A"), state.currentCredential())

        // An SSID-only 0x4301 update must clear the previous car's password.
        state.remember("Car-B", null)
        assertEquals(CarWifiState.Credential("Car-B", null), state.currentCredential())
        assertEquals("Car-B", state.lastSsid)
        assertNull(state.lastPassphrase)
    }

    @Test
    fun credentialSnapshotNeverPairsNewSsidWithPreviousPassphrase() {
        val state = CarWifiState()
        val stop = AtomicBoolean(false)
        val mismatch = AtomicReference<CarWifiState.Credential?>(null)
        val writerDone = CountDownLatch(1)
        val writer =
            Thread {
                repeat(50_000) { index ->
                    if (index % 2 == 0) state.remember("Car-A", "psk-A") else state.remember("Car-B", null)
                }
                stop.set(true)
                writerDone.countDown()
            }
        writer.start()
        while (!stop.get()) {
            val snapshot = state.currentCredential() ?: continue
            val expectedPassphrase = if (snapshot.ssid == "Car-A") "psk-A" else null
            if (snapshot.ssid !in setOf("Car-A", "Car-B") || snapshot.passphrase != expectedPassphrase) {
                mismatch.set(snapshot)
                break
            }
        }
        writerDone.await()
        writer.join()
        assertNull(mismatch.get())
    }

    @Test
    fun forgetPromptIsClaimedOnlyOncePerExactSsid() {
        val state = CarWifiState()
        assertTrue(state.claimForgetPrompt("Car-A"))
        assertFalse(state.claimForgetPrompt("Car-A"))
        assertTrue(state.claimForgetPrompt("Car-B"))
    }

    @Test
    fun shellFallbackCleanupMarkerIsConsumedExactlyOnce() {
        val state = CarWifiState()
        state.rememberShellFallbackForCleanup("Car-A", 42)
        assertEquals(CarWifiState.FallbackNetwork("Car-A", 42), state.takeShellFallbackForCleanup())
        assertNull(state.takeShellFallbackForCleanup())
    }

    @Test
    fun boundSsidCanBeInvalidatedWithoutErasingCredentialHint() {
        val state = CarWifiState()
        state.remember("Car-A", "secret-A")
        state.boundSsid = "Car-A"

        state.boundSsid = null

        assertNull(state.boundSsid)
        assertEquals(CarWifiState.Credential("Car-A", "secret-A"), state.currentCredential())
    }
}

package com.mcarplay.app.net

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-owned Wi-Fi facts shared by the credential, join and cleanup paths.
 *
 * SSID and passphrase are published as one immutable snapshot so a credential refresh cannot pair
 * the new SSID with the previous receiver's password. The cleanup marker is consumed exactly once
 * by terminal teardown; it is only recorded for networks created by this session.
 */
internal class CarWifiState {
    data class Credential(
        val ssid: String,
        val passphrase: String?,
    )

    data class FallbackNetwork(
        val ssid: String,
        val networkId: Int,
    )

    @Volatile
    private var credential: Credential? = null

    @Volatile
    var boundSsid: String? = null

    private val shellFallbackNetwork = AtomicReference<FallbackNetwork?>(null)
    private val forgetPromptHandled = ConcurrentHashMap.newKeySet<String>()

    val lastSsid: String? get() = credential?.ssid
    val lastPassphrase: String? get() = credential?.passphrase

    fun currentCredential(): Credential? = credential

    fun remember(
        ssid: String,
        passphrase: String?,
    ) {
        credential = Credential(ssid, passphrase)
    }

    /** Returns true only for the first prompt for this exact SSID in this process. */
    fun claimForgetPrompt(ssid: String): Boolean = forgetPromptHandled.add(ssid)

    /** Register only a network created by this session, never one the user had already saved. */
    fun rememberShellFallbackForCleanup(
        ssid: String,
        networkId: Int,
    ) {
        shellFallbackNetwork.set(FallbackNetwork(ssid, networkId))
    }

    /** Atomically consume the cleanup marker so concurrent terminal paths cannot forget twice. */
    fun takeShellFallbackForCleanup(): FallbackNetwork? = shellFallbackNetwork.getAndSet(null)
}

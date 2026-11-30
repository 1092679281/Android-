package com.mcarplay.app.bt

import java.util.Locale

/**
 * Persistent automatic-connect suppression for a receiver whose MFi response could not be
 * cryptographically verified. The block is peer-scoped, does not affect manual attempts, and is
 * cleared only after a later authenticated endpoint is delivered.
 */
internal object MfiAutoReconnectBlockPolicy {
    fun normalize(address: String?): String? = address?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)

    fun block(
        blockedAddresses: Set<String>,
        address: String?,
    ): Set<String> {
        val peer = normalize(address) ?: return blockedAddresses.mapNotNull(::normalize).toSet()
        return blockedAddresses.mapNotNull(::normalize).toSet() + peer
    }

    fun isBlocked(
        blockedAddresses: Set<String>,
        address: String?,
    ): Boolean {
        val peer = normalize(address) ?: return false
        return blockedAddresses.any { normalize(it) == peer }
    }

    fun clear(
        blockedAddresses: Set<String>,
        address: String?,
    ): Set<String> {
        val peer = normalize(address) ?: return blockedAddresses.mapNotNull(::normalize).toSet()
        return blockedAddresses.mapNotNull(::normalize).toSet() - peer
    }
}

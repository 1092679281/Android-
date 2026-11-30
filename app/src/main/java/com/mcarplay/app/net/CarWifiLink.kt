package com.mcarplay.app.net

import android.net.Network

/** Narrow network-binding boundary used by the session's car-Wi-Fi join coordinator. */
interface CarWifiLink {
    val currentNetwork: Network?

    fun currentWifiNetwork(): Network?

    fun verifiedWifiNetwork(ssid: String): Network?

    fun singleWifiNetwork(): Network?

    fun bindVerifiedNetwork(
        network: Network,
        ssidHint: String? = null,
    ): Boolean

    fun release()
}

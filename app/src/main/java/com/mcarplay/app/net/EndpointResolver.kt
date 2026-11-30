package com.mcarplay.app.net

import com.mcarplay.app.compat.ReceiverObservation
import com.mcarplay.app.iap2.Iap2SenderSession
import com.mcarplay.app.iap2.ReceiverProfile
import com.mcarplay.app.iap2.WifiCredentialSource

/** Platform-neutral snapshot of the fields used from Android NSD service discovery. */
internal data class EndpointBrowserInfo(
    val hostAddress: String?,
    val port: Int,
    val attributes: Map<String, ByteArray>,
)

/**
 * Resolves receiver endpoints and waits for ctrl invitations without owning session state.
 * Network binding, observation ownership, advertiser lifecycle, UI hints and logging are injected.
 */
internal class EndpointResolver(
    private val awaitEndpoint: (Long) -> EndpointBrowserInfo?,
    private val gatewayCandidates: () -> List<String>,
    private val onResolve: () -> Unit,
    private val log: (String) -> Unit,
    private val nowMillis: () -> Long,
    private val sleep: (Long) -> Unit,
) {
    fun awaitCtrlInvite(
        ssid: String,
        timeoutMillis: Long,
        observation: ReceiverObservation?,
        cancelled: () -> Boolean,
        inviteCount: () -> Int,
        lastInviteAtMillis: (ReceiverObservation?) -> Long,
        mdnsEndpointFound: () -> Boolean,
        advertisedAtMillis: () -> Long,
        reannounce: (String) -> Unit,
    ): Boolean {
        val deadline = nowMillis() + timeoutMillis
        val startedAt = nowMillis()
        var lastLogAt = startedAt
        var reannouncedAt = 0L
        while (nowMillis() < deadline) {
            if (cancelled()) return false
            val invites = inviteCount()
            val now = nowMillis()
            when (
                CtrlInviteGate.decide(
                    nowMillis = now,
                    waitStartedAtMillis = startedAt,
                    lastInviteAtMillis = lastInviteAtMillis(observation),
                    mdnsEndpointFound = mdnsEndpointFound(),
                    advertisedAtMillis = advertisedAtMillis(),
                    reannouncedAtMillis = reannouncedAt,
                )
            ) {
                CtrlInviteGate.Decision.INVITED -> {
                    log("CTRL: ✓ 收到车机邀请（" + (now - startedAt) + "ms，第 " + invites + " 次）——立即连接 AirPlay")
                    return true
                }

                CtrlInviteGate.Decision.MDNS_FALLBACK -> {
                    log(
                        "CTRL: 已发现 _airplay._tcp，本地注册/重公告后 " + CtrlInviteGate.MDNS_GRACE_MS +
                            "ms 内无新鲜邀请（旧邀请 " + invites + " 次不算，共等 " + (now - startedAt) +
                            "ms）——按旧机型直接连接 AirPlay",
                    )
                    return true
                }

                CtrlInviteGate.Decision.REANNOUNCE -> {
                    reannouncedAt = now
                    val advertisedAt = advertisedAtMillis()
                    log(
                        "CTRL: " +
                            (
                                if (advertisedAt > 0L) {
                                    "本地注册 " + (now - advertisedAt) + "ms 仍无邀请"
                                } else {
                                    (now - startedAt).toString() + "ms 未确认本地注册"
                                }
                            ) +
                            "——强制重新公告一次（catplay 同款 force_announce）",
                    )
                    reannounce(ssid)
                }

                CtrlInviteGate.Decision.WAIT -> Unit
            }
            if (now - lastLogAt > 1_200) {
                val advertisedAt = advertisedAtMillis()
                log(
                    "CTRL: 等待车机 ctrl 邀请…（已等 " + (now - startedAt) + "ms，" +
                        (
                            if (advertisedAt > 0L) {
                                "本地注册已确认 " + (now - advertisedAt) + "ms"
                            } else {
                                "本地注册尚未确认"
                            }
                        ) + "）",
                )
                lastLogAt = now
            }
            try {
                sleep(50)
            } catch (_: InterruptedException) {
                return false
            }
        }
        log("CTRL: " + timeoutMillis + "ms 未收到有效邀请或发现端点——由接收端策略决定后续")
        return false
    }

    fun resolveEndpointHost(
        endpoint: Iap2SenderSession.CarPlayEndpoint,
        source: String,
        allowGatewayFallback: Boolean = true,
        waitMillis: Long,
    ): Iap2SenderSession.CarPlayEndpoint {
        var effective = endpoint
        val cached = awaitEndpoint(0)
        if (cached != null) {
            effective = mergeBrowserEndpoint(effective, cached, source, needPort = effective.airPlayPort <= 0)
        }
        val needHost = !EndpointHosts.hasUsable(effective.ipAddresses)
        val needPort = effective.airPlayPort <= 0
        if (!needHost && !needPort) return effective

        onResolve()
        log(
            ">>> [" + source + "] 0x4301 端点不完整（port=" + effective.airPlayPort +
                " ips=" + effective.ipAddresses + "），取 mDNS 车机 _airplay._tcp…",
        )
        val info =
            awaitEndpoint(waitMillis) ?: run {
                if (!allowGatewayFallback) return effective
                val gateways = gatewayCandidates()
                val gateway = gateways.firstOrNull()
                if (gateway != null) {
                    val others =
                        if (gateways.size > 1) {
                            "；其余默认路由网关 " + gateways.drop(1).joinToString("、")
                        } else {
                            ""
                        }
                    log(
                        ">>> [" + source + "] mDNS 未发现，兜底使用网关地址 " + gateway +
                            ":7000（车机热点网关=车机" + others + "）",
                    )
                    return effective.copy(
                        ipAddresses = listOf(gateway) + effective.ipAddresses,
                        airPlayPort = if (needPort) 7000 else effective.airPlayPort,
                        portIsFallback = needPort,
                    )
                }
                log(">>> [" + source + "] mDNS 未发现车机 AirPlay 服务（车机可能尚未启动无线会话）")
                return effective
            }
        return mergeBrowserEndpoint(effective, info, source, needPort)
    }

    fun mergeBrowserEndpoint(
        endpoint: Iap2SenderSession.CarPlayEndpoint,
        info: EndpointBrowserInfo,
        source: String,
        needPort: Boolean,
    ): Iap2SenderSession.CarPlayEndpoint {
        var result = endpoint
        val address = info.hostAddress
        if (address != null &&
            EndpointHosts.candidates(listOf(address)).isNotEmpty() &&
            result.ipAddresses.none { EndpointHosts.stripScope(it) == EndpointHosts.stripScope(address) }
        ) {
            result = result.copy(ipAddresses = listOf(address) + result.ipAddresses)
            log(">>> [" + source + "] mDNS 解析到车机地址 " + address + ":" + info.port)
        }
        if ((needPort || result.portIsFallback) && info.port > 0) {
            result = result.copy(airPlayPort = info.port, portIsFallback = false)
        }
        if (result.publicKey == null) {
            txtValue(info, "pk")?.let { result = result.copy(publicKey = it) }
        }
        if (result.deviceIdentifier == null) {
            txtValue(info, "deviceid")?.let { result = result.copy(deviceIdentifier = it) }
        }
        if (result.sourceVersion == null) {
            txtValue(info, "srcvers")?.let { result = result.copy(sourceVersion = it) }
        }
        if (result.advertisedFeatures == null) {
            AirPlayFeatures.parse(txtValue(info, "features"))?.let {
                result = result.copy(advertisedFeatures = it)
            }
        }
        return result
    }

    fun enrichEndpointFromBrowser(
        endpoint: Iap2SenderSession.CarPlayEndpoint,
        source: String,
    ): Iap2SenderSession.CarPlayEndpoint? {
        val info = awaitEndpoint(0) ?: return null
        var result = endpoint
        val address = info.hostAddress
        if (address != null &&
            EndpointHosts.candidates(listOf(address)).isNotEmpty() &&
            result.ipAddresses.none { EndpointHosts.stripScope(it) == EndpointHosts.stripScope(address) }
        ) {
            result = result.copy(ipAddresses = listOf(address) + result.ipAddresses)
        }
        if ((result.airPlayPort <= 0 || result.portIsFallback) && info.port > 0) {
            result = result.copy(airPlayPort = info.port, portIsFallback = false)
        }
        if (result.publicKey == null) {
            txtValue(info, "pk")?.let { result = result.copy(publicKey = it) }
        }
        if (result.deviceIdentifier == null) {
            txtValue(info, "deviceid")?.let { result = result.copy(deviceIdentifier = it) }
        }
        if (result.sourceVersion == null) {
            txtValue(info, "srcvers")?.let { result = result.copy(sourceVersion = it) }
        }
        if (result.advertisedFeatures == null) {
            AirPlayFeatures.parse(txtValue(info, "features"))?.let {
                result = result.copy(advertisedFeatures = it)
            }
        }
        if (result == endpoint) return null
        log(
            ">>> [" + source + "] 配对期间 mDNS 刷新端点 → " +
                result.ipAddresses.firstOrNull() + ":" + result.airPlayPort,
        )
        return result
    }

    fun preferEndpoint(
        late: Iap2SenderSession.CarPlayEndpoint,
        fallback: Iap2SenderSession.CarPlayEndpoint,
    ): Iap2SenderSession.CarPlayEndpoint {
        fun rank(source: WifiCredentialSource): Int =
            when (source) {
                WifiCredentialSource.ACCESSORY -> 3
                WifiCredentialSource.CURRENT_NETWORK -> 2
                WifiCredentialSource.KNOWN_SSID -> 1
                WifiCredentialSource.NONE -> 0
            }
        val wifiFromFallback =
            rank(fallback.wifiCredentialSource) > rank(late.wifiCredentialSource) &&
                fallback.ssid.isNotBlank()
        return late.copy(
            ssid = if (wifiFromFallback) fallback.ssid else late.ssid,
            passphrase = if (wifiFromFallback) fallback.passphrase else late.passphrase,
            channel = if (wifiFromFallback) fallback.channel else late.channel,
            securityType = if (wifiFromFallback) fallback.securityType else late.securityType,
            airPlayPort = if (late.airPlayPort > 0) late.airPlayPort else fallback.airPlayPort,
            portIsFallback = late.airPlayPort <= 0 && fallback.portIsFallback,
            ipAddresses = (late.ipAddresses + fallback.ipAddresses).distinct(),
            publicKey = late.publicKey ?: fallback.publicKey,
            deviceIdentifier = late.deviceIdentifier ?: fallback.deviceIdentifier,
            sourceVersion = late.sourceVersion ?: fallback.sourceVersion,
            advertisedFeatures = late.advertisedFeatures ?: fallback.advertisedFeatures,
            wifiCredentialSource =
                if (wifiFromFallback) fallback.wifiCredentialSource else late.wifiCredentialSource,
            receiverSignals =
                if (late.receiverSignals == ReceiverProfile.Signals()) fallback.receiverSignals else late.receiverSignals,
        )
    }

    private fun txtValue(
        info: EndpointBrowserInfo,
        key: String,
    ): String? =
        info.attributes[key]
            ?.toString(Charsets.UTF_8)
            ?.trimEnd { it.code == 0 }
            ?.takeIf { it.isNotEmpty() }
}

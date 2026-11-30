package com.mcarplay.app.net

import android.net.Network

/** Result of a shell command needed by the Wi-Fi join coordinator. */
internal data class CarWifiCommandResult(
    val exitCode: Int,
    val output: String,
) {
    val ok: Boolean get() = exitCode == 0
}

/** Platform boundary for system Wi-Fi joins and saved-network cleanup. */
internal interface CarWifiJoinRuntime {
    fun isShellReady(): Boolean

    fun isWifiDisabled(): Boolean

    /** Null means the saved-network list could not be verified. */
    fun savedNetworkIds(ssid: String): List<Int>?

    fun forgetNetwork(networkId: Int): CarWifiCommandResult

    fun enableWifi(): CarWifiCommandResult

    fun connectNetwork(
        ssid: String,
        passphrase: String,
        securityType: Int,
        timeoutMillis: Long,
    ): CarWifiCommandResult

    fun onSilentJoinStarted(ssid: String)

    fun onWaitingForCarSsid(ssid: String)

    fun formatWifiForLog(ssid: String?): String

    fun uptimeMillis(): Long

    fun sleep(millis: Long)
}

/**
 * Coordinates silent Wi-Fi joins, specifier fallback and verified-network binding for 0x5703 and
 * endpoint handoff. The session provides the platform operations and handles user interaction.
 * Only a verified Network handle may be bound, and binding/advertiser
 * registration are serialized with cancellation and teardown by the same handoff guard.
 */
internal class CarWifiJoiner(
    private val link: () -> CarWifiLink?,
    private val state: CarWifiState,
    private val guard: HandoffWifiGuard,
    private val runtime: CarWifiJoinRuntime,
    private val currentWifiSsid: () -> String?,
    private val log: (String) -> Unit,
    private val onBound: (ssid: String, network: Network?) -> Unit,
    private val onBindFailed: (ssid: String) -> Unit,
) {
    /**
     * Join the car hotspot through the Shizuku system path, then bind only a verified handle.
     * The caller decides whether Shizuku is available and owns fallback to the specifier path.
     */
    fun joinSilently(
        ssid: String,
        passphrase: String,
        securityType: Int,
        isCancelled: () -> Boolean = { false },
    ): WifiCarPlayConnector.JoinResult =
        synchronized(guard.lock) {
            joinSilentlyLocked(ssid, passphrase, securityType, isCancelled)
        }

    private fun joinSilentlyLocked(
        ssid: String,
        passphrase: String,
        securityType: Int,
        isCancelled: () -> Boolean,
    ): WifiCarPlayConnector.JoinResult {
        val connector = link() ?: return WifiCarPlayConnector.JoinResult.Unavailable
        if (isCancelled()) return WifiCarPlayConnector.JoinResult.Unavailable
        val existing = connector.currentNetwork
        if (state.boundSsid == ssid && existing != null) {
            log("WIFI: 车机热点已就绪且网络通道已绑定——跳过重复加入")
            return WifiCarPlayConnector.JoinResult.Joined(existing)
        }
        if (!ensureWifiEnabledSilently(isCancelled)) return WifiCarPlayConnector.JoinResult.Unavailable
        if (isCancelled()) return WifiCarPlayConnector.JoinResult.Unavailable
        val current = currentWifiSsid()
        if (current == ssid) {
            log("WIFI: 手机已连在车机热点 \"$ssid\"——直接建立网络通道并绑定")
        } else {
            runtime.onSilentJoinStarted(ssid)
            log(
                ">>> 静默加入车机热点 \"$ssid\"（cmd wifi connect-network，0 弹窗；" +
                    "当前 ${runtime.formatWifiForLog(current)}）",
            )
            val result = runtime.connectNetwork(ssid, passphrase, securityType, 20_000L)
            if (!result.ok) {
                log(
                    "WIFI: connect-network 失败（exit=${result.exitCode} " +
                        "${result.output.take(80)}）",
                )
                return WifiCarPlayConnector.JoinResult.Unavailable
            }
            if (!waitForCarSsid(ssid, isCancelled)) return WifiCarPlayConnector.JoinResult.Unavailable
        }
        if (isCancelled()) return WifiCarPlayConnector.JoinResult.Unavailable
        val verified = verifiedWifiNetworkFor(ssid)
        if (verified == null) {
            log("WIFI: 已连在车机热点但拿不到核验过的 Network 句柄——转用户确认，不发起通配绑定")
            return WifiCarPlayConnector.JoinResult.Unavailable
        }
        val bound = bindCarWifiAndRegister(ssid, verified, isCancelled)
        val network = connector.currentNetwork
        return if (bound && network != null) {
            WifiCarPlayConnector.JoinResult.Joined(network)
        } else {
            WifiCarPlayConnector.JoinResult.Unavailable
        }
    }

    enum class ManualWifiWait(
        val timeoutMillis: Long,
        val pollMillis: Long,
        val delayBeforeReading: Boolean,
    ) {
        USER_SETTINGS(120_000L, 5_000L, true),
        ENDPOINT(45_000L, 1_000L, false),
    }

    enum class ManualWifiResult { MATCHED, CANCELLED, TIMED_OUT }

    /** A manual known-SSID wait may bind, keep waiting, or stop without guessing a network. */
    sealed class KnownWifiWaitDecision {
        data class Bind(
            val ssid: String,
            val network: Network,
        ) : KnownWifiWaitDecision()

        data object Continue : KnownWifiWaitDecision()

        data object Stop : KnownWifiWaitDecision()
    }

    enum class KnownWifiWaitResult { BOUND, CANCELLED, TIMED_OUT, HANDOFF_TAKEN, STOPPED }

    /** Wait only for the exact target SSID. Binding still requires a separately verified handle. */
    fun waitForManualWifi(
        ssid: String,
        mode: ManualWifiWait,
        isCancelled: () -> Boolean,
        onWaiting: ((String?) -> Unit)? = null,
    ): ManualWifiResult {
        val deadline = runtime.uptimeMillis() + mode.timeoutMillis
        var lastHintAt = runtime.uptimeMillis()
        while (runtime.uptimeMillis() < deadline) {
            if (isCancelled()) return ManualWifiResult.CANCELLED
            if (mode.delayBeforeReading) {
                runtime.sleep(mode.pollMillis)
                if (isCancelled()) return ManualWifiResult.CANCELLED
            }

            val current = currentWifiSsid()
            if (isCancelled()) return ManualWifiResult.CANCELLED
            if (WifiIdentity.matches(ssid, current)) return ManualWifiResult.MATCHED

            if (onWaiting != null && runtime.uptimeMillis() - lastHintAt > 5_000L) {
                lastHintAt = runtime.uptimeMillis()
                onWaiting(current)
                if (isCancelled()) return ManualWifiResult.CANCELLED
            }
            if (!mode.delayBeforeReading) runtime.sleep(mode.pollMillis)
        }
        return if (isCancelled()) ManualWifiResult.CANCELLED else ManualWifiResult.TIMED_OUT
    }

    /**
     * Wait for a known target SSID or an explicitly confirmed current network.
     *
     * The session owns prompts and pending 0x4301 delivery; this coordinator owns polling,
     * cancellation checkpoints, timeout/hint cadence and the final verified-handle bind. A
     * late endpoint is checked before and after SSID reads and again after a user prompt, so
     * a car-head-unit handoff wins over a stale manual-WLAN continuation.
     */
    fun waitForKnownWifi(
        ssid: String?,
        isCancelled: () -> Boolean,
        onPendingEndpoint: () -> Boolean = { false },
        onTargetMatched: (String) -> KnownWifiWaitDecision,
        onUnknownCurrent: (String?, String?) -> KnownWifiWaitDecision,
        onWaiting: ((String?, Long) -> Unit)? = null,
        timeoutMillis: Long = KNOWN_WIFI_WAIT_MS,
        pollMillis: Long = KNOWN_WIFI_POLL_MS,
        confirmationDelayMillis: Long = KNOWN_WIFI_CONFIRMATION_DELAY_MS,
        hintIntervalMillis: Long = KNOWN_WIFI_HINT_INTERVAL_MS,
    ): KnownWifiWaitResult {
        require(timeoutMillis >= 0)
        require(pollMillis > 0)
        require(confirmationDelayMillis >= 0)
        require(hintIntervalMillis > 0)

        val targetSsid = WifiIdentity.normalizeSsid(ssid)
        val startedAt = runtime.uptimeMillis()
        val deadline = startedAt + timeoutMillis
        var lastHintAt = startedAt
        var lastConfirmationAt: Long? = null

        fun resolve(decision: KnownWifiWaitDecision): KnownWifiWaitResult? =
            when (decision) {
                is KnownWifiWaitDecision.Bind -> {
                    if (isCancelled()) {
                        KnownWifiWaitResult.CANCELLED
                    } else if (onPendingEndpoint()) {
                        KnownWifiWaitResult.HANDOFF_TAKEN
                    } else {
                        val bound = bindCarWifiAndRegister(decision.ssid, decision.network, isCancelled)
                        when {
                            isCancelled() -> KnownWifiWaitResult.CANCELLED
                            bound -> KnownWifiWaitResult.BOUND
                            else -> KnownWifiWaitResult.STOPPED
                        }
                    }
                }
                KnownWifiWaitDecision.Continue -> null
                KnownWifiWaitDecision.Stop -> KnownWifiWaitResult.STOPPED
            }

        while (runtime.uptimeMillis() < deadline) {
            if (isCancelled()) return KnownWifiWaitResult.CANCELLED
            if (onPendingEndpoint()) return KnownWifiWaitResult.HANDOFF_TAKEN

            val current = WifiIdentity.normalizeSsid(currentWifiSsid())
            if (isCancelled()) return KnownWifiWaitResult.CANCELLED
            if (onPendingEndpoint()) return KnownWifiWaitResult.HANDOFF_TAKEN

            val sampleNow = runtime.uptimeMillis()
            val canAskConfirmation =
                if (lastConfirmationAt == null) {
                    sampleNow - startedAt >= confirmationDelayMillis
                } else {
                    sampleNow - lastConfirmationAt >= KNOWN_WIFI_CONFIRMATION_RETRY_MS
                }
            if (targetSsid != null && WifiIdentity.matches(targetSsid, current)) {
                resolve(onTargetMatched(targetSsid))?.let { return it }
            } else if ((current == null || targetSsid == null) && canAskConfirmation) {
                lastConfirmationAt = sampleNow
                resolve(onUnknownCurrent(current, targetSsid))?.let { return it }
            }

            if (isCancelled()) return KnownWifiWaitResult.CANCELLED
            val now = runtime.uptimeMillis()
            if (onWaiting != null && now - lastHintAt >= hintIntervalMillis) {
                lastHintAt = now
                onWaiting(current, now - startedAt)
                if (isCancelled()) return KnownWifiWaitResult.CANCELLED
            }
            runtime.sleep(pollMillis)
        }

        if (isCancelled()) return KnownWifiWaitResult.CANCELLED
        return if (onPendingEndpoint()) {
            KnownWifiWaitResult.HANDOFF_TAKEN
        } else {
            KnownWifiWaitResult.TIMED_OUT
        }
    }

    /** Reuse the verified system Wi-Fi after a specifier request's first callback window. */
    fun quickSpecifierFallback(
        ssid: String,
        isCancelled: () -> Boolean,
    ): Network? {
        if (isCancelled() || !runtime.isShellReady()) return null
        val connector = link() ?: return null
        val current = currentWifiSsid()
        if (current != ssid) return null
        log("WIFI: 系统已连着 \"$current\"——直接绑定（快速兜底）")
        val network = bindExistingCarWifi(connector, ssid, isCancelled)
        if (network != null) state.boundSsid = ssid
        return network
    }

    /** Try the system join only after both specifier callback windows have expired. */
    fun deepSpecifierFallback(
        ssid: String,
        passphrase: String,
        isCancelled: () -> Boolean,
    ): Network? {
        if (isCancelled() || !runtime.isShellReady()) return null
        val connector = link() ?: return null
        log(
            "WIFI: specifier 两窗均无回调——深度兜底 connect-network 直连 \"$ssid\"" +
                "（本轮窗口大概率已过，为下一轮占位）",
        )
        val savedIds = runtime.savedNetworkIds(ssid)
        if (savedIds == null) {
            log("WIFI: 无法核验系统已保存网络——跳过系统直连兜底，保留原有配置")
            return null
        }
        if (isCancelled()) return null
        // The legacy deep fallback uses open for an empty passphrase and WPA2 otherwise.
        val result = runtime.connectNetwork(ssid, passphrase, securityType = 2, timeoutMillis = 10_000L)
        if (!result.ok || result.output.lineSequence().any { it.trim() == "Connection failed" }) {
            log("WIFI: connect-network 失败（${result.output.take(80)}）")
            return null
        }

        if (savedIds.isNotEmpty()) {
            log("WIFI: \"$ssid\" 此前已保存在系统（用户选过保留）——不作会话末清除")
        } else if (result.output.lineSequence().any { it.trim() == "Connection initiated" }) {
            // Register before checking cancellation or binding; the OS may already have saved it.
            val addedId = runtime.savedNetworkIds(ssid)?.singleOrNull()
            if (addedId != null) {
                state.rememberShellFallbackForCleanup(ssid, addedId)
                log("WIFI: connect-network 已执行（新存系统网络，已登记会话末自动清除）")
            } else {
                log("WIFI: 无法核验本轮新增网络的 ID——不登记自动清除")
            }
        }

        repeat(30) {
            if (isCancelled()) return null
            runtime.sleep(300)
            if (currentWifiSsid() == ssid) {
                val network = bindExistingCarWifi(connector, ssid, isCancelled)
                if (network != null) {
                    state.boundSsid = ssid
                    log("WIFI: connect-network 已连上 \"$ssid\"")
                }
                return network
            }
        }
        log("WIFI: connect-network 后 9s 未切到车机热点——按失败返回")
        return null
    }

    /** Forget the captured network only when the saved list still maps its SSID to that ID. */
    fun cleanupSpecifierFallback(fallback: CarWifiState.FallbackNetwork) {
        guard.cleanup {
            if (runtime.savedNetworkIds(fallback.ssid) != listOf(fallback.networkId)) {
                log("WIFI: 会话末无法复核 shell 兜底网络 \"${fallback.ssid}\"——跳过自动清除")
                return@cleanup
            }
            val result = runtime.forgetNetwork(fallback.networkId)
            val forgotten = result.ok && result.output.lineSequence().any { it.trim() == "Forget successful" }
            log(
                "WIFI: 会话末清除 shell 兜底保存的 \"${fallback.ssid}\" ok=" + forgotten +
                    (if (!forgotten) "（请到 系统设置>WLAN 手动删除）" else ""),
            )
        }
    }

    private fun ensureWifiEnabledSilently(isCancelled: () -> Boolean): Boolean {
        if (isCancelled()) return false
        if (!runtime.isWifiDisabled()) return true
        log("WIFI: WLAN 未开启——经 Shizuku 打开（cmd wifi set-wifi-enabled enabled，免手动）")
        val result = runtime.enableWifi()
        if (!result.ok) {
            log("WIFI: 打开 WLAN 失败（exit=${result.exitCode} ${result.output.take(60)}）")
            return false
        }
        val deadline = runtime.uptimeMillis() + WIFI_ENABLE_WAIT_MS
        while (runtime.uptimeMillis() < deadline && !isCancelled()) {
            if (!runtime.isWifiDisabled()) return true
            runtime.sleep(500)
        }
        if (runtime.isWifiDisabled()) {
            log("WIFI: 等待 WLAN 开启超时（${WIFI_ENABLE_WAIT_MS / 1000}s）")
            return false
        }
        return !isCancelled()
    }

    private fun waitForCarSsid(
        ssid: String,
        isCancelled: () -> Boolean,
    ): Boolean {
        val deadline = runtime.uptimeMillis() + CAR_WIFI_JOIN_WAIT_MS
        var lastLogAt = 0L
        var current: String? = null
        while (runtime.uptimeMillis() < deadline) {
            if (isCancelled()) return false
            current = currentWifiSsid()
            if (current == ssid) {
                log("WIFI: 已切到车机热点 \"$ssid\"")
                return true
            }
            val now = runtime.uptimeMillis()
            if (now - lastLogAt >= 3_000L) {
                lastLogAt = now
                runtime.onWaitingForCarSsid(ssid)
                log("WIFI: 等待切换到车机热点（当前 ${runtime.formatWifiForLog(current)}）…")
            }
            runtime.sleep(500)
        }
        log("WIFI: 等待切换到车机热点超时（当前 ${runtime.formatWifiForLog(current)}）")
        return false
    }

    /**
     * Return a Network only when the SSID and handle are proven to describe the same Wi-Fi.
     * Without location access, two consecutive single-Wi-Fi samples must agree on the handle.
     */
    fun verifiedWifiNetworkFor(ssid: String): Network? {
        val connector = link() ?: return null
        connector.verifiedWifiNetwork(ssid)?.let { return it }

        fun sample() =
            VerifiedWifiSelection.Sample(
                network = connector.singleWifiNetwork(),
                ssid = currentWifiSsid(),
            )

        return VerifiedWifiSelection.confirmed(ssid, sample(), sample())
    }

    /** Bind only the supplied verified handle; never fall back to a wildcard Wi-Fi request. */
    fun bindCarWifiAndRegister(
        ssid: String,
        verifiedNetwork: Network? = null,
        isCancelled: () -> Boolean = { false },
        requiredCurrent: Network? = null,
    ): Boolean {
        // Capture one connector for the entire critical section. A session reset must not make
        // the plan inspect Network A and then bind/release Network B through a fresh lookup.
        val connector = link()
        val bound =
            guard.bind(
                isCancelled = isCancelled,
                connect = {
                    when (
                        val plan =
                            WifiBindPlan.decide(
                                ssid = ssid,
                                boundSsid = state.boundSsid,
                                verifiedNetwork = verifiedNetwork,
                                currentNetwork = connector?.currentNetwork,
                                requiredCurrent = requiredCurrent,
                            )
                    ) {
                        WifiBindPlan.Decision.AlreadyBound -> true
                        is WifiBindPlan.Decision.BindVerified -> {
                            val ok = connector?.bindVerifiedNetwork(plan.network, ssid) == true
                            if (ok) state.boundSsid = ssid
                            ok
                        }
                        WifiBindPlan.Decision.NeedsConfirmation -> {
                            // Never use requestNetwork(WIFI) without a specifier: another Wi-Fi
                            // could win the callback and be mislabeled as the car hotspot.
                            log("WIFI: 没有核验过的 \"$ssid\" Network 句柄——不发起通配绑定请求")
                            false
                        }
                        WifiBindPlan.Decision.Rejected -> false
                    }
                },
                release = { connector?.release() },
                onBound = {
                    state.boundSsid = ssid
                    onBound(ssid, connector?.currentNetwork)
                },
            )
        if (!bound && !isCancelled()) onBindFailed(ssid)
        return bound
    }

    /** Bind an already-verified current Wi-Fi without registering a second advertiser callback. */
    fun bindExistingCarWifi(
        connector: CarWifiLink,
        ssid: String,
        isCancelled: () -> Boolean,
    ): Network? {
        if (isCancelled()) return null
        val verifiedNetwork =
            connector.verifiedWifiNetwork(ssid)
                ?: run {
                    fun sample() =
                        VerifiedWifiSelection.Sample(
                            network = connector.singleWifiNetwork(),
                            ssid = currentWifiSsid(),
                        )
                    VerifiedWifiSelection.confirmed(ssid, sample(), sample())
                }
        if (verifiedNetwork == null) return null
        return if (
            guard.bind(
                isCancelled = isCancelled,
                connect = { connector.bindVerifiedNetwork(verifiedNetwork, ssid) },
                release = { connector.release() },
                onBound = {},
            )
        ) {
            verifiedNetwork
        } else {
            null
        }
    }

    private companion object {
        const val CAR_WIFI_JOIN_WAIT_MS = 25_000L
        const val WIFI_ENABLE_WAIT_MS = 10_000L
        const val KNOWN_WIFI_WAIT_MS = 120_000L
        const val KNOWN_WIFI_POLL_MS = 1_000L
        const val KNOWN_WIFI_CONFIRMATION_DELAY_MS = 8_000L
        const val KNOWN_WIFI_CONFIRMATION_RETRY_MS = 20_000L
        const val KNOWN_WIFI_HINT_INTERVAL_MS = 5_000L
    }
}

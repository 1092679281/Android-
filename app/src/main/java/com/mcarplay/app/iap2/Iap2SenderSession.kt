package com.mcarplay.app.iap2

import com.mcarplay.app.compat.CompatibilityPrefs
import com.mcarplay.app.compat.ReceiverCompatibility
import com.mcarplay.app.compat.ReceiverFingerprint
import com.mcarplay.app.compat.ReceiverObservation
import com.mcarplay.app.diagnostics.ConnectionMilestone
import com.mcarplay.app.net.EndpointHosts
import com.mcarplay.app.transport.Iap2LinkChannel
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 端点携带的 Wi-Fi 信息来源。
 *
 * 不能再用「空密码 + securityType=0」同时表示“未知”和“开放热点”：
 * 只有 [ACCESSORY] 才代表车机明确下发的完整配置，其中 securityType=0 才是真正的开放热点。
 */
enum class WifiCredentialSource {
    /** 车机在 0x5703 / 0x4301 中明确下发的完整配置（开放热点也属于此）。 */
    ACCESSORY,

    /** 只知道 SSID，安全类型和密码都未知；只能核对后复用或请用户手动入网。 */
    KNOWN_SSID,

    /** 已由 ctrl 邀请或用户确认验证过的当前网络；只能绑定，不能按 SSID 重新加入。 */
    CURRENT_NETWORK,

    /** 没有可用网络信息（等待晚到 0x4301）。 */
    NONE,
}

/**
 * iAP2 发送端（iPhone 角色）控制会话：完整走通无线 CarPlay 的 bring-up 序列，
 * 最终从 0x5703 / 0x4301 解析出接收端热点与 AirPlay 端点 —— Phase 1 的 Go/No-Go 交付。
 *
 * 序列（对照 reference/xcertplay Iap2WirelessControlClient 的对端行为）：
 *   0x1D00 → 0x1D01 → 0x1D02（识别）
 *   0xAA00 → 0xAA01 → 0xAA02 → 0xAA03 → 0xAA05（仅在 MFi 证书链与挑战签名均通过密码学验证后）
 *   [配件发来 5 个订阅帧 + 0x6800 StartHID，回 0x6801]
 *   0x5702 → 0x5703（拿热点 SSID/密码/信道）
 *   0x4300 → 0x4301（拿 AirPlay 端口/公钥/无线参数）
 *   0x4E0D + 0x4E0E（通知无线可用与传输标识）
 */
class Iap2SenderSession internal constructor(
    private val channel: Iap2LinkChannel,
    private val log: (String) -> Unit,
    /** 本机真实蓝牙 MAC（0x4300/0x4E0E 的传输标识与 _carplay-ctrl 广播的 id；真车会校验）。 */
    private val bluetoothMac: String = "02:00:00:00:00:00",
    /** 本机蓝牙名（0x4E09 设备信息）。 */
    private val deviceName: String = "iPhone",
    /**
     * 收到 0x5703（热点凭据）时回调 —— 主控须立即：绑定车机 WiFi + 广播
     * `_carplay-ctrl._tcp`（带真实蓝牙 MAC）。真车（Audi MIB3）流程：
     * 车机在 WiFi 上发现该服务并 `GET /ctrl-int/1/connect` 邀请手机，
     * **邀请被接受后才发 0x4301**；若等到 0x4301 之后才广播则双方互等死锁。
     */
    private val onWifiCredentials: ((WifiConfiguration) -> Unit)? = null,
    /**
     * 0x4301 在 Phase 1 结束后才到达时的回调（车机打开 CarPlay 窗口的晚信号）。
     *
     * 保活泵此前把所有消息都当心跳只记长度：Audi MMI 9310 实测 0x4301 在
     * Phase 1 结束后 **2 分 35 秒**才到（车机侧窗口刚开），被日志吞掉后我们
     * 没有发起 AirPlay 连接，车机等 15 秒无人连入便拆掉整条 RFCOMM——
     * 用户看到的就是「连上之后自动断开」。收到就必须交给主控热更新端点/重试配对。
     */
    private val onEndpointUpdate: ((CarPlayEndpoint) -> Unit)? = null,
    /**
     * 本进程已知的车机热点 SSID（上一轮 0x5703/0x4301 或已成功入网的那个）。
     *
     * 用途：本轮既没拿到 0x5703、8 秒内也没等到 0x4301 时，**不要直接拆链**——
     * 只要手机已经在（或知道）车机热点上，就可以合成 `airPlayPort=0` 的端点，
     * 让主控绑定当前网络后用 mDNS/网关继续等（晚到的 0x4301 仍会热更新端点）。
     * 2026-10-22 奥迪日志：手机第 2 轮起就在车机热点上，却因为「没有凭据」每轮
     * 8 秒自杀一次，把车机侧的邀请窗口反复清零。
     */
    private val knownCarSsid: (() -> String?)? = null,
    /**
     * 车机是否已在 WiFi 上发过 ctrl 邀请（`GET /ctrl-int/1/connect`）。
     *
     * 邀请能到达 = 车机与手机已在同一网络、AirPlay 窗口已开。大众车机（2026-10-31 诊断报告）
     * 在手机首次完成 AirPlay 配对前不回 0x5703，也不发 0x4301，却每 20~30 秒发一次邀请；旧实现因为
     * 「不知道热点」直接拆链，邀请永远没人接。此时必须返回空端点交给主控按当前 WiFi 继续。
     */
    private val receiverInvited: (() -> Boolean)? = null,
    /**
     * 仅用于 MFi 挑战长度的按车机持久化记忆（[MfiLengthMemory]）。null = 只用进程内
     * 内存表（单测/纯 JVM），不影响协议流程。
     */
    private val context: android.content.Context? = null,
    /** 本机私有的接收端实例绑定；未知实例不共用持久化握手记忆。 */
    private val receiverBinding: String? = null,
    /** 检测草稿不修改自动兼容记忆。 */
    private val rememberMfi: Boolean = true,
    /** 链路就绪、识别接受、认证完成三个里程碑（诊断用，不影响协议流程）。 */
    private val onMilestone: (ConnectionMilestone) -> Unit = {},
    /** 有新邀请但尚无法安全关联当前链路时，保活交由主控请求用户确认。 */
    private val unverifiedInvitePending: () -> Boolean = { false },
    /** Explicitly user-enabled E2LB-only diagnostic experiment (default off). */
    private val experimentalE2lbDualGroup: Boolean = false,
    /** Production defaults to structural compatibility; strict callers/tests may inject UNAVAILABLE or a custom verifier. */
    private val mfiVerifier: MfiAuthenticationVerifier = MfiAuthenticationVerifier.STRUCTURAL_COMPATIBILITY,
) {
    /** 从 0x5703 + 0x4301 解析出的接收端信息。 */
    data class CarPlayEndpoint(
        val ssid: String,
        val passphrase: String,
        val channel: Int,
        val securityType: Int,
        val airPlayPort: Int,
        val deviceIdentifier: String?,
        val publicKey: String?,
        val sourceVersion: String?,
        val ipAddresses: List<String>,
        /**
         * `_airplay._tcp` TXT 的 features 位图（高 32 位已并入）。
         *
         * 关键位：bit38 `HK_PAIRING_AND_ENCRYPT` = 支持 HomeKit 配对/加密。
         * null = 未知（只有 0x4301、没发现 mDNS）——按「需要配对」处理，保持旧行为。
         * catplay 用它区分三个时代的接收端：pre-HomeKit（CarPlay 210.81，无该位，
         * 只能 `et=NONE` 明文会话 + AES-CTR 屏幕流）/ 支持但可跳过（280 时代）/
         * 强制配对（现代）。2026-10-19 奥迪 4xxx（4851）连不上与这条分类直接相关。
         */
        val advertisedFeatures: Long? = null,
        /** 本条蓝牙会话的身份与消息能力快照；mDNS 补全端点时必须保留。 */
        val receiverSignals: ReceiverProfile.Signals = ReceiverProfile.Signals(),
        val observation: ReceiverObservation? = null,
        /** 端口仅为网关兜底；现场声明或 mDNS 解析出的端口永不据此轮询。 */
        val portIsFallback: Boolean = false,
        /**
         * 本轮控制链路的对端蓝牙地址（ACL peer）。
         *
         * 自动重连熔断按它隔离接收端：未选定目标车机（默认自动模式）时
         * `TargetDevicePrefs` 为空，只有真实地址能避免「A 车失败拦住 B 车」。
         * null = 未知（例如合成端点）。
         */
        val peerAddress: String? = null,
        /**
         * Wi-Fi 信息来源。旧字段 [ssid]/[passphrase]/[securityType] 保留给既有解析与日志；
         * 是否允许“加入网络”只能由本字段判定。
         */
        val wifiCredentialSource: WifiCredentialSource = WifiCredentialSource.NONE,
        /** Process-local handle for retiring only the channel that delivered this endpoint. Never persisted. */
        internal val originatingControlLink: java.lang.ref.WeakReference<Iap2LinkChannel>? = null,
    ) {
        /** 只有车机明确下发的完整配置才允许交给 WifiNetworkSpecifier / connect-network。 */
        val hasCompleteWifiCredentials: Boolean
            get() = wifiCredentialSource == WifiCredentialSource.ACCESSORY && ssid.isNotBlank()

        /** 完整配置的显式转换；仅已知 SSID 时返回 null，绝不合成开放网络。 */
        fun accessoryWifiOrNull(): WifiConfiguration? =
            if (hasCompleteWifiCredentials) {
                WifiConfiguration(ssid, passphrase, channel, securityType)
            } else {
                null
            }
    }

    private val parser = Iap2Csm.Parser()
    private val bringup = CarPlayBringupState(authenticateBeforeIdentification = experimentalE2lbDualGroup)

    /** 链路终止原因（由 Iap2LinkChannel 填充），用于在上层记录有界重建的触发点。 */
    val linkTerminationReason: String?
        get() = channel.terminationReason

    /** 刚解析、尚未分类的帧（到达顺序）。 */
    private val receivedFrames = ArrayDeque<Iap2Csm.Frame>()

    /**
     * [expectOrNull] 等待期间取到的「非预期」帧暂存区；[recvFrame] 优先从这里取。
     *
     * **必须与 [receivedFrames] 分开**：两者若混用，expectOrNull 把非目标帧塞回
     * 它自己下一轮优先读取的队列，就会同一帧反复取出—记录—塞回形成活锁
     * （2026-10-18 实测：车机 bring-up 期间发 0x5000 StartNowPlayingUpdates，
     * 日志以 ~1000 行/秒刷屏直到等待超时）。
     */
    private val pendingFrames = ArrayDeque<Iap2Csm.Frame>()

    /** 暂存区上限：车机订阅类消息可能在长等待期间持续到达，无上限会吃内存。 */
    private val maxPendingFrames = 256

    private val random = SecureRandom()

    /** 0x5703 解析结果（保活期间车机重发 0x5702 时需重新应答）。 */
    @Volatile
    private var wifi: WifiConfiguration? = null

    /** 只知道名称时不得合成凭据，但晚到的地址/端口仍需沿用这条链路的名称。 */
    private var knownSessionSsid: String? = null

    /** 0x4301 脱敏结构摘要是否已记录（每轮会话一次，避免周期补发刷屏）。 */
    private var startSessionStructureLogged = false

    /** 0x4300 本轮是否已发（车机可收时会在凭据窗口内提前发，Phase 1 末尾幂等）。 */
    private var carPlayAvailabilitySent = false

    /** Frames received before 0x4300; counts include link ACK, not evidence of session acceptance. */
    private var availabilityBefore: Iap2LinkChannel.LinkSnapshot? = null
    private var availabilityReceipt: Iap2LinkEngine.ControlReceipt? = null
    private var availabilityShape: E2lbAvailabilityBodyPolicy.Shape? = null
    private var availabilityReceiverFingerprint: String? = null

    private fun isE2lb(): Boolean =
        receiverSignals.model.equals("E2LB", ignoreCase = true) &&
            receiverSignals.manufacturer.orEmpty().contains("general motors", ignoreCase = true)

    /** 最近一次晚到 0x4301 的端点指纹（车机周期重发相同内容时不重复打详情）。 */
    private var lastLateStartSessionSignature: Int? = null

    /**
     * 0x1D01 参数 6：车机声明「它可发送」的消息 ID 清单。
     * 用它判断 0x6800 (StartHID) / 0x4301 是否真的会来——声明里没有就不该盲等：
     * 奥迪实测只声明 0x5703/0xea03，旧流程因此在 0x4301 上空等 10s、StartHID 上空等 2s。
     */
    private var accessorySendIds: Set<Int> = emptySet()

    /** 0x1D01 参数 7：车机声明「它可接收」的消息 ID 清单。 */
    private var accessoryReceiveIds: Set<Int> = emptySet()

    /** 识别帧是否真的带了接收清单（空清单与「未提供」必须区分）。 */
    private var receiveListDeclared = false

    private var receiverSignals = ReceiverProfile.Signals()

    /**
     * 车机画像的 WiFi 代际判定（[ReceiverProfile.classify] 的输出，0x1D01 到达时算一次）。
     * WiFi 凭据交换的分派**只认它**，不要再用「清单里有没有 0x5702」直接判：
     * 奥迪 MMI 3315 的清单（发 2 项/收 5 项）不含 0x5702，但它实际完整支持
     * 0x5702→0x5703，且**要靠收到 0x5702 才把 AirPlay 服务拉起来**——按清单硬拦
     * 会走进「端口 7000 全程 ECONNREFUSED」的死局（2026-10-22 真车日志定谳）。
     */
    private var wifiGen: ReceiverProfile.WifiGen = ReceiverProfile.WifiGen.UNKNOWN

    /**
     * 车机链路代际（[ReceiverProfile.linkGenerationOf]，0x1D01 到达时算一次）。
     * CLASSIC_MIB3（奥迪 DELPHI 真车）= detect 后忽略 marker；
     * EVENT_LINK（其余/未知）= 按阈值升级控制通道协商。详见 [ReceiverProfile]。
     */
    var linkGeneration: ReceiverProfile.LinkGeneration = ReceiverProfile.LinkGeneration.EVENT_LINK
        private set

    /**
     * 本轮已发出的 `0xEA00`（协议号、协议名）及车机可收清单是否含 `0xEA01`。
     * 在会话线程写、在断开线程读（[stopEaSessions]），所以打包成一个 volatile 快照。
     */
    private class EaStart(
        val protocols: List<Pair<Int, String>>,
        val declaresStop: Boolean?,
    )

    @Volatile
    private var eaStart: EaStart? = null
    private val eaStopped = AtomicBoolean(false)

    /** 车机是否声明会发某消息；null = 未提供清单（未知，按保守策略等待）。 */
    private fun accessoryDeclaresSend(messageId: Int): Boolean? = if (accessorySendIds.isEmpty()) null else messageId in accessorySendIds

    /** 车机是否声明能收某消息；null = 未提供清单（未知，按保守策略继续）。 */
    private fun accessoryDeclaresReceive(messageId: Int): Boolean? = if (!receiveListDeclared) null else messageId in accessoryReceiveIds

    private companion object {
        /** 保活线程被中断后等链路关闭的上限（需大于 BT 退役时 0xEA01 的冲刷宽限）。 */
        const val INTERRUPTED_PUMP_GRACE_MILLIS = 1_000L

        /** 等 0x5703 期间检查车机 ctrl 邀请的间隔。 */
        const val INVITE_POLL_MILLIS = 500L

        /**
         * 车机「可收 0x4300 且会发 0x4301」时等 0x5703 的上限（issue #69）。
         *
         * 这类车机（上汽 AH4EM 实测）根本不参与 0x57xx，继续等旧协议只会拖到车机
         * 拆链。值取 6 秒：0x4300 已在窗口内发出，给 0x4301 足够往返时间；
         * 同时显著短于整轮预算，保证后续还能在活链路上处理 0x4301。
         * 不是协议常量，是现场观察得出的兼容阈值。
         */
        const val WIFI_CREDENTIAL_WAIT_WITH_START_SESSION_MILLIS = 6_000L

        /**
         * 等 0x4301 的短窗口（声明会发的测试台毫秒级应答；没声明的车机直接跳过）。
         * 只在「车机没给声明清单」时才会用满窗口——从 10s 收到 3s：真车整个
         * bring-up 只有几十秒预算，且实测应答都在毫秒级。
         */
        const val START_SESSION_WAIT_NANOS = 3_000_000_000L

        /**
         * 等 0x5703 的窗口。**短**：奥迪 MMI 3315 八轮实测 0x5702→0x5703 应答
         * 122/136/166/166/198/246/266/368ms，1.5s 有 4 倍余量；对不支持旧协议的
         * 车机（BMW iD9 走 NEW 分支压根不发）这一等也只是 1.5s，不拖累 bring-up。
         */
        const val WIFI_CONFIG_WAIT_NANOS = 1_500_000_000L

        /**
         * 新协议车机（没有 0x5703，AP 信息只在 0x4301 里）的等待窗口。
         * 这类车机必须先把热点信息给手机，手机才可能入网——窗口太短等于直接判死；
         * BMW iD9 实测整个 bring-up 在 10 秒量级，给 8 秒。
         */
        const val START_SESSION_WAIT_NEW_PROTOCOL_NANOS = 8_000_000_000L

        /**
         * 已知「静默过」的档位重试窗口。首次试探保留原窗口（可能是慢车机），
         * 但已经失败过一次的档位没必要再等满 6 秒——真 iPhone 应答在 100ms 级。
         */
        const val MFI_SILENT_RETRY_WINDOW_MS = 1_500L

        /** 挑战档位（长度, 首次试探窗口）：顺序与窗口由 DiPlay/Audi 双端实测决定。 */
        private val MFI_ATTEMPTS = listOf(32 to 3_000L, 20 to 6_000L, 16 to 3_000L)

        /** 真车系接收端特征（0x1D01 name/model/manufacturer 子串，小写比对）。 */
        private val LEGACY_RECEIVER_MARKERS = listOf("audi", "delphi", "mib", "harman", "porsche")
    }

    /** 从 0x1D01 提取接收端身份文本（name/model/manufacturer 小写拼接）——MFi 挑战长度选择用。 */
    private fun identityText(frame: Iap2Csm.Frame): String {
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        return listOfNotNull(
            params[0]?.value?.asStringOrEmpty(),
            params[1]?.value?.asStringOrEmpty(),
            params[2]?.value?.asStringOrEmpty(),
        ).joinToString(" ").lowercase()
    }

    private fun reached(milestone: ConnectionMilestone) {
        runCatching { onMilestone(milestone) }
    }

    fun run(timeoutMillis: Long = 60_000L): CarPlayEndpoint {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        checkBootstrapActive()
        val ready =
            try {
                channel.awaitReady(remainingMillis(deadline))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("iAP2 link negotiation cancelled")
            }
        if (!ready) {
            throw IOException(
                if (channel.isAlive) {
                    "iAP2 链路协商超时"
                } else {
                    "iAP2 链路协商期间结束: ${channel.terminationReason ?: "closed"}"
                },
            )
        }
        log("iap2 link ready peerMaxControl=${channel.peerMaxControlPayload()}")
        bringup.onLinkReady()
        reached(ConnectionMilestone.BT_LINK)

        val eaProtocols: List<Pair<Int, String>>
        val mfiEvidence: MfiChallengeEvidence
        if (experimentalE2lbDualGroup) {
            log("iap2 E2LB 实验模式：先 MFi 认证（0xAA00..0xAA05），再 Identification（0x1D00..0x1D02）")
            send(Iap2MessageIds.MFI_REQUEST_CERTIFICATE)
            val certificate = expect(Iap2MessageIds.MFI_CERTIFICATE, deadline)
            val certificateEvidence = MfiParameterEvidence.inspectNonEmptyParameter(certificate.body, expectedParameterId = 0)
            if (!certificateEvidence.valid || certificateEvidence.value == null) {
                log("iap2 rx=0xaa01 certificate TLV invalid reason=${certificateEvidence.reason}")
                bringup.onMfiEvidence(MfiChallengeEvidence.MALFORMED_RESPONSE, channel.isAlive)
                throw IOException("MFi certificate response has malformed parameter 0: ${certificateEvidence.reason}")
            }
            log("iap2 rx=0xaa01 certificate TLV structurally valid bytes=${certificateEvidence.valueBytes}; trust pending")
            val activeVerifier =
                if (mfiVerifier === MfiAuthenticationVerifier.STRUCTURAL_COMPATIBILITY) {
                    MfiAuthenticationVerifier.PRE_IDENTIFICATION_COMPATIBILITY
                } else {
                    mfiVerifier
                }
            mfiEvidence =
                runMfiChallenge(
                    deadline,
                    certificateBytes = certificate.body.copyOf(),
                    receiverIdentification = ByteArray(0),
                    prefer20First = false,
                    receiverKey = null,
                    pinnedLength = null,
                    verifier = activeVerifier,
                )
            val mfiAction = bringup.onMfiEvidence(mfiEvidence, channel.isAlive)
            if (mfiAction == MfiNextAction.ABORT) {
                if (mfiEvidence == MfiChallengeEvidence.RESPONSE_UNVERIFIED ||
                    mfiEvidence == MfiChallengeEvidence.CRYPTOGRAPHICALLY_REJECTED
                ) {
                    throw MfiAuthenticationBlockedException(mfiEvidence)
                }
                throw IOException("MFi authentication not cryptographically verified; refusing 0xaa05: " + mfiEvidence)
            }
            send(Iap2MessageIds.MFI_AUTHENTICATION_SUCCEEDED)
            bringup.onAuthSignalSent()
            if (mfiEvidence == MfiChallengeEvidence.COMPATIBILITY_STRUCTURAL) {
                log("iap2 tx=0xaa05 compatibility signal (auth-first; structurally valid 0xaa01/0xaa03)")
            } else {
                log("iap2 tx=0xaa05; MFi certificate chain and challenge signature verified")
            }
            reached(ConnectionMilestone.IAP2_AUTHENTICATED)

            // ---- 识别（在 MFi 认证之后）----
            send(Iap2MessageIds.START_IDENTIFICATION)
            val identification = expect(Iap2MessageIds.IDENTIFICATION_INFORMATION, deadline)
            logIdentification(identification)
            if (isE2lb()) {
                channel.enableConservativeStartup(replyToDetect = true)
                log("BT-LINK: E2LB conservative reliable burst enabled; bounded in-place DETECT renegotiation enabled")
            }
            send(Iap2MessageIds.IDENTIFICATION_ACCEPTED)
            log("iap2 tx=0x1d02 identification-accepted")
            bringup.onIdentified()
            reached(ConnectionMilestone.IAP2_IDENTIFIED)

            eaProtocols = parseEaProtocols(identification)
            receiverSignals = receiverSignals.copy(externalAccessoryProtocols = eaProtocols.map { it.second }.toSet())
        } else {
            // ---- 识别（默认路径：保持其它车机时序不变）----
            send(Iap2MessageIds.START_IDENTIFICATION)
            val identification = expect(Iap2MessageIds.IDENTIFICATION_INFORMATION, deadline)
            logIdentification(identification)
            if (isE2lb()) {
                channel.enableConservativeStartup(replyToDetect = false)
                log("BT-LINK: E2LB conservative reliable burst enabled; speculative DETECT marker replies disabled")
            }
            send(Iap2MessageIds.IDENTIFICATION_ACCEPTED)
            log("iap2 tx=0x1d02 identification-accepted")
            bringup.onIdentified()
            reached(ConnectionMilestone.IAP2_IDENTIFIED)

            eaProtocols = parseEaProtocols(identification)
            receiverSignals = receiverSignals.copy(externalAccessoryProtocols = eaProtocols.map { it.second }.toSet())

            // ---- MFi ----
            val identityText = identityText(identification)
            val legacyCar = LEGACY_RECEIVER_MARKERS.any { identityText.contains(it) }
            if (legacyCar) {
                log("iap2 识别为真车系（$identityText）——MFi 首选 20B（真 iPhone 实录长度；32B 对真车处置不稳定）")
            }
            send(Iap2MessageIds.MFI_REQUEST_CERTIFICATE)
            val certificate = expect(Iap2MessageIds.MFI_CERTIFICATE, deadline)
            val certificateEvidence = MfiParameterEvidence.inspectNonEmptyParameter(certificate.body, expectedParameterId = 0)
            if (!certificateEvidence.valid) {
                log("iap2 rx=0xaa01 certificate TLV invalid reason=${certificateEvidence.reason}")
                bringup.onMfiEvidence(MfiChallengeEvidence.MALFORMED_RESPONSE, channel.isAlive)
                throw IOException("MFi certificate response has malformed parameter 0: ${certificateEvidence.reason}")
            }
            if (certificateEvidence.value == null) {
                bringup.onMfiEvidence(MfiChallengeEvidence.MALFORMED_RESPONSE, channel.isAlive)
                throw IOException("MFi certificate parameter 0 unavailable after TLV validation")
            }
            log("iap2 rx=0xaa01 certificate TLV structurally valid bytes=${certificateEvidence.valueBytes}; trust pending")
            val pinnedLength = ReceiverCompatibility.resolve(receiverSignals).pinnedMfiChallengeLength
            mfiEvidence =
                runMfiChallenge(
                    deadline,
                    certificateBytes = certificate.body.copyOf(),
                    receiverIdentification = identification.body.copyOf(),
                    prefer20First = legacyCar,
                    receiverKey =
                        if (rememberMfi &&
                            pinnedLength == null
                        ) {
                            ReceiverFingerprint.handshake(receiverBinding, receiverSignals)
                        } else {
                            null
                        },
                    pinnedLength = pinnedLength,
                )
            val mfiAction = bringup.onMfiEvidence(mfiEvidence, channel.isAlive)
            if (mfiAction == MfiNextAction.ABORT) {
                if (mfiEvidence == MfiChallengeEvidence.RESPONSE_UNVERIFIED ||
                    mfiEvidence == MfiChallengeEvidence.CRYPTOGRAPHICALLY_REJECTED
                ) {
                    throw MfiAuthenticationBlockedException(mfiEvidence)
                }
                throw IOException("MFi authentication not cryptographically verified; refusing 0xaa05: " + mfiEvidence)
            }
            send(Iap2MessageIds.MFI_AUTHENTICATION_SUCCEEDED)
            bringup.onAuthSignalSent()
            if (mfiEvidence == MfiChallengeEvidence.COMPATIBILITY_STRUCTURAL) {
                log("iap2 tx=0xaa05 compatibility signal (structurally valid 0xaa01/0xaa03; Apple MFi root CA unverified)")
            } else {
                log("iap2 tx=0xaa05; MFi certificate chain and challenge signature verified")
            }
            reached(ConnectionMilestone.IAP2_AUTHENTICATED)
        }


        // ---- 设备状态问候（须紧跟 0xAA05：车机据此判定 accessory 就绪）----
        sendDeviceStateGreetings()

        // ---- EA 会话启动（MFi 认证完成后）----
        // 奥迪 0x1D01 声明 de.audi.mmicconnectdatatransfer / com.audi.cpp.eadata0/1
        // 三个 EA 协议；触摸 HID 相关数据经 EA 会话。认证前发送会噎死 DiPlay（见上）。
        val startedEa = ArrayList<Pair<Int, String>>(eaProtocols.size)
        for ((protocolId, name) in eaProtocols) {
            sendFireAndForget(
                Iap2MessageIds.EA_OPEN_SESSION,
                eaSessionParams(protocolId, name),
            )
            startedEa += protocolId to name
            eaStart = EaStart(startedEa.toList(), accessoryDeclaresReceive(Iap2MessageIds.EA_CLOSE_SESSION))
            log("iap2 tx=0xea00 startEASession protocol=$protocolId name=$name")
        }
        // EA 会话状态（0xEA03）：短窗口确认，避免挤占后续 0x5703 的等待时间。
        if (eaProtocols.isNotEmpty() &&
            accessoryDeclaresSend(Iap2MessageIds.EA_SESSION_STATUS) != false
        ) {
            val status =
                expectOrNull(
                    Iap2MessageIds.EA_SESSION_STATUS,
                    wifiRescueDeadline(deadline, 500L),
                )
            if (status != null) {
                // 参数形状（参数号与短整数值）用于核对 0xEA01 应带的会话标识
                log("iap2 rx=0xea03 EA 会话已打开（${status.body.size}B params=${paramShape(status.body)}）")
            } else {
                log("iap2 0xea03 未到（EA 会话未确认）——继续 WiFi 交换")
            }
        }

        // ---- 订阅与 HID：0x6800 是可选步骤 ----
        // xcertplay 在订阅后发 StartHID；DiPlay 删掉了这一步（订阅完直接等 0x5702）。
        // 因此这里只短暂等待：收到 0x6800 就应答 0x6801，2 秒内没等到就直接继续。
        awaitOptionalHid(deadline)

        // ---- WiFi 配置交换（两代协议）----
        // 旧协议（0x5702 → 0x5703）：手机请求，车机回 AP 明文。
        // 新协议（0x4300 → 0x4301）：**AP 信息由 0x4301 自带**（Addendum 新版的
        // WirelessCarPlayParams），BMW iD9 走这条。
        //
        // 分派依据 = [ReceiverProfile.wifiGen]，**不是**「清单里有没有声明 0x5702」：
        //  - NEW（两清单均 10+ 项仍无 0x57xx，BMW iD9 形态）→ 跳过 0x5702；
        //  - LEGACY（清单明写 0x5702/0x5703）→ 发；
        //  - UNKNOWN（清单稀疏或缺声明）→ **也发**。
        // UNKNOWN 必须发的实据（2026-10-22 奥迪 MMI 3315 真车日志）：它的可收清单
        // 只有 5 项、不含 0x5702，可是同一天同一台车，旧版本发 0x5702 后 122~368ms
        // 就回 0x5703、入网 30ms 后 AirPlay 7000 端口即可连通；而按「清单没声明就跳过」
        // 的那一版，4 轮会话一次 0x5702 都没发，车机 AirPlay 服务**始终没起来**
        // （45 次连接全部 ECONNREFUSED，_airplay._tcp 也没广播）。
        // 清单是「可实现的能力声明」，不完整的清单不能反证「不支持」——catplay 与
        // xcertplay 的车机侧都把 0x5702 列进无线清单，说明规范要求声明，但现实车机
        // 常漏写；车机对未声明消息照常 ACK（同日日志：0x4e0d/0x4e0b/0x4e0e 三条不在
        // 清单里，车机逐条 ack 到位）。
        val declaresReceiveWifi =
            accessoryDeclaresReceive(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)
        val declaresSendWifi = accessoryDeclaresSend(Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION)
        // 正向能力：车机可收 0x4300 就在 0x5702 之后立刻发，不等旧协议救援循环结束。
        // 依据是上汽 AH4EM（issue #69，0.1.7，2026-11-15 报告）：它的清单只声明
        // 收 0x4300、发 0x4301，完全不参与 0x57xx；旧实现等到整轮 deadline（车机
        // 约 60 秒后主动拆链）才去发 0x4300，通道已死，0x4300 一次都没真正发出。
        // 两条请求互不冲突：0x4300 本来就每轮无条件发送，这里只是提前到凭据窗口内。
        // 只按「是否声明可收」分派，不看品牌；未声明（null）时保持原时序。
        val declaresReceiveCarPlayAvailability = accessoryDeclaresReceive(Iap2MessageIds.CARPLAY_AVAILABILITY)
        val declaresSendStartSession = accessoryDeclaresSend(Iap2MessageIds.CARPLAY_START_SESSION)
        // 正向能力判据（只决定 **时序**，不改变画像分派）：车机声明可收 0x4300、会发
        // 0x4301，且完全不参与旧协议、也不开 EA 会话时，0x4300 在 0x5702 之后立刻发。
        //
        // 为什么不能像 issue #69 建议的那样改 ReceiverProfile.classify()：
        // 本仓库自己记录的「奥迪 MMI 3315」识别帧（ReceiverProfileTest）就是
        // 收 {0x4e0c,0x4e09,0x4300,0xea00}、发 {0x4301,0xea03}——与上汽 AH4EM 的
        // 「收 0x4300、发 0x4301、无 0x57xx」在 0x430x 能力上**完全同形**。若按
        // 「0x4300+0x4301 即 NEW」分派，那台奥迪会从「必须发 0x5702」翻成「跳过」，
        // 而 2026-10-22 真车日志定谳：跳过 0x5702 它就不启动 AirPlay 服务（45 次
        // ECONNREFUSED）。奥迪与上汽的清单在这条判据上不可区分，因此不改 classify()。
        //
        // 这里用 EA 声明的缺席把两者分开：奥迪 3315 在 0x1D01 里声明 0xea00/0xea03
        // 并走 EA 会话；上汽 AH4EM 的清单只有 2+2 项，没有任何 EA 消息。这是能力事实，
        // 不是品牌判断；任何同样形态的车机都走同一条路。旧协议声明在场时保持原时序。
        //
        // EA 判据同时看两条：0x1D01 的 EA 协议组件（eaProtocols）与两份消息清单里
        // 是否出现任一 0xEA 消息。只看前者会被「有清单、没组件」的车机漏判。
        val earlyCarPlayAvailability =
            declaresReceiveCarPlayAvailability == true &&
                declaresSendStartSession == true &&
                declaresReceiveWifi != true &&
                declaresSendWifi != true &&
                eaProtocols.isEmpty() &&
                !declaresAnyEaMessage()
        val legacyWifiExchange = wifiGen != ReceiverProfile.WifiGen.NEW
        if (!legacyWifiExchange) {
            log(
                "iap2 车机画像判 NEW（依据消息能力清单，非厂商身份）——跳过 0x5702，AP 信息由 0x4301 提供" +
                    "（清单声明 收=${declaresReceiveWifi ?: "未知"} 发=${declaresSendWifi ?: "未知"}）",
            )
        } else if (declaresReceiveWifi == false || declaresSendWifi == false) {
            log(
                "iap2 清单未声明 0x5702/0x5703（收=${declaresReceiveWifi ?: "未知"} " +
                    "发=${declaresSendWifi ?: "未知"}）但画像判 $wifiGen——仍发 0x5702" +
                    "（清单不完整不能反证「不支持」；车机对未声明消息通常照常处理）",
            )
        }
        var knownWifiSsidFromExchange: String? = null
        val wifiFromExchange: WifiConfiguration? =
            if (!legacyWifiExchange) {
                null
            } else {
                send(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)
                // 车机声明可收 0x4300：**立刻**发，与 0x5702 并行。两条请求互不冲突，
                // 且 0x4300 本来每轮都会发；提前只影响时序。上汽 AH4EM（issue #69）
                // 只认这条路，若等到救援循环结束（整轮预算，车机约 60 秒后拆链）才发，
                // 通道已死、0x4300 一次都没真正发出。
                if (earlyCarPlayAvailability) {
                    sendCarPlayAvailability()
                    log("iap2 车机可收 0x4300 且会发 0x4301（无 0x57xx、无 EA）——已在 0x5702 之后立即发出")
                }
                // 0x5703 分段等待：先重发问候、再重发 0x5702，最后才放弃走 0x4300/0x4301。
                // earlyCarPlayAvailability 时 0x4301 已在并行路径上，迟到即放弃等旧协议。
                var wifiConfiguration =
                    awaitWifiConfiguration(
                        wifiRescueDeadline(deadline, 1_500L),
                        stopOnStartSession = earlyCarPlayAvailability,
                    )
                if (wifiConfiguration == null && channel.isAlive && !startSessionPending()) {
                    sendDeviceStateGreetings(force = true)
                    log("iap2 0x5703 1.5s 未到——重发设备状态问候，继续等待")
                    wifiConfiguration =
                        awaitWifiConfiguration(
                            wifiRescueDeadline(deadline, 1_300L),
                            stopOnStartSession = earlyCarPlayAvailability,
                        )
                }
                var startSessionWhileWaiting = startSessionPending()
                if (wifiConfiguration == null && channel.isAlive && !startSessionWhileWaiting) {
                    send(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)
                    log("iap2 0x5702 重发一次（首次仅链路 ACK）")
                    // 分片等待并检查 ctrl 邀请：帕萨特 2025（2026-10-31 23:50）入网后 26 秒即发邀请，
                    // 却迟迟不回 0x5703（首次配对前）；整窗干等到会话期限（约 90 秒）才进兜底，用户早已放弃。
                    // 邀请已到 = 手机已在车机网络上，不必再等凭据。
                    //
                    // 退出上限：
                    //  - 缺省仍是整轮 deadline（邀请可能迟到几十秒，不能提前拆链）；
                    //  - 车机同时声明「可收 0x4300」且「会发 0x4301」时改用凭据等待额度。
                    //    这类车机（#69 上汽 AH4EM）根本不参与 0x57xx，旧实现会一直等到
                    //    车机自己拆链（报告里约识别后 60 秒），之后才去发 0x4300，
                    //    通道已死，0x4300 一次都没真正发出。
                    val credentialDeadline =
                        if (earlyCarPlayAvailability) {
                            wifiRescueDeadline(deadline, WIFI_CREDENTIAL_WAIT_WITH_START_SESSION_MILLIS)
                        } else {
                            deadline
                        }
                    while (wifiConfiguration == null && System.nanoTime() < credentialDeadline) {
                        wifiConfiguration =
                            expectOrNull(
                                Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION,
                                wifiRescueDeadline(credentialDeadline, INVITE_POLL_MILLIS),
                            )
                        if (wifiConfiguration == null && startSessionPending()) {
                            // 新协议先行送达：0x4301 自带 AP 信息，不必再等 0x5703。
                            startSessionWhileWaiting = true
                            log("iap2 0x4301 已到（早于 0x5703）——停止等待旧协议凭据，改用 0x4301 自带 AP 信息")
                            break
                        }
                        if (wifiConfiguration == null &&
                            (receiverInvited?.invoke() == true || unverifiedInvitePending())
                        ) {
                            log("iap2 0x5703 未到但已收到 ctrl 邀请——停止等待凭据，转入兜底")
                            break
                        }
                        if (!channel.isAlive) break
                    }
                }
                if (wifiConfiguration == null && (channel.isAlive || startSessionWhileWaiting)) {
                    log("iap2 0x5703 三段救援（问候/0x5702 重发）后仍未到达——改走 0x4300/0x4301（新版协议自带 AP 信息）")
                }
                if (wifiConfiguration == null) {
                    null
                } else {
                    // 显式断言：上面按分段等待赋值过 3 次，避免依赖 var 的智能转换
                    val parsed = parseWifiConfiguration(wifiConfiguration!!)
                    if (parsed == null) {
                        log("iap2 rx=0x5703 缺少 SSID/安全类型或非开放网络缺少密码——不当作完整凭据，继续等 0x4301")
                        null
                    } else {
                        val complete = parsed.configuration
                        if (complete == null) {
                            knownWifiSsidFromExchange = parsed.ssid
                            log(
                                "iap2 rx=0x5703 只有 SSID，缺少安全类型/密码——" +
                                    "降级为 KNOWN_SSID，不自动按热点加入",
                            )
                            null
                        } else {
                            log(
                                "iap2 rx=0x5703 SSID 已读取 channel=${complete.channel} " +
                                    "security=${complete.securityType} psk=${if (complete.passphrase.isEmpty()) "(空)" else "***"}",
                            )
                            // 真车死锁解药（catplay CarPlayInviter 实证）：车机在 WiFi 网络上发现手机的
                            // _carplay-ctrl._tcp 后主动发 GET /ctrl-int/1/connect 邀请，**邀请成功才发 0x4301**。
                            // 因此这里必须立即通知主控绑 WiFi + 广播 ctrl（带真实蓝牙 MAC 作 TXT id）。
                            onWifiCredentials?.invoke(complete)
                            complete
                        }
                    }
                }
            }

        // ---- 设备状态问候（0x4E0D/0x4E0A/0x4E09/0x4E0B → 0x4300）----
        // Audi MIB3 实测：缺这批消息时，车机对 0x4300 只回链路 ACK、不出 0x4301。
        // 幂等：0x5703 等待期间可能已提前发过（见 wifiRescueDeadline 处）。
        sendDeviceStateGreetings()

        // ---- CarPlay 会话启动 ----
        // 两种对端形态：
        //  - 测试台 DiPlay/部分车厂：收 0x4300 后回 0x4301（含 AirPlay 端口/IP/公钥）
        //  - Audi MIB3：识别清单未声明发送 0x4301 时，AirPlay 端点走 WiFi 上的 mDNS（_airplay._tcp）。
        //    只有明确未声明 0x4301 的画像才跳过等待；声明会发 0x4301 的 E2LB 不得用 mDNS 伪造交付。
        // E2LB 0x4300 使用可靠链路 ACK 与标准重传预算；若对端不确认，不能把本地 write 伪装成接收成功。
        // 幂等：车机声明可收 0x4300 时，凭据窗口内已提前发过（见 #69 分支）。
        sendCarPlayAvailability()
        // 车机声明里没有 0x4301 就直接跳过等待（Audi 实测每轮白等 10s）：
        // 真 iPhone 对这类车机也不等——AirPlay 端点经 mDNS/网关合成。
        val declaresStartSession = declaresSendStartSession
        // 没拿到 0x5703（新协议车机）时，0x4301 是**唯一**的 AP 信息来源——窗口给足；
        // 真有 0x5703 的旧协议车机保持 3 秒短窗口（应答都在毫秒级）。
        val startSessionWindow =
            if (wifiFromExchange == null) START_SESSION_WAIT_NEW_PROTOCOL_NANOS else START_SESSION_WAIT_NANOS
        var startSession: Iap2Csm.Frame? = null
        if (declaresStartSession == false) {
            log("iap2 车机未声明会发 0x4301——跳过等待（AirPlay 端点走 mDNS/网关）")
        } else {
            // 车机可能只发 0x4301 而完全不回答 0x5702：发送后先等一轮，
            // 若这段时间里 0x4301 先到了（新协议的正常顺序），直接采用。
            startSession =
                expectOrNull(
                    Iap2MessageIds.CARPLAY_START_SESSION,
                    minOf(deadline, System.nanoTime() + startSessionWindow),
                )
        }
        availabilityReceipt?.let { receipt ->
            if (isE2lb() && receipt.state != Iap2LinkEngine.ControlReceipt.State.PEER_ACKED && channel.isAlive) {
                val remainingAckBudget = minOf(channel.remainingObservedAckBudgetMillis(receipt), remainingMillis(deadline))
                if (remainingAckBudget > 0L) {
                    val result = awaitAvailabilityAckAndPumpControl(receipt, remainingAckBudget, startSession)
                    if (startSession == null) startSession = result
                    checkBootstrapActive()
                    log(
                        "iap2 0x4300 exact-sequence ACK wait result=${receipt.state} seq=${receipt.sequence} budget=${remainingAckBudget}ms startSession=${startSession != null}",
                    )
                }
            }
            if (isE2lb() &&
                experimentalE2lbDualGroup &&
                startSession == null &&
                receipt.state == Iap2LinkEngine.ControlReceipt.State.ENDED &&
                channel.isAlive
            ) {
                val renegotiationDeadline = System.nanoTime() + minOf(5_000L, remainingMillis(deadline)) * 1_000_000L
                val retryBody = E2lbAvailabilityBodyPolicy.body(E2lbAvailabilityBodyPolicy.Shape.SINGLE_GROUP, bluetoothMac)
                val retryFrame = Iap2Csm.encode(Iap2MessageIds.CARPLAY_AVAILABILITY, retryBody)
                var retrySubmission = channel.submitObservedControl(retryFrame)
                while (channel.isAlive &&
                    retrySubmission == null &&
                    startSession == null &&
                    System.nanoTime() < renegotiationDeadline
                ) {
                    checkBootstrapActive()
                    recvNewFrame(50L)?.let { frame ->
                        if (frame.messageId == Iap2MessageIds.CARPLAY_START_SESSION && startSession == null) {
                            startSession = frame
                        } else {
                            deferFrame(frame)
                        }
                    }
                    if (startSession == null && channel.isAlive) {
                        retrySubmission = channel.submitObservedControl(retryFrame)
                    }
                }
                if (retrySubmission != null) {
                    val (beforeRetry, retryReceipt) = retrySubmission
                    availabilityBefore = beforeRetry
                    availabilityReceipt = retryReceipt
                    availabilityShape = E2lbAvailabilityBodyPolicy.Shape.SINGLE_GROUP
                    log(
                        "iap2 E2LB DETECT 原地重协商已回到 NORMAL——已补发 SINGLE_GROUP 0x4300 " +
                            "seq=${retryReceipt.sequence}",
                    )
                    val retryBudget = minOf(channel.remainingObservedAckBudgetMillis(retryReceipt), remainingMillis(deadline))
                    if (retryBudget > 0L) {
                        val retryResult = awaitAvailabilityAckAndPumpControl(retryReceipt, retryBudget, startSession)
                        if (startSession == null) startSession = retryResult
                        checkBootstrapActive()
                        log(
                            "iap2 0x4300 重协商补发结果=${retryReceipt.state} seq=${retryReceipt.sequence} " +
                                "budget=${retryBudget}ms startSession=${startSession != null}",
                        )
                    }
                } else {
                    log("iap2 E2LB DETECT 原地重协商未在窗口内回到 NORMAL（alive=${channel.isAlive} startSession=${startSession != null}）")
                }
            }
        }
        availabilityBefore?.let { before ->
            val after = channel.snapshot(availabilityReceipt)
            val delta = (after.peerFrames - before.peerFrames).coerceAtLeast(0L)
            val outcome =
                Iap2AvailabilityProgress.classifyWindow(
                    before.peerFrames,
                    before.parser,
                    after.peerFrames,
                    after.parser,
                    after.receiptState,
                    after.alive,
                    startSession != null,
                    receiptEndedFrom = after.receiptEndedFrom,
                    receiptLocalWriteCompleted = after.receiptLocalWriteCompleted,
                    peerPayloadFramesDelta = (after.peerPayloadFrames - before.peerPayloadFrames).coerceAtLeast(0L),
                    peerAckOnlyFramesDelta = (after.peerAckOnlyFrames - before.peerAckOnlyFrames).coerceAtLeast(0L),
                )
            log(
                "LINK-PARSER 0x4300 window: DETECT=${after.parser.detectMarkers - before.parser.detectMarkers} " +
                    "badHeader=${after.parser.invalidHeaderChecksums - before.parser.invalidHeaderChecksums} " +
                    "badPayload=${after.parser.invalidPayloadChecksums - before.parser.invalidPayloadChecksums} " +
                    "badLength=${after.parser.invalidLengths - before.parser.invalidLengths} " +
                    "noiseBytes=${after.parser.discardedNoiseBytes - before.parser.discardedNoiseBytes}",
            )
            log(
                "iap2 0x4300 observation: peerFrames=$delta " +
                    "ackOnly=${(after.peerAckOnlyFrames - before.peerAckOnlyFrames).coerceAtLeast(0L)} " +
                    "payloadFrames=${(after.peerPayloadFrames - before.peerPayloadFrames).coerceAtLeast(0L)} " +
                    "receipt=${after.receiptState} endedFrom=${after.receiptEndedFrom ?: "none"} " +
                    "localWriteCompleted=${after.receiptLocalWriteCompleted} seq=${after.receiptSequence} result=$outcome; " +
                    "transport ACK is not CarPlay authorization",
            )
            val shouldFallbackShape =
                E2lbAvailabilityFallbackPolicy.shouldFallbackToSingleGroup(
                    isE2lb = isE2lb(),
                    shape = availabilityShape,
                    state = outcome,
                    terminationReason = after.terminationReason,
                    receiptState = after.receiptState,
                    receiptEndedFrom = after.receiptEndedFrom,
                    receiptLocalWriteCompleted = after.receiptLocalWriteCompleted,
                    startSessionReceived = startSession != null,
                    receiptSequence = after.receiptSequence,
                )
            if (shouldFallbackShape) {
                val fingerprint = availabilityReceiverFingerprint
                val remembered =
                    if (context != null && !fingerprint.isNullOrBlank()) {
                        CompatibilityPrefs.rememberE2lbSingleGroupFallback(context, fingerprint)
                    } else {
                        false
                    }
                log(
                    if (remembered) {
                        "E2LB 0x4300 DUAL_GROUP seq=${after.receiptSequence} 已写入但未获确认/链路重协商，且未收到 0x4301——" +
                            "为该车机记住下轮 SINGLE_GROUP 对照；未判定 DUAL_GROUP 是根因，用户切换实验开关可重新试验"
                    } else {
                        "E2LB 0x4300 DUAL_GROUP seq=${after.receiptSequence} 未获确认/链路重协商；无法持久化 SINGLE_GROUP 回退（缺少上下文或实验开关已关闭）"
                    },
                )
            }
            // Never carry a detect-only, unacknowledged E2LB startup into Wi-Fi discovery.
            // Throw before handing off an endpoint: the existing Bluetooth ownership and
            // reconnect circuit breaker dispose of this attempt. The bounded probe policy
            // does not inject SYN, replay auth, or authorize a new application session.
            if (Iap2AvailabilityProgress.shouldStopBeforeEndpoint(
                    isE2lb = isE2lb(),
                    state = outcome,
                    verifiedInvite = receiverInvited?.invoke() == true,
                    accessoryWifi = wifiFromExchange != null,
                )
            ) {
                val reason =
                    when {
                        after.terminationReason?.startsWith("peer restarted iAP2 negotiation") == true -> "PEER_RENEGOTIATED"
                        else -> outcome.toString()
                    }
                throw IOException("E2LB startup stopped: $reason; no verified CarPlay start")
            }
        }
        ensureEndpointHandoffActive()
        var endpoint =
            if (startSession != null) {
                parseStartSession(startSession, wifiFromExchange)
                    ?: throw IOException("Malformed 0x4301 TLV; refusing endpoint handoff")
            } else {
                // 不能断言「该车机不发」：Audi MMI 9310 声明会发、也确实发，只是晚到
                // 2 分 35 秒（2026-10-18 日志）。措辞必须保留「稍后可能补发」的预期，
                // 否则排查时会被这句话误导成「这条路对本车不通」。
                log(
                    if (declaresStartSession == true) {
                        "iap2 0x4301 在 ${startSessionWindow / 1_000_000_000}s 窗口内未到" +
                            "（车机声明会发——可能稍后补发，保活期间收到会重新触发配对）——" +
                            "先用 mDNS/网关"
                    } else {
                        "iap2 0x4301 未到（车机未声明会发；AirPlay 端点走 mDNS _airplay._tcp）"
                    },
                )
                if (wifiFromExchange != null) {
                    // 有 0x5703 的凭据、只是 0x4301 没到：端点交给 mDNS/网关合成
                    CarPlayEndpoint(
                        ssid = wifiFromExchange.ssid,
                        passphrase = wifiFromExchange.passphrase,
                        channel = wifiFromExchange.channel,
                        securityType = wifiFromExchange.securityType,
                        airPlayPort = 0,
                        deviceIdentifier = null,
                        publicKey = null,
                        sourceVersion = null,
                        ipAddresses = emptyList(),
                        wifiCredentialSource = WifiCredentialSource.ACCESSORY,
                    )
                } else {
                    // 无 0x5703。四级兜底，前三级都不拆链：
                    // ① 已知热点（上一轮拿过/已入网过，2026-10-22 奥迪：第 2 轮起手机已在
                    //    车机热点上，空端点会让主控走 mDNS/网关，0x4301 晚到仍热更新）
                    val knownSsid = knownWifiSsidFromExchange ?: knownCarSsid?.invoke()
                    val invited = receiverInvited?.invoke() == true
                    when (credentiallessFallback(knownSsid, declaresStartSession, invited, unverifiedInvitePending())) {
                        CredentiallessFallback.KNOWN_SSID -> {
                            val fallback = credentiallessEndpoint(knownSsid)!!
                            log(
                                "iap2 无新凭据——沿用已知热点继续" +
                                    "（绑定当前网络后走 mDNS/网关，晚到的 0x4301 会热更新端点），不拆链",
                            )
                            fallback
                        }

                        CredentiallessFallback.AWAIT_LATE_START_SESSION,
                        CredentiallessFallback.RECEIVER_INVITED,
                        CredentiallessFallback.AWAIT_USER_CONFIRMATION,
                        -> {
                            // ② 新协议车机（GM/Cinemo、BMW iD9 同族：无 0x5702/0x5703，AP 信息只在
                            //    0x4301 里）声明会发但窗口内未到。凯迪拉克 CT5 实测（2026-10-21 日志）：
                            //    8s 窗口全空、拆链后 6 轮循环车机始终静默；但真 iPhone 忘掉热点仍能
                            //    无线连上——车机会发 0x4301（凭据经蓝牙推送），只是晚发/等前置条件。
                            //    奥迪 MMI 9310 先例：Phase 1 结束后 2 分 35 秒才发。
                            // ③ 车机已在 WiFi 上发过 ctrl 邀请（大众 2026-10-31）：手机已在车机网络上，
                            //    车机不会再推凭据；主控按当前 WiFi 绑定后接邀请。
                            // 两种都**不拆链**：返回空端点，主控进入等待态；晚到 0x4301 由保活泵经
                            // handleLateStartSession → onEndpointUpdate 重新触发配对。
                            log(
                                if (invited) {
                                    "iap2 无 0x5703/0x4301，但车机已在 WiFi 上发过 ctrl 邀请——不拆链，" +
                                        "返回空端点，由主控按手机当前 WiFi 接邀请"
                                } else if (declaresStartSession == true) {
                                    "iap2 0x4301 窗口内未到但车机声明会发——不拆链，返回空端点进入保活；" +
                                        "晚到 0x4301 将重新触发配对（Audi MMI 9310 先例：2 分 35 秒）"
                                } else {
                                    "iap2 收到尚未核验归属的 ctrl 邀请——保活并等待用户确认当前网络"
                                },
                            )
                            CarPlayEndpoint(
                                ssid = "",
                                passphrase = "",
                                channel = 0,
                                securityType = 0,
                                airPlayPort = 0,
                                deviceIdentifier = null,
                                publicKey = null,
                                sourceVersion = null,
                                ipAddresses = emptyList(),
                                wifiCredentialSource = WifiCredentialSource.NONE,
                            )
                        }

                        CredentiallessFallback.ABORT ->
                            // ④ 一点线索都没有（连 SSID 都不知道、车机也没承诺、也没邀请），继续等只会空转。
                            throw IOException(
                                "未拿到车机热点凭据：本轮 0x5702/0x4301 都没给出 AP 信息，" +
                                    "车机也未发 ctrl 邀请，且本进程没有已知的车机热点（请先在车机上重新选择本机）",
                            )
                    }
                }
            }
        if (endpoint.ssid.isEmpty() && knownWifiSsidFromExchange != null) {
            endpoint =
                endpoint.copy(
                    ssid = knownWifiSsidFromExchange!!,
                    wifiCredentialSource = WifiCredentialSource.KNOWN_SSID,
                )
        }
        if (startSession != null) {
            logStartSessionStructure(startSession)
            log(
                "iap2 rx=0x4301 airPlayPort=${endpoint.airPlayPort} " +
                    "deviceFingerprint=${diagnosticFingerprint(endpoint.deviceIdentifier)} " +
                    "publicKeyFingerprint=${diagnosticFingerprint(endpoint.publicKey)} " +
                    "srcvers=${endpoint.sourceVersion} ips=${endpoint.ipAddresses}",
            )
        }

        // 真机顺序：0x4301 之后回 0x4E0E（传输标识确认）。
        // Audi 实测：车机对该消息**接受但从不 ACK**（其余包毫秒级 ACK）——必须发后不管，
        // 否则重传看门狗在 +20s 把整条蓝牙链路杀掉（EA 会话/触摸载体随之丢失）。
        if (Iap2OptionalMessagePolicy.shouldSend(
                Iap2MessageIds.DEVICE_TRANSPORT_IDENTIFIER,
                accessoryDeclaresReceive(Iap2MessageIds.DEVICE_TRANSPORT_IDENTIFIER),
                receiverSignals.model,
                receiverSignals.manufacturer,
            )
        ) {
            sendFireAndForget(
                Iap2MessageIds.DEVICE_TRANSPORT_IDENTIFIER,
                Iap2Csm.string(0, bluetoothMac),
            )
        } else {
            log("iap2 E2LB 实验 SKIP 0x4e0e: 明确未声明可接收（不代表此消息是故障根因）")
        }
        log(
            "iap2 0x4e0d/0x4e0e/0x4300 —— Phase 1 结束：" +
                "wifiSource=${endpoint.wifiCredentialSource} startSession=${startSession != null} " +
                "advertisedAirPlayPort=${endpoint.airPlayPort > 0}",
        )

        // 后续（Phase 2）：加入热点 → mDNS 解析 _airplay._tcp → AirPlay 主会话。
        // 0x5703 缺席时 AP 信息来自 0x4301（已并入 endpoint）——保活期车机重发
        // 0x5703/0x4301 都要用它解析，不能留空。
        // 空端点（声明会发 0x4301 但窗口内未到）必须保持 wifi=null：否则保活期
        // parseStartSession 的 `ap = wifi ?: fromSession` 会用空凭据覆盖晚到 0x4301
        // 自带的 AP 信息，把唯一的凭据来源丢掉。
        val completeWifi = wifiFromExchange ?: endpoint.accessoryWifiOrNull()
        if (completeWifi != null) {
            this.wifi = completeWifi
        }
        knownSessionSsid = endpoint.ssid.takeIf { it.isNotBlank() }
        val result = endpoint.copy(receiverSignals = receiverSignals)
        val route =
            CarPlayEndpointRoutePolicy.classify(
                result.ssid,
                result.wifiCredentialSource != WifiCredentialSource.NONE,
                result.airPlayPort,
                EndpointHosts.hasUsable(result.ipAddresses),
            )
        ensureEndpointHandoffActive()
        bringup.observeEndpoint(result.ssid, route)
        log(
            "iap2 bring-up route=" + route + " MFi=" + mfiEvidence +
                " (route is not network authorization or successful CarPlay display)",
        )
        return result
    }

    /** Recheck E2LB after the startup observation snapshot. */
    internal fun ensureEndpointHandoffActive() {
        checkBootstrapActive()
        if (isE2lb()) channel.requireLiveForHandoff()
    }

    /**
     * Phase 2 过渡：bring-up 完成后保持链路打开，持续记录配件发来的控制消息
     * （如 0x4E0E 后重发的 0x5703、位置请求 0xFFFA 等），直到链路断开。
     * 真实无线 CarPlay 中这条控制通道与 AirPlay 会话并存于整个连接生命周期。
     */
    fun pumpIncomingForever() {
        log("SESSION 保活中（链路保持打开，持续记录配件消息）")
        // 同一消息 ID 连续到达时限流：车机进入媒体播放后会周期性发 NowPlaying 更新，
        // 逐条打日志会把文件日志撑爆（文件超 2MB 直接删，等于丢掉真正有用的上下文）。
        var lastLoggedId = -1
        var repeatCount = 0
        while (true) {
            val frame = recvFrame(30_000L)
            if (frame == null) {
                if (!channel.isAlive) break
                if (Thread.currentThread().isInterrupted) {
                    // 线程被叫停（BT 客户端 stop）而链路仍开：通常是断开时 0xEA01 的冲刷宽限期。
                    // 中断状态下每次 recv 都立即返回，继续循环会空转；等链路关闭（有界）后退出。
                    Thread.interrupted()
                    val closed =
                        try {
                            channel.awaitTerminated(INTERRUPTED_PUMP_GRACE_MILLIS)
                        } catch (_: InterruptedException) {
                            false
                        }
                    Thread.currentThread().interrupt()
                    log("SESSION 保活线程被中断——${if (closed) "链路已关闭" else "链路仍开，放弃保活"}")
                    break
                }
                continue
            }
            // 生命周期消息必须先于日志限流处理：0x4301 可能作为「车机刚打开 CarPlay
            // 窗口」的晚信号在 Phase 1 之后才到。若跟着限流逻辑走，它要么被当成
            // keep-alive 只记长度，要么因与上一条同 ID 被 continue 掉——两种都等于
            // 丢弃（2026-10-18 Audi MMI 9310「连上后 15 秒自动断开」的根因）。
            if (frame.messageId == Iap2MessageIds.CARPLAY_START_SESSION) {
                handleLateStartSession(frame)
            }
            // 同理：0x5703 不能在保活期只记长度就丢。凭据等待窗口有界（见 #69 的
            // earlyCarPlayAvailability 分支），慢一点的车机可能在窗口之后才回
            // 0x5703；旧实现会在这里丢掉唯一的热点凭据，让「清单稀疏但实际支持
            // 旧协议」的接收端从能入网退化成永不入网（PR #71 审查 P2）。
            if (frame.messageId == Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION) {
                handleLateWifiConfiguration(frame)
            }
            if (frame.messageId == lastLoggedId) {
                repeatCount++
                if (repeatCount % 100 != 0) continue
            } else {
                if (repeatCount >= 99) {
                    log("iap2 上一条 0x${lastLoggedId.toString(16)} 重复 ${repeatCount + 1} 次（同类已限流）")
                }
                lastLoggedId = frame.messageId
                repeatCount = 0
            }
            log(
                "iap2 rx=0x${frame.messageId.toString(16).padStart(4, '0')} " +
                    "(${Iap2MessageIds.nameOf(frame.messageId)}) keep-alive bytes=${frame.body.size}",
            )
        }
        log("SESSION 保活结束（链路断开）")
    }

    /**
     * 保活期间收到 0x5703（旧协议凭据晚到）：解析并沿用，**不能只记长度丢掉**。
     *
     * 触发场景：车机在 0x1D01 里只声明收 0x4300/发 0x4301（清单稀疏），但实际
     * 也可能回 0x5703，只是比凭据等待窗口慢。窗口结束后端点已按 0x4301 交出，
     * 此时到达的 0x5703 仍是有效的 AP 凭据——旧实现在这里只打 keep-alive 日志，
     * 让能入网的接收端退化成永不入网（PR #71 审查 P2）。
     *
     * 幂等：除非凭据变化（SSID/口令/信道/安全类型）或本轮从未拿到完整配置，
     * 否则不重复回调，避免车机周期重发把主控的网络绑定反复推翻。
     */
    private fun handleLateWifiConfiguration(frame: Iap2Csm.Frame) {
        val parsed =
            parseWifiConfiguration(frame) ?: run {
                log("iap2 rx=0x5703（晚到）缺少 SSID——忽略")
                return
            }
        val complete = parsed.configuration
        if (complete == null) {
            if (knownSessionSsid == null && parsed.ssid.isNotBlank()) {
                knownSessionSsid = parsed.ssid
            }
            log("iap2 rx=0x5703（晚到）只有 SSID，缺少安全类型/密码——仅记为已知热点")
            return
        }
        if (complete == wifi) {
            log("iap2 rx=0x5703（晚到）与已缓存凭据一致——忽略")
            return
        }
        val firstComplete = wifi == null
        wifi = complete
        if (knownSessionSsid.isNullOrBlank()) knownSessionSsid = complete.ssid
        log(
            "iap2 rx=0x5703（晚到，Phase 1 之后）SSID 已读取 channel=${complete.channel} " +
                "security=${complete.securityType} psk=${if (complete.passphrase.isEmpty()) "(空)" else "***"}" +
                if (firstComplete) "——本轮首个完整凭据，交给主控绑 WiFi/接邀请" else "——凭据已更新",
        )
        onWifiCredentials?.invoke(complete)
    }

    /**
     * 保活期间收到 0x4301：解析成端点交给主控（配对窗口内热更新，或上一轮失败后重走）。
     * 没有 0x5703 缓存时（新协议车机：BMW iD9 只有 0x4301）AP 信息直接从 0x4301 的
     * 无线组解析——这正是这类车机唯一的凭据来源，不能像旧代码那样「无 0x5703 就忽略」。
     */
    private fun handleLateStartSession(frame: Iap2Csm.Frame) {
        logStartSessionStructure(frame)
        var endpoint =
            parseStartSession(frame, wifi) ?: run {
                log("iap2 rx=0x4301（晚到）TLV 不完整或关键参数重复——拒绝端点更新")
                return
            }
        if (endpoint.ssid.isBlank()) {
            knownSessionSsid?.let { known ->
                endpoint = endpoint.copy(ssid = known, wifiCredentialSource = WifiCredentialSource.KNOWN_SSID)
            }
        }
        val accessoryWifi = endpoint.accessoryWifiOrNull()
        if (wifi == null && accessoryWifi != null) {
            wifi = accessoryWifi
            log("iap2 0x4301 自带 AP 信息：SSID 已读取——已缓存，供后续 0x5703/0x4301 复用")
        }
        if (endpoint.ssid.isEmpty() && endpoint.airPlayPort <= 0 && !EndpointHosts.hasUsable(endpoint.ipAddresses)) {
            log("iap2 rx=0x4301（晚到）——无线组里没解析出 SSID、端口或可用 IP，本条忽略")
            return
        }
        if (endpoint.ssid.isNotEmpty()) {
            knownSessionSsid = endpoint.ssid
        }
        // 车机可能周期性重发同一份 0x4301：详情只在端点变化时打，避免刷日志。
        if (endpoint.hashCode() != lastLateStartSessionSignature) {
            lastLateStartSessionSignature = endpoint.hashCode()
            log(
                "iap2 rx=0x4301（晚到，Phase 1 之后）airPlayPort=${endpoint.airPlayPort} " +
                    "deviceFingerprint=${diagnosticFingerprint(endpoint.deviceIdentifier)} " +
                    "publicKeyFingerprint=${diagnosticFingerprint(endpoint.publicKey)} " +
                    "srcvers=${endpoint.sourceVersion} ips=${endpoint.ipAddresses}" +
                    "——交给主控热更新端点/重试配对",
            )
        }
        val route =
            CarPlayEndpointRoutePolicy.classify(
                endpoint.ssid,
                endpoint.wifiCredentialSource != WifiCredentialSource.NONE,
                endpoint.airPlayPort,
                EndpointHosts.hasUsable(endpoint.ipAddresses),
            )
        if (!bringup.observeEndpoint(endpoint.ssid, route)) {
            log("iap2 late 0x4301: incomplete retransmission ignored for the same hotspot")
            return
        }
        onEndpointUpdate?.invoke(endpoint)
    }

    /**
     * 0x4301 只记录结构，不记录原始字节：无线组可能包含 SSID、口令和设备标识，
     * 将整帧转十六进制仍然等于明文泄露，不能依赖后续诊断脱敏器识别二进制内容。
     */
    private fun logStartSessionStructure(frame: Iap2Csm.Frame) {
        if (startSessionStructureLogged) return
        startSessionStructureLogged = true
        val parsed = Iap2Csm.parseParamsStrict(frame.body)
        val topLevel = parsed.params
        val topSummary = Iap2Csm.redactedParamsSummary(frame.body)
        val wirelessSummary =
            topLevel?.firstOrNull { it.id == 1 }?.value?.let(Iap2Csm::redactedParamsSummary) ?: "absent"
        log(
            "iap2 0x4301 结构摘要（敏感参数值已省略） body=${frame.body.size}B " +
                "top=[$topSummary] wireless=[$wirelessSummary]",
        )
    }

    private fun diagnosticFingerprint(value: String?): String {
        if (value.isNullOrBlank()) return "none"
        val digest = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray())
        return digest.take(6).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    // ---- 帧收发 ----

    /**
     * MFi 挑战应答：按「对端可接受的长度」依次尝试；收到签名后必须完成证书链和挑战签名验证。
     * 基础顺序与窗口由两端实测决定（2026-10-09/10，缺一不可）：
     *  - **32B 优先**：测试台 DiPlay（Carlinkit AuthV3 EC 身份）**只接受精确 32B**，
     *    长度不对会直接断开链路（实测 70~350ms 内断链）；其应答快（~0.2s），3s 窗口足够。
     *  - **20B 次之**：真车 Audi MIB3 对 20B 秒答（catplay/extractor 真车实录同款）；
     *    对 32B 的处置两种都出现过——10-09 静默不断链、10-11 拆链。
     *  - **16B 兜底**：部分旧配件。
     *
     * 顺序**以按车机持久化的记忆为准**（[MfiLengthMemory]，基线只作冷启动与兜底）：
     * 2026-10-19 奥迪 MMI 3315 实测 20B 静默 6 秒、32B 0.64 秒应答——只靠基线
     * 「真车都 20B 优先」每次连接都白等 6 秒。记忆命中后直接把上次成功的长度排第一。
     * 全部无应答时返回 TIMED_OUT；收到响应仍必须由注入的正式 MFi verifier 验证，否则中止。
     */
    private fun runMfiChallenge(
        deadline: Long,
        certificateBytes: ByteArray,
        receiverIdentification: ByteArray,
        prefer20First: Boolean = false,
        receiverKey: String?,
        /** 接收端策略固定的挑战长度：只发这一档，等 [MfiLengthMemory.KNOWN_GOOD_WINDOW_MS]。 */
        pinnedLength: Int? = null,
        verifier: MfiAuthenticationVerifier = mfiVerifier,
    ): MfiChallengeEvidence {
        var sawExplicitRejection = false
        val baselineLengths =
            if (prefer20First) {
                listOf(MFI_ATTEMPTS[1].first, MFI_ATTEMPTS[0].first, MFI_ATTEMPTS[2].first)
            } else {
                MFI_ATTEMPTS.map { it.first }
            }
        val windowOf = MFI_ATTEMPTS.associate { it.first to it.second }
        val loadedMemory = receiverKey?.let { MfiLengthMemory.load(context, it) } ?: MfiLengthMemory.Entry()
        val memory =
            if (verifier === MfiAuthenticationVerifier.UNAVAILABLE) {
                loadedMemory.copy(succeeded = null)
            } else {
                loadedMemory
            }
        val order = pinnedLength?.let { listOf(it) } ?: MfiLengthMemory.orderAttempts(baselineLengths, memory)
        if (pinnedLength != null) {
            log("iap2 MFi 固定 ${pinnedLength}B（接收端策略）——只发一次，窗口 ${MfiLengthMemory.KNOWN_GOOD_WINDOW_MS}ms")
        } else if (!memory.isEmpty) {
            log(
                "iap2 MFi 按车机记忆（$receiverKey）：${MfiLengthMemory.describe(memory)}" +
                    " → 本轮顺序 ${order.joinToString("/")}B",
            )
        }
        for ((position, size) in order.withIndex()) {
            checkBootstrapActive()
            if (remainingMillis(deadline) <= 0L) break
            // 成功过的档位等足（车机芯片可能卡住数十秒），静默过的档位缩短窗口
            val baseWindow = windowOf[size] ?: MFI_ATTEMPTS.last().second
            val windowMillis =
                if (pinnedLength != null) {
                    MfiLengthMemory.KNOWN_GOOD_WINDOW_MS
                } else {
                    MfiLengthMemory.challengeWindow(size, memory, baseWindow, MFI_SILENT_RETRY_WINDOW_MS)
                }
            val challenge = ByteArray(size).also(random::nextBytes)
            send(Iap2MessageIds.MFI_REQUEST_CHALLENGE, Iap2Csm.param(0, challenge))
            log("iap2 tx=0xaa02 challenge=${size}B（第 ${position + 1} 次，窗口 ${windowMillis}ms）")
            val window = minOf(System.nanoTime() + windowMillis * 1_000_000L, deadline)
            var acceptedEvidence: MfiChallengeEvidence? = null
            var gotFailure = false
            while (true) {
                val remaining = (window - System.nanoTime()) / 1_000_000L
                if (remaining <= 0) break
                val frame = recvNewFrame(remaining)
                checkBootstrapActive()
                if (frame == null) {
                    if (!channel.isAlive) {
                        log("iap2 MFi 挑战期间链路断开（${size}B）；原因未验证，不记为认证拒绝")
                        return MfiChallengeEvidence.LINK_LOST
                    }
                    continue
                }
                when (frame.messageId) {
                    Iap2MessageIds.MFI_RESPONSE -> {
                        val responseEvidence = MfiParameterEvidence.inspectNonEmptyParameter(frame.body, expectedParameterId = 0)
                        if (!responseEvidence.valid) {
                            log("iap2 rx=0xaa03 signature TLV invalid reason=${responseEvidence.reason}")
                            return MfiChallengeEvidence.MALFORMED_RESPONSE
                        }
                        val signatureBytes =
                            responseEvidence.value
                                ?: return MfiChallengeEvidence.MALFORMED_RESPONSE
                        val verification = verifier.verifySafely(certificateBytes, receiverIdentification, challenge, signatureBytes)
                        when (verification) {
                            MfiVerificationResult.VERIFIED -> {
                                log("iap2 rx=0xaa03; certificate chain and challenge signature verified")
                                receiverKey?.let { MfiLengthMemory.recordSuccess(context, it, size) }
                                acceptedEvidence = MfiChallengeEvidence.VERIFIED
                            }
                            MfiVerificationResult.COMPATIBILITY_ACCEPTED -> {
                                log(
                                    "iap2 rx=0xaa03 structurally valid (${responseEvidence.valueBytes}B); " +
                                        "compatibility mode accepts without Apple MFi root CA",
                                )
                                receiverKey?.let { MfiLengthMemory.recordSuccess(context, it, size) }
                                acceptedEvidence = MfiChallengeEvidence.COMPATIBILITY_STRUCTURAL
                            }
                            MfiVerificationResult.TRUST_MATERIAL_UNAVAILABLE -> {
                                log(
                                    "iap2 rx=0xaa03 structurally valid (${responseEvidence.valueBytes}B), but authorized MFi trust material/verifier unavailable",
                                )
                                return MfiChallengeEvidence.RESPONSE_UNVERIFIED
                            }
                            MfiVerificationResult.CERTIFICATE_REJECTED,
                            MfiVerificationResult.SIGNATURE_REJECTED,
                            -> {
                                log("iap2 rx=0xaa03 cryptographic verification rejected: $verification")
                                return MfiChallengeEvidence.CRYPTOGRAPHICALLY_REJECTED
                            }
                        }
                    }

                    Iap2MessageIds.MFI_AUTHENTICATION_FAILED -> {
                        log("iap2 rx=0xaa04 挑战 ${size}B 被拒")
                        gotFailure = true
                    }

                    else -> deferFrame(frame)
                }
                if (acceptedEvidence != null || gotFailure) break
            }
            if (acceptedEvidence != null) return acceptedEvidence
            if (gotFailure) {
                sawExplicitRejection = true
                receiverKey?.let { MfiLengthMemory.recordRejected(context, it, size) }
            } else {
                receiverKey?.let { MfiLengthMemory.recordSilent(context, it, size) }
            }
            if (position < order.size - 1) {
                log("iap2 MFi ${size}B 无应答，改用 ${order[position + 1]}B 重试")
            } else {
                log("iap2 MFi 挑战结束：未观察到有效 0xaa03，不能视为认证成功")
            }
        }
        return if (sawExplicitRejection) {
            MfiChallengeEvidence.EXPLICITLY_REJECTED
        } else {
            MfiChallengeEvidence.TIMED_OUT
        }
    }

    /** 设备状态问候只发一次；[force] = true 时再发一轮（0x5703 等待期间的补救）。 */
    private var greetingsSent = false

    /**
     * 设备状态问候：0x4E0D 无线会话标识 / 0x4E0A 语言 / 0x4E09 设备名 /
     * 0x4E0B 设备时间 / 0x4E0C 设备 UUID。必须紧跟 0xAA05 发送。
     */
    private fun sendDeviceStateGreetings(force: Boolean = false) {
        if (greetingsSent && !force) return
        greetingsSent = true
        val includeWirelessUpdate =
            Iap2OptionalMessagePolicy.shouldSend(
                Iap2MessageIds.WIRELESS_CARPLAY_UPDATE,
                accessoryDeclaresReceive(Iap2MessageIds.WIRELESS_CARPLAY_UPDATE),
                receiverSignals.model,
                receiverSignals.manufacturer,
            )
        if (includeWirelessUpdate) {
            send(Iap2MessageIds.WIRELESS_CARPLAY_UPDATE, Iap2Csm.u8(0, 1))
        } else {
            log("iap2 E2LB 实验 SKIP 0x4e0d: 明确未声明可接收（不影响其它车机）")
        }
        send(Iap2MessageIds.DEVICE_LANGUAGE_UPDATE, Iap2Csm.string(0, "zh-CN"))
        send(Iap2MessageIds.DEVICE_INFORMATION_UPDATE, Iap2Csm.string(0, deviceName))
        val epochSeconds = System.currentTimeMillis() / 1000L
        val timezoneMinutes =
            java.util.TimeZone
                .getDefault()
                .getOffset(System.currentTimeMillis()) / 60_000
        send(
            Iap2MessageIds.DEVICE_TIME_UPDATE,
            Iap2Csm.param(0, u64Bytes(epochSeconds)) +
                Iap2Csm.u16(1, timezoneMinutes and 0xFFFF) +
                Iap2Csm.u8(2, 0),
        )
        send(
            Iap2MessageIds.DEVICE_UUID_UPDATE,
            Iap2Csm.string(0, deviceUuid()),
        )
        log(
            "iap2 设备状态问候实际排队=${if (includeWirelessUpdate) "0x4e0d/" else ""}0x4e0a/0x4e09/0x4e0b/0x4e0c" +
                "（按明示清单过滤可选项；无会话启动保证）",
        )
    }

    /**
     * 0x4300（CarPlayAvailability）每轮会话**至多一次**；E2LB 必须使用可靠链路 ACK。
     *
     * 理由：它是「询问车机能否开始 CarPlay」的全局请求，不是可重放的订阅。
     * 车机可收 0x4300 时在凭据窗口内提前发（#69），Phase 1 末尾再调用时落到
     * 幂等分支——否则同一轮会向对端发两条语义相同的请求，属于未经证实的
     * 协议行为（issue #69 明确要求不要并发发送可能冲突的协议消息）。
     *
     * E2LB 的 0x4300 不是 fire-and-forget：iAP2 link ACK/retransmission 必须保持启用。
     * 若协商未提供 ACK 能力，则明确失败，不以本地 write 成功冒充接收确认。
     */
    private fun sendCarPlayAvailability() {
        if (carPlayAvailabilitySent) return
        // Persistent fallback is only safe when the private receiver store supplied its stable
        // HMAC binding. Never derive a persistent key from an empty/missing binding: two identical
        // E2LB units could otherwise share one experiment result before the store is ready.
        val receiverFingerprint = ReceiverFingerprint.e2lbAvailabilityFingerprint(receiverBinding, receiverSignals)
        availabilityReceiverFingerprint = receiverFingerprint
        val rememberedFallback =
            if (context != null && ReceiverFingerprint.isE2lbAvailabilityFingerprint(receiverFingerprint)) {
                CompatibilityPrefs.e2lbSingleGroupFallbackFor(context, receiverFingerprint)
            } else {
                false
            }
        val autoFallback =
            E2lbAvailabilityFallbackPolicy.shouldUseRememberedSingleGroup(
                isE2lb = isE2lb(),
                experimentEnabled = experimentalE2lbDualGroup,
                contextAvailable = context != null,
                receiverFingerprint = receiverFingerprint,
                remembered = rememberedFallback,
            )
        if (isE2lb() && experimentalE2lbDualGroup && receiverFingerprint == null) {
            log(
                "E2LB 0x4300：本机接收端实例绑定尚不可用，本轮保留用户选择的报文形态，" +
                    "但不读取或持久化跨轮自动回退",
            )
        }
        val useDualGroup = false
        val selectedShape =
            E2lbAvailabilityBodyPolicy.select(
                receiverSignals.model,
                receiverSignals.manufacturer,
                bluetoothMac,
                useDualGroup,
            )
        availabilityShape = selectedShape
        if (autoFallback) {
            log("E2LB 0x4300：此前 DUAL_GROUP 的同一发送序号未获确认/对端重协商，本轮自动使用 SINGLE_GROUP；切换实验开关可清除此回退")
        }
        val body = E2lbAvailabilityBodyPolicy.body(selectedShape, bluetoothMac)
        val frame = Iap2Csm.encode(Iap2MessageIds.CARPLAY_AVAILABILITY, body)
        if (isE2lb()) {
            if (!channel.supportsObservedControl()) {
                throw IOException("E2LB 0x4300 requires an ACK-capable negotiated iAP2 link")
            }
            if (frame.size > (channel.peerMaxControlPayload() ?: 0)) {
                throw IOException("E2LB 0x4300 exceeds the negotiated iAP2 control payload limit")
            }
            val submission = channel.submitObservedControl(frame)
            if (submission != null) {
                availabilityBefore = submission.first
                availabilityReceipt = submission.second
                val snapshot = channel.snapshot(submission.second)
                log(
                    "iap2 tx=0x4300 reliable receipt=${snapshot.receiptState} " +
                        "seq=${snapshot.receiptSequence} endedFrom=${snapshot.receiptEndedFrom} " +
                        "localWriteCompleted=${snapshot.receiptLocalWriteCompleted}",
                )
                if (!snapshot.alive) {
                    throw IOException("E2LB availability transport ended during submission; no startup authorization established")
                }
            } else {
                throw IOException("E2LB availability submission unavailable; no startup authorization established")
            }
        } else {
            availabilityBefore = channel.snapshot()
            sendFireAndForget(Iap2MessageIds.CARPLAY_AVAILABILITY, body)
        }
        log("iap2 0x4300 形态=$selectedShape (E2LB 实验开关=$experimentalE2lbDualGroup 自动回退=$autoFallback；等待链路 ACK 与应用层 0x4301)")
        carPlayAvailabilitySent = true
        reached(ConnectionMilestone.CARPLAY_AVAILABILITY_SUBMITTED)
        log("iap2 0x4300 已提交；等待真实累计 ACK 与车机 0x4301，二者均未由本地 write 推断")
    }

    /** 两份清单里是否声明了任一 EA 消息（0xEA00/0xEA01/0xEA03）——用于区分是否走 EA 通道。 */
    private fun declaresAnyEaMessage(): Boolean {
        val eaIds = intArrayOf(Iap2MessageIds.EA_OPEN_SESSION, Iap2MessageIds.EA_CLOSE_SESSION, Iap2MessageIds.EA_SESSION_STATUS)
        return eaIds.any { it in accessorySendIds || it in accessoryReceiveIds }
    }

    /** 0x4301 是否已在等待旧协议凭据期间先行到达（暂存区里等后续消费）。 */
    private fun startSessionPending(): Boolean =
        channel.isAlive && pendingFrames.any { it.messageId == Iap2MessageIds.CARPLAY_START_SESSION }

    /**
     * 等 0x5703，但可被先行到达的 0x4301 提前结束（[stopOnStartSession]）。
     *
     * 新协议车机（AP 信息自带于 0x4301）没必要耗完旧协议窗口；旧协议车机保持
     * 原来的整段等待，行为不变。
     */
    private fun awaitWifiConfiguration(
        deadlineNanos: Long,
        stopOnStartSession: Boolean,
    ): Iap2Csm.Frame? {
        if (!stopOnStartSession) return expectOrNull(Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION, deadlineNanos)
        while (true) {
            val frame =
                expectOrNull(
                    Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION,
                    wifiRescueDeadline(deadlineNanos, INVITE_POLL_MILLIS),
                )
            if (frame != null) return frame
            if (startSessionPending()) {
                log("iap2 0x4301 已到（早于 0x5703）——停止等待旧协议凭据，改用 0x4301 自带 AP 信息")
                return null
            }
            if (!channel.isAlive || System.nanoTime() >= deadlineNanos) return null
        }
    }

    /**
     * 发送被链路拒绝时的错误文本，必须区分两种完全不同的原因（issue #69）：
     *  - 对端/链路**先**关闭，我们随后往死通道写：报告里会写成「发送 0x4300 时关闭」，
     *    读日志的人会误以为 0x4300 导致拆链；
     *  - 链路仍在但本次写入失败。
     * 两者都附上链路自身的终止原因（有则给出），避免再靠猜。
     */
    private fun sendFailureText(messageId: Int): String {
        val id = "0x${messageId.toString(16)}"
        if (channel.isAlive) return "iAP2 发送 $id 失败：链路仍在线，写入被拒"
        val reason = channel.terminationReason?.takeIf { it.isNotBlank() }
        return if (reason == null) {
            "iAP2 发送 $id 失败：链路已结束（关闭来源未确定）"
        } else {
            "iAP2 发送 $id 失败：链路已结束（$reason）"
        }
    }

    /** 分段等待用的截止时刻：取「整体 deadline」与「再等 millis 毫秒」的较小值。 */
    private fun wifiRescueDeadline(
        deadlineNanos: Long,
        millis: Long,
    ): Long = minOf(deadlineNanos, System.nanoTime() + millis * 1_000_000L)

    private fun send(
        messageId: Int,
        vararg body: ByteArray,
    ) {
        val joined =
            when (body.size) {
                0 -> ByteArray(0)
                1 -> body[0]
                else -> body.reduce { acc, bytes -> acc + bytes }
            }
        val frame = Iap2Csm.encode(messageId, joined)
        val limit = channel.peerMaxControlPayload() ?: (frame.size - 1).coerceAtLeast(1)
        var offset = 0
        while (offset < frame.size) {
            val end = minOf(offset + limit, frame.size)
            if (!channel.sendControl(frame.copyOfRange(offset, end))) {
                throw IOException(sendFailureText(messageId))
            }
            offset = end
        }
        log("iap2 tx=0x${messageId.toString(16).padStart(4, '0')}")
    }

    /**
     * `0xEA00` / `0xEA01` 的参数：0 = 协议号，1 = EA 协议名（UTF-8 字符串）。
     * 0xEA00 发成协议号时车机不回 0xEA03；0xEA01 沿用与 0xEA00 相同的参数，
     * 让车机拿到与开会话时一致的标识（车机是否据此关闭会话尚待实车确认）。
     */
    private fun eaSessionParams(
        protocolId: Int,
        name: String,
    ): ByteArray = Iap2Csm.u8(0, protocolId) + Iap2Csm.string(1, name)

    /** 本轮是否有待关闭的 EA 会话（廉价判断，不做 I/O；调用方据此决定是否走后台退役）。 */
    fun hasEaSessionsToStop(): Boolean = decideEaStop() == EaSessionStop.Decision.SEND

    private fun decideEaStop(): EaSessionStop.Decision {
        val start = eaStart
        return EaSessionStop.decide(
            startedProtocols = start?.protocols?.size ?: 0,
            alreadyStopped = eaStopped.get(),
            declaresStop = start?.declaresStop,
            linkAlive = channel.isAlive,
        )
    }

    /**
     * 断开前为本轮每个已开的 EA 协议发 `0xEA01` StopEASession（发后不管，每轮至多一次）。
     *
     * 写 socket 可能阻塞，调用方应在后台线程调用，并在关闭链路前留出冲刷时间。
     * 判据见 [EaSessionStop]。
     *
     * @return 实际交给链路的条数；0 = 未发（原因已写日志）
     */
    fun stopEaSessions(reason: String): Int {
        val decision = decideEaStop()
        if (decision != EaSessionStop.Decision.SEND) {
            if (decision != EaSessionStop.Decision.NOT_STARTED) {
                log("iap2 不发 0xea01：${decision.label}（$reason）")
            }
            return 0
        }
        if (!eaStopped.compareAndSet(false, true)) return 0
        val protocols = eaStart?.protocols.orEmpty()
        val idle = channel.millisSinceLastPeerFrame()?.let { "${it}ms" } ?: "未收到过"
        var sent = 0
        for ((protocolId, name) in protocols) {
            try {
                sendFireAndForget(Iap2MessageIds.EA_CLOSE_SESSION, eaSessionParams(protocolId, name))
                sent++
            } catch (error: IOException) {
                log("iap2 0xea01 未发出（protocol=$protocolId）：${error.message}")
                break
            }
        }
        log("iap2 tx=0xea01 stopEASession $sent/${protocols.size} 条（$reason；对端上一帧距今 $idle）")
        return sent
    }

    /** CSM 参数形状：`号:值`（1/2 字节按无符号整数）或 `号:长度B`；不展开字符串等内容。 */
    private fun paramShape(body: ByteArray): String =
        Iap2Csm.parseParams(body).joinToString(" ") { param ->
            val value = param.value
            when (value.size) {
                1 -> "${param.id}:${value[0].toInt() and 0xFF}"
                2 -> "${param.id}:${((value[0].toInt() and 0xFF) shl 8) or (value[1].toInt() and 0xFF)}"
                else -> "${param.id}:${value.size}B"
            }
        }

    /** [send] 的发后不管变体：链路不因对端不 ACK 此消息而重传/死亡（见 0x4E0E）。 */
    private fun sendFireAndForget(
        messageId: Int,
        body: ByteArray,
    ) {
        val frame = Iap2Csm.encode(messageId, body)
        val limit = channel.peerMaxControlPayload() ?: (frame.size - 1).coerceAtLeast(1)
        var offset = 0
        while (offset < frame.size) {
            val end = minOf(offset + limit, frame.size)
            if (!channel.sendControl(frame.copyOfRange(offset, end), awaitAck = false)) {
                throw IOException(sendFailureText(messageId))
            }
            offset = end
        }
        log("iap2 tx=0x${messageId.toString(16).padStart(4, '0')}（发后不管）")
    }

    private fun expect(
        messageId: Int,
        deadline: Long,
    ): Iap2Csm.Frame =
        expectOrNull(messageId, deadline)
            ?: throw IOException(
                if (channel.isAlive) {
                    "等待 0x${messageId.toString(16)} 超时"
                } else {
                    "等待 0x${messageId.toString(16)} 时链路结束: ${channel.terminationReason ?: "closed"}"
                },
            )

    private fun checkBootstrapActive() {
        if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("iAP2 bootstrap cancelled")
    }

    /**
     * 同 [expect]，但超时返回 null（用于可选消息）。非预期帧进暂存区供后续消费。
     *
     * 只从 [receivedFrames] 读新帧，**不重读自己刚暂存的帧**：旧实现两者共用一个
     * 队列，非预期帧被塞回后立刻又被本函数取出，形成活锁（见 pendingFrames 注释）。
     * 目标帧若已在暂存区（早到），先从这里取，保证不漏。
     */
    private fun expectOrNull(
        messageId: Int,
        deadlineNanos: Long,
    ): Iap2Csm.Frame? {
        checkBootstrapActive()
        if (!channel.isAlive) return null
        pendingFrames.firstOrNull { it.messageId == messageId }?.let {
            pendingFrames.remove(it)
            return it
        }
        while (true) {
            val remaining = (deadlineNanos - System.nanoTime()) / 1_000_000L
            if (remaining <= 0) return null
            val frame = recvNewFrame(remaining)
            checkBootstrapActive()
            if (frame == null) {
                if (!channel.isAlive) return null
                continue
            }
            if (frame.messageId == messageId) return frame
            log(
                "iap2 rx=0x${frame.messageId.toString(16).padStart(4, '0')} " +
                    "(${Iap2MessageIds.nameOf(frame.messageId)})，非预期，暂存待后续消费",
            )
            deferFrame(frame)
        }
    }

    private fun awaitOptionalHid(deadline: Long) {
        // 声明清单里没有 StartHID 就不等（DiPlay/奥迪实测均不发，旧流程每轮白等 2s）。
        if (accessoryDeclaresSend(Iap2MessageIds.START_HID) == false) {
            log(startHidSkipLine(declaresSend = false))
            return
        }
        // 声明会发（或没有清单可判）才等窗口；超时文案必须区分这两种情形——
        // 声明会发却没到时写「该接收端不发 StartHID」会误导排查（issue #66，
        // 2026-11-15 保时捷 NEW 轮的实测：声明 StartHID=会发，2s 内未到）。
        val hidWindowNanos = minOf(System.nanoTime() + START_HID_WAIT_NANOS, deadline)
        val frame = expectOrNull(Iap2MessageIds.START_HID, hidWindowNanos)
        if (frame == null) {
            log(startHidTimeoutLine(declaresSend = accessoryDeclaresSend(Iap2MessageIds.START_HID)))
            return
        }
        log("iap2 rx=0x6800 start-hid bytes=${frame.body.size}")
        send(
            Iap2MessageIds.DEVICE_HID_REPORT,
            Iap2Csm.u16(0, 0),
            Iap2Csm.param(1, byteArrayOf(0)),
        )
    }

    private fun deferFrame(frame: Iap2Csm.Frame) {
        // A bounded queue must not silently discard a session-start or credential message.
        if (pendingFrames.size >= maxPendingFrames) throw IOException("iAP2 deferred control queue overflow")
        pendingFrames += frame
    }

    /**
     * 通用取帧（MFi 挑战 / HID 等待 / 保活泵）：优先消费暂存的非预期帧
     * （保持到达顺序：暂存 > 新解析），再读新帧。
     */
    private fun recvFrame(timeoutMillis: Long): Iap2Csm.Frame? {
        if (!channel.isAlive || Thread.currentThread().isInterrupted) return null
        pendingFrames.firstOrNull()?.let {
            pendingFrames.removeFirst()
            return it
        }
        return recvNewFrame(timeoutMillis)
    }

    /** 只取新帧（先已解析队列、再读 socket）；绝不返回暂存区的帧。 */

    /**
     * Wait for the exact 0x4300 cumulative ACK while continuing to drain iAP2 control data.
     * ACK-only frames update the link engine without entering this queue; a 0x4301 arriving
     * while the sender waits for the ACK must still be parsed and retained for endpoint handoff.
     */
    private fun awaitAvailabilityAckAndPumpControl(
        receipt: Iap2LinkEngine.ControlReceipt,
        timeoutMillis: Long,
        alreadyReceivedStartSession: Iap2Csm.Frame?,
    ): Iap2Csm.Frame? {
        val deadlineNanos = System.nanoTime() + timeoutMillis.coerceAtLeast(0L) * 1_000_000L
        var initialStartSession = alreadyReceivedStartSession
        if (initialStartSession == null) {
            pendingFrames.firstOrNull { it.messageId == Iap2MessageIds.CARPLAY_START_SESSION }?.let {
                pendingFrames.remove(it)
                initialStartSession = it
            }
        }
        val framePump = Iap2AvailabilityFramePump(initialStartSession, ::deferFrame, log)
        while (channel.isAlive &&
            receipt.state != Iap2LinkEngine.ControlReceipt.State.PEER_ACKED &&
            receipt.state != Iap2LinkEngine.ControlReceipt.State.ENDED
        ) {
            checkBootstrapActive()
            val remainingMillis = (deadlineNanos - System.nanoTime()) / 1_000_000L
            if (remainingMillis <= 0L) break
            val frame = recvNewFrame(minOf(remainingMillis, 100L)) ?: continue
            framePump.accept(frame)
        }
        // The exact ACK can be piggy-backed on the same inbound frame as 0x4301. The link
        // engine processes its ACK header before the session parser sees the control payload;
        // drain the already-arrived control queue briefly so that this valid 0x4301 is not lost
        // to the receipt-state loop condition above.
        if (channel.isAlive && receipt.state == Iap2LinkEngine.ControlReceipt.State.PEER_ACKED) {
            val drainDeadline = System.nanoTime() + 100_000_000L
            while (true) {
                val remainingMillis = (drainDeadline - System.nanoTime()) / 1_000_000L
                if (remainingMillis <= 0L) break
                val frame = recvNewFrame(minOf(remainingMillis, 20L)) ?: break
                framePump.accept(frame)
            }
        }
        return framePump.startSession
    }

    private fun recvNewFrame(timeoutMillis: Long): Iap2Csm.Frame? {
        if (!channel.isAlive || Thread.currentThread().isInterrupted) return null
        receivedFrames.firstOrNull()?.let {
            receivedFrames.removeFirst()
            return it
        }
        if (timeoutMillis <= 0) return null
        val bytes = channel.recvControl(timeoutMillis) ?: return null
        val frames = parser.offer(bytes)
        if (frames.isEmpty()) return null
        frames.forEachIndexed { index, frame -> if (index > 0) receivedFrames += frame }
        return frames.first()
    }

    // ---- 解析 ----

    /** 从 0x5703 解析出的热点凭据（收到后应立即绑 WiFi + 广播 _carplay-ctrl）。 */
    data class WifiConfiguration(
        val ssid: String,
        val passphrase: String,
        val channel: Int,
        val securityType: Int,
        /** 下发这份凭据的 RFCOMM 链路（BtSession 注入）；凭据缓存与 0x4301 端点按同一车机实例取键。 */
        val observation: ReceiverObservation? = null,
    )

    private data class ParsedWifiConfiguration(
        val ssid: String,
        val configuration: WifiConfiguration?,
    )

    /** Strictly parse a complete TLV stream and reject ambiguous duplicate fields we consume. */
    private fun parseStrictParameters(
        body: ByteArray,
        scope: String,
        uniqueIds: Set<Int>,
    ): List<Iap2Csm.Param>? {
        val result = Iap2Csm.parseParamsStrict(body, uniqueParameterIds = uniqueIds)
        val params = result.params
        if (!result.isValid || params == null) {
            val duplicate = result.duplicateParameterId?.let { " id=$it" }.orEmpty()
            log("iap2 rx=$scope malformed TLV reason=${result.error ?: "invalid_parameter_stream"}$duplicate")
            return null
        }
        return params
    }

    private fun parseWifiConfiguration(frame: Iap2Csm.Frame): ParsedWifiConfiguration? {
        val parsed = parseStrictParameters(frame.body, "0x5703", uniqueIds = setOf(1, 2, 3, 4)) ?: return null
        val params = parsed.associateBy { it.id }
        val ssid = params[1]?.value?.asStringOrEmpty() ?: return null
        if (ssid.isBlank()) return null
        val security =
            params[3]
                ?.value
                ?.firstOrNull()
                ?.toInt()
                ?.and(0xFF)
                ?: return ParsedWifiConfiguration(ssid, null)
        val passphrase = params[2]?.value?.asStringOrEmpty() ?: ""
        if (security != 0 && passphrase.isEmpty()) return ParsedWifiConfiguration(ssid, null)
        return ParsedWifiConfiguration(
            ssid,
            WifiConfiguration(
                ssid = ssid,
                passphrase = passphrase,
                securityType = security,
                channel =
                    params[4]
                        ?.value
                        ?.firstOrNull()
                        ?.toInt()
                        ?.and(0xFF) ?: 0,
            ),
        )
    }

    /**
     * 解析 0x4301。AP 信息有两种来源：
     *  - 已通过 0x5703 拿到（旧协议车机）→ 直接用；
     *  - 车机只在 0x4301 的无线组里给（新协议车机，如 BMW iD9）→ 从组内解析。
     *
     * 新协议无线组与 CarPlay Addendum 的 AccessoryWiFiConfigurationInformation 同构
     * （0/1=SSID/密码、2=信道、3=IP、4=安全类型），但个别实现从 1 起编号（本项目 0x5703
     * 解析即 1/2/3/4）——两种都兼容：前两个「非 IP」的 NUL 结尾字符串依次当 SSID/密码，
     * 单字节字段按取值范围归类。原始字节每次都打日志，真车实测后可直接校正。
     */
    private fun parseStartSession(
        frame: Iap2Csm.Frame,
        wifi: WifiConfiguration?,
    ): CarPlayEndpoint? {
        val topLevel = parseStrictParameters(frame.body, "0x4301", uniqueIds = setOf(1, 2, 3, 4, 5)) ?: return null
        if (topLevel.isEmpty()) {
            log("iap2 rx=0x4301 malformed reason=empty_parameter_stream")
            return null
        }
        val params = topLevel.associateBy { it.id }
        val wirelessGroup = params[1]?.value
        val wireless =
            wirelessGroup?.let { group ->
                val parsedGroup =
                    parseStrictParameters(group, "0x4301 wireless group", uniqueIds = setOf(0, 1, 2, 4))
                        ?: return null
                if (parsedGroup.isEmpty()) {
                    log("iap2 rx=0x4301 malformed reason=empty_wireless_group")
                    return null
                }
                parsedGroup
            }
        val addresses =
            wireless
                ?.filter { it.id == 3 }
                ?.mapNotNull { param -> param.value.asStringOrEmpty()?.takeIf { it.isNotEmpty() } }
                .orEmpty()
        log(
            "iap2 0x4301 顶层参数: " +
                params.entries.joinToString(" ") { (id, param) -> "#$id(${param.value.size}B)" },
        )
        if (wireless != null) {
            log(
                "iap2 0x4301 无线组参数（敏感值已省略）: " +
                    wireless.joinToString(" ") { param -> "#${param.id}(${param.value.size}B)" },
            )
        }
        val fromSession = wireless?.let { parseWirelessAp(it) }
        val ap = wifi ?: fromSession?.configuration
        val sessionConfig = fromSession?.configuration
        val knownSsid =
            when {
                wifi != null && wifi.ssid.isNotBlank() -> wifi.ssid
                else -> fromSession?.ssid
            }
        if (wifi == null && fromSession != null) {
            if (sessionConfig != null) {
                log(
                    "iap2 0x4301 自带 AP：SSID 已读取 channel=${sessionConfig.channel} " +
                        "security=${sessionConfig.securityType} " +
                        "psk=${if (sessionConfig.passphrase.isEmpty()) "(空)" else "***"}",
                )
            } else {
                log("iap2 0x4301 无线组只有 SSID，缺少安全类型/密码——按 KNOWN_SSID 交给主控核对")
            }
        }
        return CarPlayEndpoint(
            ssid = knownSsid ?: "",
            passphrase = ap?.passphrase ?: "",
            channel = ap?.channel ?: 0,
            securityType = ap?.securityType ?: 0,
            airPlayPort =
                (params[2]?.value?.asU32() ?: 0)
                    .takeIf(CarPlayEndpointRoutePolicy::validPort) ?: 0,
            deviceIdentifier = params[3]?.value?.asStringOrEmpty(),
            publicKey = params[4]?.value?.asStringOrEmpty(),
            sourceVersion = params[5]?.value?.asStringOrEmpty(),
            ipAddresses = addresses,
            receiverSignals = receiverSignals,
            wifiCredentialSource =
                if (ap != null && ap.ssid.isNotBlank()) {
                    WifiCredentialSource.ACCESSORY
                } else if (knownSsid != null) {
                    WifiCredentialSource.KNOWN_SSID
                } else {
                    WifiCredentialSource.NONE
                },
        )
    }

    /**
     * 从 0x4301 的无线组里解析 AP 信息（新协议车机的唯一凭据来源）。
     *
     * 只取「不像 IP 地址」的 NUL 结尾字符串：第一个当 SSID、第二个当密码；
     * 单字节字段按取值范围归类（信道 1..196、安全类型 0..4），信道优先 id=2、
     * 其次 id=4/id=3 中不是安全类型的那个。解析不出来返回 null（调用方会报错并留日志）。
     */
    private data class ParsedWirelessAp(
        val ssid: String,
        /** 只有安全类型和口令都足够时才非空；否则仍保留 SSID 供主控核对。 */
        val configuration: WifiConfiguration?,
    )

    private fun parseWirelessAp(group: List<Iap2Csm.Param>): ParsedWirelessAp? {
        val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        val strings =
            group
                .sortedBy { it.id }
                .mapNotNull { param -> param.value.asStringOrEmpty() }
                .filter { it.isNotEmpty() && !ipv4.matches(it) && !it.contains(':') }
        val ssid = strings.getOrNull(0)?.takeIf { it.length <= 32 } ?: return null
        val passphrase = strings.getOrNull(1) ?: ""
        val singles = group.filter { it.value.size == 1 }.associate { it.id to (it.value[0].toInt() and 0xFF) }
        val security =
            singles[4]?.takeIf { it in 0..4 }
                ?: singles[3]?.takeIf { it in 0..4 }
                ?: return ParsedWirelessAp(ssid, null)
        if (security != 0 && passphrase.isEmpty()) return ParsedWirelessAp(ssid, null)
        val channel =
            singles[2]?.takeIf { it in 1..196 }
                ?: singles[4]?.takeIf { it in 1..196 && it != security }
                ?: singles[3]?.takeIf { it in 1..196 && it != security }
                ?: 0
        return ParsedWirelessAp(
            ssid,
            WifiConfiguration(ssid = ssid, passphrase = passphrase, channel = channel, securityType = security),
        )
    }

    /**
     * 从 0x1D01 的 ExternalAccessoryProtocol 组件（参数组 10/11/12）解析 EA 协议：
     * 子参数 0 = 协议号（u8）、1 = 协议名。对照 DiPlay 同款构造（u8(0,index)+string(1,name)+u8(2,0)）。
     */
    private fun parseEaProtocols(frame: Iap2Csm.Frame): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        for (groupId in intArrayOf(10, 11, 12)) {
            val value = params[groupId]?.value ?: continue
            val sub = Iap2Csm.parseParams(value).associateBy { it.id }
            val protocolId =
                sub[0]
                    ?.value
                    ?.firstOrNull()
                    ?.toInt()
                    ?.and(0xFF) ?: continue
            val name = sub[1]?.value?.asStringOrEmpty() ?: "?"
            out += protocolId to name
            log("iap2 0x1d01 EA 组件[$groupId] protocol=$protocolId name=$name")
        }
        return out
    }

    private fun logIdentification(frame: Iap2Csm.Frame) {
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        val name = params[0]?.value?.asStringOrEmpty()
        val model = params[1]?.value?.asStringOrEmpty()
        val manufacturer = params[2]?.value?.asStringOrEmpty()
        log("iap2 rx=0x1d01 车机身份 name=$name model=$model manufacturer=$manufacturer")
        // 参 6/7 = 车机声明「它会发送/它可接收」的消息 ID 清单。
        // 参 7（它可接收）直接告诉我们它是否认可 0x4300 —— 真车排查的关键证据。
        val sends = params[6]?.value?.asU16List()
        val receives = params[7]?.value?.asU16List()
        receiverSignals =
            ReceiverProfile.Signals(
                name = name,
                model = model,
                manufacturer = manufacturer,
                firmwareVersion = params[4]?.value?.asStringOrEmpty(),
                sendIds = sends?.toSet(),
                receiveIds = receives?.toSet(),
            )
        if (sends != null) {
            // 后续可选消息（0x6800/0x4301）按此清单判断是否会来，避免固定窗口空等
            accessorySendIds = sends.toSet()
            log("iap2 0x1d01 车机发送清单(${sends.size})=" + sends.joinToString(" ") { "0x%04x".format(it) })
            log(
                "iap2 0x1d01 可选消息声明：StartHID(0x6800)=" +
                    (accessoryDeclaresSend(Iap2MessageIds.START_HID)?.let { if (it) "会发" else "不发" } ?: "未知") +
                    " CarPlayStartSession(0x4301)=" +
                    (accessoryDeclaresSend(Iap2MessageIds.CARPLAY_START_SESSION)?.let { if (it) "会发" else "不发" } ?: "未知"),
            )
        }
        if (receives != null) {
            // 车机能否收 0x5702 决定要不要走旧协议——不接受就必须走 0x4300/0x4301
            // （BMW iD9 的可收清单里没有 0x5702，旧流程因此每轮死等 0x5703 超时）。
            accessoryReceiveIds = receives.toSet()
            receiveListDeclared = true
            log("iap2 0x1d01 车机可收清单(${receives.size})=" + receives.joinToString(" ") { "0x%04x".format(it) })
            // 车机画像（信号收口点）：身份 + 双清单 → era/wifiGen 一行判定，
            // 依据随行——判错时从这里回溯是哪条信号误导（铁律：按能力不按品牌）
            val profile =
                ReceiverProfile.classify(
                    ReceiverProfile.Signals(
                        name = name,
                        model = model,
                        manufacturer = manufacturer,
                        sendIds = sends?.toSet(),
                        receiveIds = receives.toSet(),
                    ),
                )
            wifiGen = profile.wifiGen
            linkGeneration =
                ReceiverProfile.linkGenerationOf(
                    ReceiverProfile.Signals(
                        name = name,
                        model = model,
                        manufacturer = manufacturer,
                        sendIds = sends?.toSet(),
                        receiveIds = receives.toSet(),
                    ),
                )
            log("IAPLINK: 链路代际判定 = $linkGeneration（AirPlay 阶段据此分派 marker 策略）")
            log(ReceiverProfile.describe(profile))
            log(
                "iap2 0x1d01 协议代际：请求 WiFi 配置(0x5702)=" +
                    (
                        accessoryDeclaresReceive(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)?.let {
                            if (it) "可收" else "不收"
                        } ?: "未知"
                    ) +
                    " 回 WiFi 配置(0x5703)=" +
                    (
                        accessoryDeclaresSend(Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION)?.let {
                            if (it) "会发" else "不发"
                        } ?: "未知"
                    ) +
                    " → 本轮" + if (profile.wifiGen == ReceiverProfile.WifiGen.NEW) "不发 0x5702（等 0x4301）" else "发 0x5702（清单不全也发）",
            )
        }
        log("iap2 0x1d01 原始体=" + frame.body.joinToString("") { "%02x".format(it) })
    }

    private fun remainingMillis(deadlineNanos: Long): Long {
        val remaining = (deadlineNanos - System.nanoTime()) / 1_000_000L
        return remaining.coerceIn(0, 60_000L)
    }

    private fun u64Bytes(value: Long): ByteArray =
        ByteArray(8) { index ->
            (value ushr (8 * (7 - index))).toByte()
        }

    /** 设备 UUID：由蓝牙 MAC 确定性派生，跨会话稳定（车机按它标识设备）。 */
    private fun deviceUuid(): String =
        java.util.UUID
            .nameUUIDFromBytes(bluetoothMac.toByteArray())
            .toString()
            .uppercase()

    /**
     * NUL 结尾的 CSM 字符串。**必须去掉全部尾部 NUL，不能只去一个**：
     * Audi MMI 3315 实测把无线组里的地址字段填充到定长（IPv6 后跟 22 个 NUL、
     * IPv4 后跟 4 个），只去一个会得到 `"10.174.189.1\u0000\u0000\u0000\u0000"`。
     * 这种字符串 `contains('.')` 为真、`contains(':')` 为假，能通过所有「是不是
     * IPv4」的判断，但交给 `InetSocketAddress` 就成了
     * `Unable to resolve host "10.174.189.1"`（NUL 在日志里不可见，极难看出）——
     * 2026-10-18 实测：AirPlay 配对靠 mDNS 刷新端点侥幸成功，但视频数据端口与
     * keepAlive 仍用带 NUL 的地址，双双失败，会话 10 秒后被车机拆掉。
     */
    private fun ByteArray.asStringOrEmpty(): String? {
        if (isEmpty() || last() != 0.toByte()) return null
        var end = size
        while (end > 0 && this[end - 1] == 0.toByte()) end--
        return copyOf(end).decodeToString()
    }

    private fun ByteArray.asU32(): Int =
        if (size == 4) {
            ((this[0].toInt() and 0xFF) shl 24) or
                ((this[1].toInt() and 0xFF) shl 16) or
                ((this[2].toInt() and 0xFF) shl 8) or
                (this[3].toInt() and 0xFF)
        } else {
            0
        }

    /** 参 6/7 的消息清单：大端 u16 序列（识别帧里车机声明收/发能力用）。 */
    private fun ByteArray.asU16List(): List<Int>? {
        if (size < 2 || size % 2 != 0) return null
        return (0 until size step 2).map {
            ((this[it].toInt() and 0xFF) shl 8) or (this[it + 1].toInt() and 0xFF)
        }
    }
}

/** 本轮既无 0x5703 也无 0x4301 时的兜底分支（按优先级）。 */
internal enum class CredentiallessFallback {
    /** 已知热点 SSID：合成带 SSID 的不自足端点。 */
    KNOWN_SSID,

    /** 车机声明会发 0x4301：空端点保活，等晚到的 0x4301。 */
    AWAIT_LATE_START_SESSION,

    /** 车机已在 WiFi 上发过 ctrl 邀请：空端点，主控按当前 WiFi 接邀请。 */
    RECEIVER_INVITED,

    /** 有邀请但无法关联当前链路：保持连接，交给用户确认。 */
    AWAIT_USER_CONFIRMATION,

    /** 没有任何线索：拆链。 */
    ABORT,
}

/**
 * 等 StartHID（0x6800）的窗口：xcertplay 会发且订阅后立即到，DiPlay 不发。
 *
 * 提到文件级是为了让文案函数与测试共用同一数值：窗口长度本身就是可测契约
 * （声明会发却未到 vs 没有清单可判，两条路径等的是同一个窗口）。
 */
internal const val START_HID_WAIT_NANOS = 2_000_000_000L

/**
 * 车机 0x1D01 声明**不会**发 StartHID：跳过等待。
 *
 * 与 [startHidTimeoutLine] 分开是这次改动的全部目的——旧实现把两条路径写成
 * 同一句「该接收端不发 StartHID」，于是"声明确实会发但 2s 内没到"这一形态
 * （issue #66，2026-11-15 保时捷 NEW 轮实测）在报告里被误记成"该车机不发"。
 */
internal fun startHidSkipLine(declaresSend: Boolean?): String =
    when (declaresSend) {
        false -> "iap2 车机未声明会发 0x6800 StartHID——跳过 ${START_HID_WAIT_NANOS / 1_000_000_000}s 等待"
        // 没有清单可判（声明未知）时走的是等待分支，不该调用本函数；保留可解释文案。
        else -> "iap2 车机未声明会发 0x6800 StartHID（无可用清单）——跳过 ${START_HID_WAIT_NANOS / 1_000_000_000}s 等待"
    }

/**
 * 等满 StartHID 窗口仍未收到 0x6800 时的文案，必须区分「声明会发」与「无清单可判」。
 *
 * 这两种情形都不中止流程（继续走 WiFi 交换），但归因完全不同：前者是车机声明
 * 与实际行为不一致，后者只是本应用没有依据、按保守策略等了一个窗口。
 */
internal fun startHidTimeoutLine(declaresSend: Boolean?): String =
    when (declaresSend) {
        true ->
            "iap2 0x6800 StartHID 声明会发，但 ${START_HID_WAIT_NANOS / 1_000_000_000}s 内未到——继续" +
                "（车机声明与实际行为不一致；HID 不是本应用建立 CarPlay 会话的前置条件）"
        false -> "iap2 车机未声明会发 0x6800 StartHID——跳过 ${START_HID_WAIT_NANOS / 1_000_000_000}s 等待"
        null ->
            "iap2 0x6800 StartHID 无清单可判，${START_HID_WAIT_NANOS / 1_000_000_000}s 内未收到——继续（保守等待结束）"
    }

internal fun credentiallessFallback(
    knownSsid: String?,
    declaresStartSession: Boolean?,
    receiverInvited: Boolean,
    unverifiedInvitePending: Boolean = false,
): CredentiallessFallback =
    when {
        credentiallessEndpoint(knownSsid) != null -> CredentiallessFallback.KNOWN_SSID
        declaresStartSession == true -> CredentiallessFallback.AWAIT_LATE_START_SESSION
        receiverInvited -> CredentiallessFallback.RECEIVER_INVITED
        unverifiedInvitePending -> CredentiallessFallback.AWAIT_USER_CONFIRMATION
        else -> CredentiallessFallback.ABORT
    }

/**
 * 本轮没拿到任何 AP 凭据时的兜底端点；连 SSID 都不知道就返回 null（调用方报错）。
 *
 * 为什么必须有这条：车机的 ctrl 邀请可能要等 20 秒以上（真 iPhone 实录：入网
 * 21 秒后才 `StartSessionHost`），而 0x4301 甚至可能整轮不来（0x5702 已给了凭据的
 * 车机）。此时拆链等于把车机侧的等待计时清零，下一轮又从 0 开始。只要知道该连哪个
 * 热点，就该让主控按当前网络继续等。
 *
 * `airPlayPort = 0` + 空地址 = 「端点不自足」，主控必然先等 ctrl 邀请再解析
 * mDNS/网关，晚到的 0x4301 仍会热更新端点。
 */
internal fun credentiallessEndpoint(cachedSsid: String?): Iap2SenderSession.CarPlayEndpoint? {
    // SSID 首尾空格可能是真实名称的一部分：只拒绝全空白，不要 trim 后使用。
    val ssid = cachedSsid?.takeIf { it.isNotBlank() } ?: return null
    return Iap2SenderSession.CarPlayEndpoint(
        ssid = ssid,
        passphrase = "",
        channel = 0,
        securityType = 0,
        airPlayPort = 0,
        deviceIdentifier = null,
        publicKey = null,
        sourceVersion = null,
        ipAddresses = emptyList(),
        wifiCredentialSource = WifiCredentialSource.KNOWN_SSID,
    )
}

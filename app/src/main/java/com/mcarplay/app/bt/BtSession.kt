package com.mcarplay.app.bt

import android.content.Context
import com.mcarplay.app.compat.CompatibilityPrefs
import com.mcarplay.app.compat.ReceiverDetectionRuntime
import com.mcarplay.app.compat.ReceiverObservation
import com.mcarplay.app.diagnostics.ConnectionDiagnostics
import com.mcarplay.app.diagnostics.ConnectionMilestone
import com.mcarplay.app.iap2.Iap2SenderSession
import com.mcarplay.app.iap2.ReceiverProfile
import com.mcarplay.app.transport.Iap2LinkChannel
import com.mcarplay.app.util.Bg
import com.mcarplay.app.util.DeviceIdentity
import java.io.IOException

/**
 * BT 控制会话核心流程（Server/Client 共用，此前两份近乎复制）：
 * 构建发送端会话 → Phase 1 交付端点 → 保活泵（阻塞直至链路断开）。
 * socket 封装 / activeChannel 登记 / 生命周期收尾由两条路径各自处理。
 */
internal fun Iap2LinkChannel.runSenderSession(
    context: Context,
    identity: DeviceIdentity.Resolved,
    timeoutMillis: Long,
    log: (String) -> Unit,
    onEndpoint: (Iap2SenderSession.CarPlayEndpoint) -> Unit,
    onWifiCredentials: (Iap2SenderSession.WifiConfiguration) -> Unit,
    onEndpointUpdate: (Iap2SenderSession.CarPlayEndpoint) -> Unit,
    /** 链路断开：同时携带 RFCOMM 观察归属（交接所有权）与对端地址（熔断隔离）。 */
    onLinkClosed: (ReceiverObservation?, String?) -> Unit = { _, _ -> },
    /**
     * Phase 1（拿到端点）之前就失败的轮次：端点没交付，[onLinkClosed] 不会被调用
     * （它的语义是「已交付会话的链路断了」），失败只在这里上报，供主控结束时间线并记账。
     * 参数为失败原因（异常文本，仅写日志，不进对外报告）与对端地址。
     */
    onPreEndpointFailure: (String, String?) -> Unit = { _, _ -> },
    /** 本进程已知的车机热点 SSID（无新凭据时沿用，避免每轮拆链）。 */
    knownCarSsid: () -> String? = { null },
    /** 车机是否已在 WiFi 上发过 ctrl 邀请（无凭据时据此不拆链）。 */
    receiverInvited: (ReceiverObservation?) -> Boolean = { false },
    /** 0x1D01 画像判定的链路代际（CLASSIC_MIB3/EVENT_LINK），Phase 1 完成后回调。 */
    onGeneration: (ReceiverProfile.LinkGeneration) -> Unit = {},
    peerAddress: String? = null,
    observation: ReceiverObservation? = ReceiverDetectionRuntime.observation(peerAddress),
    /** 会话对象建好、开始 bring-up 之前回调；供退役链路时发 0xEA01（见 [retireControlLink]）。 */
    onSession: (Iap2SenderSession) -> Unit = {},
    onObservation: (ReceiverObservation?, Boolean) -> Unit = { _, _ -> },
    unverifiedInvitePending: () -> Boolean = { false },
    isSessionCurrent: () -> Boolean = { true },
) {
    // The default observation can be null if the async private-store load races the first
    // accepted RFCOMM socket. Retry after a bounded wait on this session worker so R51's
    // receiver-scoped E2LB experiment state is available on the first connection when possible.
    val sessionObservation =
        observation ?: ReceiverDetectionRuntime.observationWhenReady(peerAddress).also { resolved ->
            if (resolved == null && !peerAddress.isNullOrBlank()) {
                log("BT: 本轮未取得稳定车机绑定（配置存储未就绪、加载失败或地址不可用）；保留当前连接，但禁用跨轮车机专属实验记忆")
            }
        }
    val originatingLink = java.lang.ref.WeakReference(this)
    val attempt = ConnectionDiagnostics.timeline.snapshot()?.id
    val recordMilestone: (ConnectionMilestone) -> Unit = { milestone ->
        if (attempt != null && isSessionCurrent() && ReceiverDetectionRuntime.isCurrent(sessionObservation)) {
            ConnectionDiagnostics.timeline.milestone(attempt, milestone)
        }
    }
    val session =
        Iap2SenderSession(
            this,
            { line -> log(line) },
            logBluetoothMac(identity, log),
            DeviceIdentity.deviceName(context),
            { wifi ->
                if (ReceiverDetectionRuntime.isCurrent(sessionObservation)) onWifiCredentials(wifi.copy(observation = sessionObservation))
            },
            { update ->
                if (ReceiverDetectionRuntime.isCurrent(sessionObservation)) {
                    onEndpointUpdate(
                        update.copy(observation = sessionObservation, peerAddress = peerAddress, originatingControlLink = originatingLink),
                    )
                }
            },
            knownCarSsid,
            { receiverInvited(sessionObservation) },
            // MFi 挑战长度按车机身份持久化（省掉 20B 静默 6 秒的试探）
            context.applicationContext,
            receiverBinding = sessionObservation?.binding,
            rememberMfi = !ReceiverDetectionRuntime.collecting(sessionObservation),
            onMilestone = recordMilestone,
            unverifiedInvitePending = unverifiedInvitePending,
            experimentalE2lbDualGroup = CompatibilityPrefs.e2lbDualGroup(context),
        )
    onSession(session)
    onObservation(sessionObservation, true)
    var endpointDelivered = false
    var failureReason: String? = null
    try {
        recordMilestone(ConnectionMilestone.RFCOMM_CONNECTED)
        val endpoint = session.run(timeoutMillis)
        onGeneration(session.linkGeneration)
        if (!ReceiverDetectionRuntime.isCurrent(sessionObservation)) return
        session.ensureEndpointHandoffActive()
        endpointDelivered = true
        onEndpoint(endpoint.copy(observation = sessionObservation, peerAddress = peerAddress, originatingControlLink = originatingLink))
        // Phase 2 过渡：保持控制通道存活记录配件消息；AirPlay 配对由 onEndpoint 回调发起
        session.pumpIncomingForever()
    } catch (error: IOException) {
        // 交给调用方的 try 继续打日志/收尾，但先记下原因：下面的 finally 要据此上报。
        failureReason = error.message ?: error.javaClass.simpleName
        throw error
    } finally {
        onObservation(sessionObservation, false)
        if (endpointDelivered && ReceiverDetectionRuntime.isCurrent(sessionObservation)) {
            // 只有交付过端点的链路才可能拥有当前交接；Phase 1 前失败的候选链路
            // 不得取消另一条已经进入入网/配对的健康链路。
            session.linkTerminationReason?.let { log("SESSION 链路终止原因: $it") }
            onLinkClosed(sessionObservation, peerAddress)
        } else {
            // Phase 1 之前就结束（协商超时/车机拆链/识别失败）：onLinkClosed 不会触发，
            // 这里补一次上报，否则主控既不会结束本轮时间线，也不会把连续失败计入熔断
            // （bug #66：退化 0x1d01 + 协商重启的保时捷形态）。
            // 与 onLinkClosed 一样要求本链路仍是当前轮次，避免旧链路收尾误伤新一轮。
            val reason = failureReason ?: session.linkTerminationReason ?: "ended before endpoint"
            if (ReceiverDetectionRuntime.isCurrent(sessionObservation)) {
                onPreEndpointFailure(reason, peerAddress)
            }
        }
    }
}

/** 退役链路时，0xEA01 交给 socket 后到关闭 RFCOMM 之间的冲刷宽限。 */
internal const val EA_STOP_FLUSH_MILLIS = 200L

/**
 * 退役一条 BT iAP2 控制链路。
 *
 * [eaStopReason] 非空、且 [session] 本轮开过 EA 会话时，在后台线程先发 `0xEA01`，
 * 留 [EA_STOP_FLUSH_MILLIS] 让帧离开本机蓝牙栈，再执行 [closeLink]；
 * 其余情况与原来一样在调用线程立即 [closeLink]。
 * 写 socket 可能阻塞，所以发送不放在调用线程（用户断开可能在主线程收尾）。
 */
internal fun retireControlLink(
    session: Iap2SenderSession?,
    eaStopReason: String?,
    closeLink: () -> Unit,
) {
    if (eaStopReason == null || session == null || !session.hasEaSessionsToStop()) {
        closeLink()
        return
    }
    Bg.run("iap2-ea-stop") {
        try {
            if (session.stopEaSessions(eaStopReason) > 0) Thread.sleep(EA_STOP_FLUSH_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            closeLink()
        }
    }
}

/** 记录本轮 iAP2 实际发送的蓝牙地址及其来源。 */
private fun logBluetoothMac(
    identity: DeviceIdentity.Resolved,
    log: (String) -> Unit,
): String {
    val mac = identity.mac
    if (mac == DeviceIdentity.PLACEHOLDER_MAC) {
        log(
            "BT: ⚠ 未能解析真实蓝牙 MAC（仍是占位值）——车机会校验 0x4300 的传输标识，" +
                "占位值可能导致它不下发 0x4301。请启动 Shizuku 或在「本机蓝牙地址」中手动填写",
        )
    } else {
        log("BT: 本机蓝牙 MAC=$mac 来源=${DeviceIdentity.sourceLabel(identity.source)}（0x4300/0x4E0E 与 ctrl 广播 TXT id 同源）")
    }
    return mac
}

from pathlib import Path
import sys


def replace_once(source: str, old: str, new: str, label: str) -> str:
    count = source.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected one source anchor, found {count}")
    return source.replace(old, new, 1)


root = Path(sys.argv[1]).resolve()
kit = Path(__file__).resolve().parent
main = root / "app/src/main/java/com/mcarplay/app/session"
test = root / "app/src/test/java/com/mcarplay/app/session"
for name, target in (("AttemptEndCoordinator.kt", main), ("AttemptEndCoordinatorTest.kt", test)):
    output = target / name
    if output.exists():
        raise SystemExit(f"Unexpected existing source: {output}")
    output.write_bytes((kit / name).read_bytes())

controller = root / "app/src/main/java/com/mcarplay/app/SessionController.kt"
source = controller.read_text(encoding="utf-8")
source = replace_once(
    source,
    "import com.mcarplay.app.session.AttemptScope\n",
    "import com.mcarplay.app.session.AttemptEndCoordinator\n"
    "import com.mcarplay.app.session.AttemptEndReason\n"
    "import com.mcarplay.app.session.AttemptEndStep\n"
    "import com.mcarplay.app.session.AttemptScope\n",
    "attempt end imports",
)
source = replace_once(
    source,
    "            retireSession(closeClient = false, preserveScreenSocket = true)\n",
    "            endAttempt(\n"
    "                reason = AttemptEndReason.TERMINAL,\n"
    "                closeClient = false,\n"
    "                preserveScreenSocket = true,\n"
    "            )\n",
    "terminal disconnect cleanup entry",
)

start = source.index("    /** 会话结束/新周期开始前彻底退役上一代会话")
end = source.index("\n    fun stopProjectionAudio", start)
old_block = source[start:end]
if "fun retireSession(" not in old_block or "stopFormalCarLife()" not in old_block:
    raise SystemExit("retireSession block does not match the reviewed baseline")
new_block = r'''    /** Execute the one ordered attempt cleanup list for round reset, receiver end or terminal stop. */
    private fun endAttempt(
        reason: AttemptEndReason,
        closeClient: Boolean = true,
        preserveScreenSocket: Boolean = false,
        sender: VideoSender? = null,
        client: AirPlayClient? = null,
        carLife: CarLifeSession? = null,
        diagnosticAttempt: String? = null,
        peerAddress: String? = null,
    ) {
        var retiringSender = sender
        AttemptEndCoordinator.execute(reason) { step ->
            when (step) {
                AttemptEndStep.BEGIN_ORDERLY_STOP -> {
                    currentClient?.beginOrderlyStop()
                    true
                }
                AttemptEndStep.CLEAR_SCREEN_STREAM_RECOVERY -> {
                    screenStreamRecovery = null
                    true
                }
                AttemptEndStep.STOP_AUTO_PLAY_WATCH -> {
                    stopAutoPlayWatch()
                    true
                }
                AttemptEndStep.DETACH_VIDEO_SENDER -> {
                    retiringSender = videoSender
                    videoSender = null
                    true
                }
                AttemptEndStep.STOP_OR_QUIESCE_VIDEO_SENDER -> {
                    if (preserveScreenSocket) {
                        retiringSender?.quiesceForOrderlyStop()
                    } else {
                        retiringSender?.stop()
                    }
                    true
                }
                AttemptEndStep.RELEASE_ROUND_SCREEN_RESOURCES -> {
                    sessionEnvironment.releaseRoundScreenResources(retiringSender) { appContext }
                    true
                }
                AttemptEndStep.RESTORE_PHONE_SCREEN -> {
                    restorePhoneScreen(sleepIfCarSide = false)
                    true
                }
                AttemptEndStep.STOP_AUDIO_SENDER -> {
                    audioSender?.stop()
                    audioSender = null
                    true
                }
                AttemptEndStep.STOP_NATIVE_AUDIO_BRIDGE -> {
                    nativeAudioBridge?.stop()
                    nativeAudioBridge = null
                    true
                }
                AttemptEndStep.CLEAR_AUDIO_SESSION_STATE -> {
                    currentSharedSecret = null
                    currentAudioHost = null
                    true
                }
                AttemptEndStep.STOP_FORMAL_CARLIFE -> {
                    stopFormalCarLife()
                    true
                }
                AttemptEndStep.CANCEL_CLIENT -> {
                    currentClient?.cancelled = true
                    true
                }
                AttemptEndStep.CLOSE_CLIENT_IF_REQUESTED -> {
                    if (closeClient) currentClient?.close()
                    true
                }
                AttemptEndStep.CLEAR_CURRENT_CLIENT -> {
                    currentClient = null
                    true
                }
                AttemptEndStep.DEACTIVATE_BLUETOOTH_GATE -> {
                    btSessionGate.sessionActive = false
                    true
                }
                AttemptEndStep.RELEASE_SENDER_WIFI_LOCK -> {
                    streamingWifiLock.release(sender)
                    true
                }
                AttemptEndStep.CHECK_CURRENT_SENDER -> videoSender === sender
                AttemptEndStep.LOG_INTERACTION_STATS -> {
                    appendLog(
                        "SESSION: 本轮车机交互统计 forceKeyFrame=$forceKeyFrameCount requestUI=$requestUiCount " +
                            "触摸报文=$touchLogCount 媒体键释放=$consumerReleaseCount",
                    )
                    true
                }
                AttemptEndStep.RESET_ENVIRONMENT_SAMPLE -> {
                    lastEnvironmentSampleAt = 0L
                    true
                }
                AttemptEndStep.RECORD_VIDEO_ENDED -> {
                    connectionDiagnostics.timeline.videoEnded(requireNotNull(diagnosticAttempt))
                    true
                }
                AttemptEndStep.MARK_RECEIVER_MEDIA_ENDED -> {
                    ReceiverDetectionRuntime.mediaEnded(requireNotNull(client).currentEndpoint.observation)
                    true
                }
                AttemptEndStep.STOP_CALLBACK_CARLIFE -> {
                    carLife?.let {
                        it.stop()
                        releaseCarLifeSession(it)
                    }
                    true
                }
                AttemptEndStep.CLEAR_CARLIFE_OUTPUT_IF_OWNED -> {
                    if (carLifeOutput?.sender === sender) carLifeOutput = null
                    true
                }
                AttemptEndStep.STOP_SCREEN_MONITOR -> {
                    appContext?.let(screenLockMonitor::stop)
                    true
                }
                AttemptEndStep.LOG_SESSION_ENDED -> {
                    appendLog(">>> CarPlay 会话结束（推流终止）——恢复蓝牙探测")
                    true
                }
                AttemptEndStep.ARM_BLUETOOTH_AFTER_SESSION_END -> {
                    bluetoothClient?.armAfterSessionEnd()
                    true
                }
                AttemptEndStep.DEACTIVATE_DIMMER -> {
                    screenDimmer.setSessionActive(false)
                    true
                }
                AttemptEndStep.RESTORE_PHONE_SCREEN_FOR_RECEIVER_END -> {
                    restorePhoneScreen(sleepIfCarSide = true)
                    true
                }
                AttemptEndStep.CLEANUP_SHELL_FALLBACK_NETWORK -> {
                    cleanupShellFallbackNetwork()
                    true
                }
                AttemptEndStep.ATTRIBUTE_AUDIO_TEARDOWN -> {
                    attributeAudioTeardown()
                    true
                }
                AttemptEndStep.RECORD_AUTO_RECONNECT_OUTCOME -> {
                    if (recordAutoReconnectOutcome(
                            requireNotNull(diagnosticAttempt),
                            DiagnosticCode.VIDEO_CLOSED,
                            peerAddress,
                        )
                    ) {
                        appContext?.let { disconnect(it, DiagnosticCode.VIDEO_CLOSED) }
                    }
                    true
                }
                AttemptEndStep.DETACH_BLUETOOTH ->
                    error("Bluetooth detach belongs to terminal ConnectionSession teardown")
            }
        }
    }

    /** Retire the previous attempt before another endpoint/pairing round starts. */
    fun retireSession(
        closeClient: Boolean = true,
        preserveScreenSocket: Boolean = false,
    ) {
        endAttempt(
            reason = AttemptEndReason.ROUND_RESET,
            closeClient = closeClient,
            preserveScreenSocket = preserveScreenSocket,
        )
    }
'''
source = source[:start] + new_block + source[end:]

start = source.index("                                                onEnded = onVideoEnded@{")
end_marker = "                                                },\n                                            )"
end = source.index(end_marker, start)
old_end = source[start:end + len("                                                }")]
if "attributeAudioTeardown()" not in old_end or "cleanupShellFallbackNetwork()" not in old_end:
    raise SystemExit("VideoSender.onEnded block does not match the reviewed baseline")
new_end = r'''                                                onEnded = onVideoEnded@{
                                                    endAttempt(
                                                        reason = AttemptEndReason.RECEIVER_ENDED,
                                                        sender = sender,
                                                        client = client,
                                                        carLife = carLife,
                                                        diagnosticAttempt = diagnosticAttempt,
                                                        peerAddress = peerAddress,
                                                    )
                                                }'''
source = source[:start] + new_end + source[end + len("                                                }"):]
controller.write_text(source, encoding="utf-8")

architecture = root / "docs/ARCHITECTURE-REFACTOR.md"
doc = architecture.read_text(encoding="utf-8")
old_status = (
    "状态：**Phase 0 的代码护栏已完成；Phase 1a 已形成 R58.5.5 行为保持候选（接口与适配层已加入，待 CI 验证）；"
    "Phase 1b/1c 及后续阶段尚未开始。基线实车报告仍待采集。** 2026-11-10 对照代码复查后修订过一次，"
    "改动见文末「修订记录」。本文仍是分阶段实施方案：未完成的阶段不得标记为已验收。"
)
new_status = (
    "状态：**Phase 0 护栏已完成；Phase 1a/1b 的 T0 Android CI 与 OTA 演练已通过；"
    "Phase 1c 收尾合一候选正在验证；Phase 2 及以后尚未开始。基线实车报告与 T1/T2 车辆回归仍待采集。** "
    "2026-11-10 对照代码复查后修订过一次，改动见文末「修订记录」。本文按阶段实施，未完成阶段不得标记为已验收。"
)
doc = replace_once(doc, old_status, new_status, "architecture status")
doc = replace_once(
    doc,
    "T0 Android CI 通过前仍视为候选。",
    "R58.5.5 T0 Android CI/OTA 已通过；T1/T2 实车验收仍待完成。",
    "Phase 1a validation note",
)
marker = "## 1. 背景与目标\n"
phase_notes = (
    "> **R58.5.6 Phase 1b（2026-11-29）**：SessionEnvironment 已把诊断、BT 会话门闸、暗幕、屏幕监测、"
    "发送 Wi-Fi 锁与物理屏电源接入生产转发端口；保留既有单例与资源所有者。轮次屏幕资源仍按「释放旧 sender 锁 → 停监测 → 关闭暗幕」顺序。"
    "Android CI 46212572796 与同提交 OTA 演练 46212572808 均通过；T1/T2 实车验收未完成。\n\n"
    "> **R58.5.7 Phase 1c 候选（2026-11-29）**：AttemptEndCoordinator 将 ROUND_RESET、RECEIVER_ENDED、TERMINAL 三条路径的"
    "Attempt 资源收尾步骤集中为一份有序清单。终态仍保留 TEARDOWN 后关闭 socket 的时机；车机拆流仍不停止 AudioSender、不关闭 AirPlayClient；"
    "ROUND_RESET 不 detach BT。T0 Android CI/OTA 验证通过前仍视为候选。\n\n"
)
doc = replace_once(doc, marker, phase_notes + marker, "Phase 1b/1c architecture notes")
architecture.write_text(doc, encoding="utf-8")
print("R58.5.7 Phase 1c unified attempt-end plans applied")

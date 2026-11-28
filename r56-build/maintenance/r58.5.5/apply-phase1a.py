from pathlib import Path
import sys


def replace_once(source: str, old: str, new: str, label: str) -> str:
    count = source.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected one source anchor, found {count}")
    return source.replace(old, new, 1)


root = Path(sys.argv[1]).resolve()
controller = root / "app/src/main/java/com/mcarplay/app/SessionController.kt"
source = controller.read_text()

source = replace_once(
    source,
    "import com.mcarplay.app.service.StreamingWifiLock\n",
    "import com.mcarplay.app.service.StreamingWifiLock\n"
    "import com.mcarplay.app.session.AttemptScope\n"
    "import com.mcarplay.app.session.LegacyAttemptScope\n"
    "import com.mcarplay.app.session.LegacySessionUiPort\n"
    "import com.mcarplay.app.session.SessionLog\n"
    "import com.mcarplay.app.session.SessionUiPort\n",
    "session imports",
)

source = replace_once(
    source,
    r"""    private val logLock = Any()
    private val logBuilder = StringBuilder()
    private val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** 当前挂屏 Activity 的渲染回调（收到**本条新增日志行**，含时间戳前缀）；Activity onDestroy 时清空。 */
    @Volatile
    var logListener: ((String) -> Unit)? = null

    /** Controls UI buffering/rendering only; bounded private file diagnostics remain enabled. */
    @Volatile
    var logEnabled: Boolean = true
""",
    r"""    private val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val sessionLog =
        SessionLog(
            timestamp = { timestamp.format(Date()) },
            logcat = { android.util.Log.i("CarPlaySender", it) },
            persist = { clean -> appContext?.let { DebugFileLog.append(it, clean) } },
        )

    /** 当前挂屏 Activity 的渲染回调（收到**本条新增日志行**，含时间戳前缀）；Activity onDestroy 时清空。 */
    var logListener: ((String) -> Unit)?
        get() = sessionLog.listener
        set(value) {
            sessionLog.listener = value
        }

    /** Controls UI buffering/rendering only; bounded private file diagnostics remain enabled. */
    var logEnabled: Boolean
        get() = sessionLog.enabled
        set(value) {
            sessionLog.enabled = value
        }
""",
    "SessionLog fields",
)

source = replace_once(
    source,
    r"""        // NUL 会写进日志文件：文本编辑器/文件管理器打不开（Read 工具也会判为二进制），
        // 用户反馈日志时等于白导。0x4301 的定长地址字段曾原样打印出多个 NUL
        // （2026-10-18 实测 216 个），这里替换成可见占位符——顺带让「字符串里有脏字节」
        // 在日志上直接可见，而不是隐形成 InetSocketAddress 的解析失败。
        val clean = if (message.indexOf('\u0000') >= 0) message.replace("\u0000", "␀") else message
        android.util.Log.i("CarPlaySender", clean)
        appContext?.let {
            DebugFileLog
                .append(it, clean)
        }
        if (!logEnabled) return
        val line =
            synchronized(logLock) {
                val stamped = '[' + timestamp.format(Date()) + "] " + clean + '\n'
                logBuilder.append(stamped)
                if (logBuilder.length > 40_000) logBuilder.delete(0, logBuilder.length - 20_000)
                stamped
            }
        // 增量行直送 UI：此前每行 toString 整个缓冲再 setText 全文，
        // 高频日志（触摸/帧）下是 UI 线程与 GC 的双重放大器
        logListener?.invoke(line)
    }

    fun logText(): String = synchronized(logLock) { logBuilder.toString() }
""",
    r"""        sessionLog.append(message)
    }

    fun logText(): String = sessionLog.text()
""",
    "appendLog body",
)

source = replace_once(
    source,
    """    fun clearLog() {
        synchronized(logLock) { logBuilder.setLength(0) }
    }
""",
    """    fun clearLog() {
        sessionLog.clear()
    }
""",
    "clearLog body",
)

source = replace_once(
    source,
    """    @Volatile
    var phaseHint: String? = null
""",
    """    private val sessionUiPort: SessionUiPort = LegacySessionUiPort()

    var phaseHint: String?
        get() = sessionUiPort.phaseHint
        set(value) {
            sessionUiPort.phaseHint = value
        }
""",
    "phaseHint port",
)

source = replace_once(
    source,
    """    /** 挂屏 UI 钩子：SSID 变化时通知当前 Activity 回填输入框（可空）。 */
    @Volatile
    var ssidSink: ((String) -> Unit)? = null

    /** 挂屏 UI 钩子：重要连接提示（WiFi 未开启/热点加入限制等）弹给用户看。 */
    @Volatile
    var uiHintSink: ((String) -> Unit)? = null
""",
    """    /** 挂屏 UI 钩子：SSID 变化时通知当前 Activity 回填输入框（可空）。 */
    var ssidSink: ((String) -> Unit)?
        get() = sessionUiPort.ssidSink
        set(value) {
            sessionUiPort.ssidSink = value
        }

    /** 挂屏 UI 钩子：重要连接提示（WiFi 未开启/热点加入限制等）弹给用户看。 */
    var uiHintSink: ((String) -> Unit)?
        get() = sessionUiPort.uiHintSink
        set(value) {
            sessionUiPort.uiHintSink = value
        }
""",
    "UI sink ports",
)

source = replace_once(
    source,
    """    @Volatile
    var dialogSink: ((DialogSpec, onChoice: (Boolean?) -> Unit) -> Unit)? = null
""",
    """    var dialogSink: ((DialogSpec, onChoice: (Boolean?) -> Unit) -> Unit)?
        get() = sessionUiPort.dialogSink
        set(value) {
            sessionUiPort.dialogSink = value
        }
""",
    "dialog port",
)

source = replace_once(
    source,
    """        fun wasCancelled(): Boolean = connectCancelled || !ownsConnection()
""",
    "",
    "legacy wasCancelled",
)

source = replace_once(
    source,
    """        fun handoffCancelled(): Boolean = wasCancelled() || !handoffOwnership.owns(endpoint.observation)
""",
    "",
    "legacy handoffCancelled",
)

source = replace_once(
    source,
    """        val diagnosticAttempt = ConnectionDiagnostics.receiverAttempt()
""",
    """        val diagnosticAttempt = ConnectionDiagnostics.receiverAttempt()
        val attemptScope: AttemptScope =
            LegacyAttemptScope(
                id = diagnosticAttempt,
                observation = endpoint.observation,
                legacyCancelled = { connectCancelled || bluetoothIdentityAtStart !== identity },
                observationIsCurrent = ReceiverDetectionRuntime::isCurrent,
            )
        fun wasCancelled(): Boolean = !attemptScope.isActive
        fun handoffCancelled(): Boolean = wasCancelled() || !handoffOwnership.owns(endpoint.observation)
""",
    "AttemptScope adapter",
)

controller.write_text(source)

architecture = root / "docs/ARCHITECTURE-REFACTOR.md"
doc = architecture.read_text()
old_status = (
    "状态：**Phase 0 的代码护栏已在 `refactor/session-phase0-guardrails` 完成（只加测试与工具，不改生产代码）；基线实车报告待采集；\\n"
    "Phase 1 起尚未开始。** 2026-11-10 对照代码复查后修订过一次，改动见文末「修订记录」。本文仍是讨论稿：第 9 节的问题确认后再定稿、拆 PR。"
)
new_status = (
    "状态：**Phase 0 的代码护栏已完成；Phase 1a 已形成 R58.5.5 行为保持候选（接口与适配层已加入，待 CI 验证）；"
    "Phase 1b/1c 及后续阶段尚未开始。基线实车报告仍待采集。** 2026-11-10 对照代码复查后修订过一次，"
    "改动见文末「修订记录」。本文仍是分阶段实施方案：未完成的阶段不得标记为已验收。"
)
doc = replace_once(doc, old_status, new_status, "architecture status")
marker = "## 1. 背景与目标\n"
tick = chr(96)
note = (
    f"> **R58.5.5 Phase 1a 候选（2026-11-28）**：新增 {tick}AttemptScope{tick} / {tick}LegacyAttemptScope{tick}，"
    f"在端点流程中先通过接口读取既有 {tick}connectCancelled{tick} 与 {tick}ReceiverObservation{tick} 所有权；新增 "
    f"{tick}SessionUiPort{tick} 作为 Activity 可替换回调边界；将有界日志缓冲、NUL 清理、logcat/私有文件写入及"
    f"增量 UI 行派发收进 {tick}SessionLog{tick}。门面属性名和同步语义保持不变，不改变协议顺序、时序常量或日志文本。"
    "T0 Android CI 通过前仍视为候选。\n\n"
)
doc = replace_once(doc, marker, note + marker, "architecture Phase 1a note")
architecture.write_text(doc)

print("R58.5.5 Phase 1a source adapters applied")

from pathlib import Path
import sys


root = Path(sys.argv[1]).resolve()
kit = Path(__file__).resolve().parent
main = root / "app/src/main/java/com/mcarplay/app/session"
test = root / "app/src/test/java/com/mcarplay/app/session"
for name, target in (("SessionEnvironment.kt", main), ("SessionEnvironmentTest.kt", test)):
    output = target / name
    if output.exists():
        raise SystemExit(f"Unexpected existing source: {output}")
    output.write_bytes((kit / name).read_bytes())

controller = main.parent / "SessionController.kt"
source = controller.read_text(encoding="utf-8")


def replace_once(old, new):
    global source
    if source.count(old) != 1:
        raise SystemExit(f"Expected one source anchor: {old[:100]}")
    source = source.replace(old, new, 1)


for name, package, alias in (
    ("ConnectionDiagnostics", "diagnostics", "connectionDiagnostics"),
    ("BtSessionGate", "bt", "btSessionGate"),
    ("ScreenDimmer", "ui", "screenDimmer"),
    ("ScreenLockMonitor", "service", "screenLockMonitor"),
    ("StreamingWifiLock", "service", "streamingWifiLock"),
):
    replace_once(f"import com.mcarplay.app.{package}.{name}\n", "")
    source = source.replace(f"{name}.", f"{alias}.").replace(f"{name}::", f"{alias}::")

replace_once("import com.mcarplay.app.session.SessionLog\n", "import com.mcarplay.app.session.ProductionSessionEnvironment\n"
             "import com.mcarplay.app.session.SessionEnvironment\n"
             "import com.mcarplay.app.session.SessionLog\n")
replace_once("import com.mcarplay.app.session.SessionUiPort\n", "import com.mcarplay.app.session.SessionUiPort\n"
             "import com.mcarplay.app.session.releaseRoundScreenResources\n")
replace_once("object SessionController {\n", """object SessionController {
    private val sessionEnvironment: SessionEnvironment = ProductionSessionEnvironment
    private val connectionDiagnostics get() = sessionEnvironment.diagnostics
    private val btSessionGate get() = sessionEnvironment.bluetoothGate
    private val screenDimmer get() = sessionEnvironment.dimmer
    private val screenLockMonitor get() = sessionEnvironment.screenMonitor
    private val streamingWifiLock get() = sessionEnvironment.streamingLock

""")
source = source.replace("CarInputClient.setPhysicalScreenPower(", "sessionEnvironment.setPhysicalScreenPower(")
# Keep the old order: sender quiesce/stop, lock release, monitor stop, dimmer deactivation, physical screen restore.
replace_once("""        retiringSender?.let { streamingWifiLock.release(it) }
        appContext?.let(screenLockMonitor::stop)
        // 暗幕/常亮随会话收掉（本方法在每轮配对起步也会执行，新一轮推流起来后会重新置位）
        screenDimmer.setSessionActive(false)
""", """        // 暗幕/常亮随会话收掉（本方法在每轮配对起步也会执行，新一轮推流起来后会重新置位）
        sessionEnvironment.releaseRoundScreenResources(retiringSender) { appContext }
""")
controller.write_text(source, encoding="utf-8")
print("Applied Phase 1b environment ports; existing protocol and teardown ordering retained")

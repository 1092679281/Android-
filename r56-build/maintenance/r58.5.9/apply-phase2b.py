from pathlib import Path
import sys


root = Path(sys.argv[1]).resolve()
kit = Path(__file__).resolve().parent
source_path = root / "app/src/main/java/com/mcarplay/app/SessionController.kt"
source = source_path.read_text(encoding="utf-8")


def remove_between(text: str, start_marker: str, end_marker: str, label: str) -> str:
    if text.count(start_marker) != 1 or text.count(end_marker) != 1:
        raise SystemExit(f"Expected exactly one {label} boundary")
    start = text.index(start_marker)
    end = text.index(end_marker, start)
    if end <= start:
        raise SystemExit(f"Invalid {label} boundary order")
    return text[:start] + text[end:]


source = remove_between(
    source,
    "    /**\n     * 等车机 ctrl 邀请（",
    "    // ---- 以下方法体自 MainActivity 原样迁入",
    "awaitCtrlInvite",
)
source = remove_between(
    source,
    "    /**\n     * 端点补全：优先吸收 mDNS",
    "    /**\n     * Phase 1 之后车机补发 0x4301",
    "resolveEndpointHost/mergeBrowserEndpoint",
)
source = remove_between(
    source,
    "    /**\n     * 配对循环的端点刷新器",
    "    /**\n     * 初始 SETUP（带重连重试）",
    "enrichEndpointFromBrowser/txtValue/preferEndpoint",
)

replacements = {
    "resolveEndpointHost(endpoint, source, allowGatewayFallback = !strictE2lb)":
        "endpointResolver.resolveEndpointHost(endpoint, source, allowGatewayFallback = !strictE2lb, waitMillis = ENDPOINT_RESOLVE_WAIT_MS)",
    "enrichEndpointFromBrowser(current, source)":
        "endpointResolver.enrichEndpointFromBrowser(current, source)",
    "mergeBrowserEndpoint(effectiveEndpoint, info, source, effectiveEndpoint.airPlayPort <= 0)":
        "endpointResolver.mergeBrowserEndpoint(effectiveEndpoint, info.toEndpointBrowserInfo(), source, effectiveEndpoint.airPlayPort <= 0)",
}
for old, new in replacements.items():
    if source.count(old) != 1:
        raise SystemExit(f"Expected exactly one call site for {old}")
    source = source.replace(old, new, 1)

if source.count("preferEndpoint(") != 5:
    raise SystemExit(f"Expected five preferEndpoint call sites, found {source.count('preferEndpoint(')}")
source = source.replace("preferEndpoint(", "endpointResolver.preferEndpoint(")
if "import com.mcarplay.app.net.CtrlInviteGate" in source or "CtrlInviteGate.decide(" in source:
    raise SystemExit("CtrlInviteGate decision logic must move out of SessionController")

source = source.replace(
    "import com.mcarplay.app.net.EndpointHosts\n",
    "import com.mcarplay.app.net.EndpointHosts\nimport com.mcarplay.app.net.EndpointBrowserInfo\nimport com.mcarplay.app.net.EndpointResolver\n",
    1,
)
source = source.replace("import com.mcarplay.app.net.CtrlInviteGate\n", "", 1)

property_anchor = "    private var endpointBrowser: CarPlayServiceBrowser? = null\n"
if source.count(property_anchor) != 1:
    raise SystemExit("Expected endpointBrowser property anchor")
property = """    private var endpointBrowser: CarPlayServiceBrowser? = null

    /** Endpoint resolution is isolated from the session facade; callbacks keep ownership in the facade. */
    private val endpointResolver by lazy {
        EndpointResolver(
            awaitEndpoint = { timeoutMillis ->
                endpointBrowser?.awaitEndpoint(timeoutMillis)?.toEndpointBrowserInfo()
            },
            gatewayCandidates = { wifiConnector?.gatewayCandidates().orEmpty() },
            onResolve = { phaseHint = t(R.string.sc_mdns) },
            log = ::appendLog,
            nowMillis = SystemClock::uptimeMillis,
            sleep = { Thread.sleep(it) },
        )
    }

    private fun android.net.nsd.NsdServiceInfo.toEndpointBrowserInfo(): EndpointBrowserInfo =
        EndpointBrowserInfo(
            hostAddress = host?.hostAddress,
            port = port,
            attributes = attributes,
        )
"""
source = source.replace(property_anchor, property, 1)

wrapper_anchor = "    // ---- 以下方法体自 MainActivity 原样迁入（会话逻辑不依赖 Activity）----\n"
if source.count(wrapper_anchor) != 1:
    raise SystemExit("Expected ctrl invite adapter insertion anchor")
wrapper = """    /** Bind the invite wait to the advertiser and verified evidence owned by this connection facade. */
    private fun awaitCtrlInvite(
        ssid: String,
        timeoutMillis: Long,
        observation: ReceiverObservation?,
        cancelled: () -> Boolean,
    ): Boolean {
        val advertiser = ctrlAdvertiser
        return endpointResolver.awaitCtrlInvite(
            ssid = ssid,
            timeoutMillis = timeoutMillis,
            observation = observation,
            cancelled = cancelled,
            inviteCount = { advertiser?.inviteCount ?: 0 },
            lastInviteAtMillis = {
                if (receiverHasInvited(observation)) ctrlInviteEvidence.get()?.receivedAtMillis ?: 0L else 0L
            },
            mdnsEndpointFound = { endpointBrowser?.awaitEndpoint(0) != null },
            advertisedAtMillis = { advertiser?.advertisedAtMillis ?: 0L },
            reannounce = { targetSsid ->
                ctrlAdvertiser?.ensureForNetwork(targetSsid, force = true, network = wifiConnector?.currentNetwork)
            },
        )
    }

"""
source = source.replace(wrapper_anchor, wrapper + wrapper_anchor, 1)

for method in ("mergeBrowserEndpoint", "enrichEndpointFromBrowser", "resolveEndpointHost"):
    without_adapter_calls = source.replace("endpointResolver." + method + "(", "")
    if method + "(" in without_adapter_calls:
        raise SystemExit("An old " + method + " helper call remains")
if "txtValue(" in source:
    raise SystemExit("An old TXT helper call remains")
if source.count("endpointResolver.preferEndpoint(") != 5:
    raise SystemExit("Late endpoint merge call sites were not all routed through EndpointResolver")
if source.count("endpointResolver.awaitCtrlInvite(") != 1:
    raise SystemExit("Ctrl invite wait was not routed through EndpointResolver")

source_path.write_text(source, encoding="utf-8")

main_dir = root / "app/src/main/java/com/mcarplay/app/net"
test_dir = root / "app/src/test/java/com/mcarplay/app/net"
main_dir.mkdir(parents=True, exist_ok=True)
test_dir.mkdir(parents=True, exist_ok=True)
for name, target in (
    ("EndpointResolver.kt", main_dir),
    ("EndpointResolverTest.kt", test_dir),
):
    output = target / name
    if output.exists():
        raise SystemExit(f"Unexpected pre-existing file: {output}")
    output.write_bytes((kit / name).read_bytes())

print("Applied Phase 2b EndpointResolver extraction; invite wait, mDNS merge, refresh and endpoint priority moved")

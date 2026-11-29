from pathlib import Path
import sys
import textwrap


root = Path(sys.argv[1]).resolve()
kit = Path(__file__).resolve().parent
source_path = root / "app/src/main/java/com/mcarplay/app/SessionController.kt"
source = source_path.read_text(encoding="utf-8")

start_marker = (
    "                            val mediaKeyEdges = HashMap<String, MediaKeyEdge>()\n"
    "                            client.connectEventChannel(sessionKey, setup) onEvent@{ command ->"
)
end_marker = """                                }
                            }
                            // 像 iPhone 一样请车机关蓝牙"""
if source.count(start_marker) != 1:
    raise SystemExit("Expected exactly one event-channel callback anchor")
start = source.index(start_marker)
end = source.index(end_marker, start) + len("""                                }
                            }""")
old = source[start:end]


def extract_case(name: str, next_name: str | None) -> str:
    marker = f'                                    "{name}" -> {{\n'
    if old.count(marker) != 1:
        raise SystemExit(f"Expected exactly one {name} case")
    body_start = old.index(marker) + len(marker)
    if next_name is None:
        boundary = "\n                                    }\n\n                                    else ->\n"
    else:
        boundary = f'\n                                    }}\n\n                                    "{next_name}" -> {{'
    body_end = old.index(boundary, body_start)
    return textwrap.dedent(old[body_start:body_end]).rstrip()


cases = {
    "onHidSendReport": extract_case("hidSendReport", "iAPSendMessage"),
    "onIapSendMessage": extract_case("iAPSendMessage", "forceKeyFrame"),
    "onForceKeyFrame": extract_case("forceKeyFrame", "changeModes"),
    "onChangeModes": extract_case("changeModes", "requestUI"),
    "onRequestUi": extract_case("requestUI", None),
}
unknown_marker = "                                    else ->\n"
if old.count(unknown_marker) != 1:
    raise SystemExit("Expected exactly one unknown-command branch")
unknown_start = old.index(unknown_marker) + len(unknown_marker)
unknown_end = old.index("\n                                }\n                            }", unknown_start)
cases["onUnknown"] = textwrap.dedent(old[unknown_start:unknown_end]).rstrip()

if "if (currentClient !== client || wasCancelled()) return@onEvent" not in old:
    raise SystemExit("Expected current-client/cancel guard")

handler_lambdas = []
for method, body in cases.items():
    handler_lambdas.append(
        f"                                    {method} = {{ command ->\n"
        + textwrap.indent(body, " " * 40)
        + "\n                                    },"
    )

replacement = (
    "                            val mediaKeyEdges = HashMap<String, MediaKeyEdge>()\n"
    "                            val eventCommandRouter =\n"
    "                                EventCommandRouter(\n"
    "                                    isCurrentAttempt = { currentClient === client && !wasCancelled() },\n"
    + "\n".join(handler_lambdas)
    + "\n                                )\n"
    "                            client.connectEventChannel(sessionKey, setup, eventCommandRouter::route)"
)
source = source[:start] + replacement + source[end:]
import_anchor = "import com.mcarplay.app.session.AttemptScope\n"
if source.count(import_anchor) != 1:
    raise SystemExit("Expected session import anchor")
source = source.replace(import_anchor, import_anchor + "import com.mcarplay.app.session.EventCommandRouter\n", 1)
source_path.write_text(source, encoding="utf-8")

main_dir = root / "app/src/main/java/com/mcarplay/app/session"
test_dir = root / "app/src/test/java/com/mcarplay/app/session"
main_dir.mkdir(parents=True, exist_ok=True)
test_dir.mkdir(parents=True, exist_ok=True)
for name, target in (
    ("EventCommandRouter.kt", main_dir),
    ("EventCommandRouterTest.kt", test_dir),
):
    output = target / name
    if output.exists():
        raise SystemExit(f"Unexpected pre-existing file: {output}")
    output.write_bytes((kit / name).read_bytes())

print("Applied Phase 2a EventCommandRouter; five command handlers and stale-attempt guard extracted")

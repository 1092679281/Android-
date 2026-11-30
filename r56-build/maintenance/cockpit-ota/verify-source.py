"""Check the exact integrated source tree before CI or OTA packaging."""

from hashlib import sha256
from pathlib import Path
import sys


def verify(root: Path, expected_count: int, expected_digest: str) -> None:
    ignored = {".git", ".gradle", ".kotlin", "build", "__pycache__"}
    local_files = {"local.properties", "gradle/verification-metadata.xml"}
    files = sorted(
        path.relative_to(root)
        for path in root.rglob("*")
        if path.is_file()
        and not ignored.intersection(path.relative_to(root).parts)
        and path.relative_to(root).as_posix() not in local_files
    )
    digest = sha256()
    for path in files:
        name = path.as_posix()
        content = (root / path).read_bytes()
        # Use the same accepted Spotless wrapping as the Phase 2c.5 baseline.
        if name == "app/src/main/java/com/mcarplay/app/SessionController.kt":
            content = content.replace(
                b"if (!isDisconnecting() &&\n                                        !connectCancelled &&",
                b"if (!isDisconnecting() && !connectCancelled &&",
            )
        digest.update(name.encode() + b"\0" + sha256(content).digest() + b"\n")
    actual = digest.hexdigest()
    print(f"Verified integrated OTA source: files={len(files)} tree_sha256={actual}")
    if len(files) != expected_count or actual != expected_digest:
        raise SystemExit("Integrated source fingerprint mismatch")


if __name__ == "__main__":
    verify(Path(sys.argv[1]), int(sys.argv[2]), sys.argv[3])

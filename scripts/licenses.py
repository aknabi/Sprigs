"""Reproduce the offline credits and detect changes to reviewed release inputs."""
import argparse
import hashlib
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "relay/ui/legal/credits.txt"
REVIEW = ROOT / "LICENSES/reviewed-inputs.sha256"
SECTIONS = [
    ("Sprigs", "NOTICE"),
    ("Components", "LICENSES/third-party/components.txt"),
    ("Upstream notice for OpenID Connect", "LICENSES/third-party/CoreOS-NOTICE.txt"),
    ("Go SQLite", "LICENSES/third-party/Go-SQLite.txt"),
    ("Foundation engine", "LICENSES/third-party/Foundation.txt"),
    ("Kotlin", "LICENSES/third-party/Kotlin-NOTICE.txt"),
    ("Apache License 2.0", "LICENSE"),
    ("Go and golang.org/x", "LICENSES/third-party/Go-BSD.txt"),
    ("Go patent grant", "LICENSES/third-party/Go-PATENTS.txt"),
    ("go-jose JSON", "LICENSES/third-party/Go-JOSE-JSON.txt"),
    ("Administrator console dependencies", "LICENSES/third-party/Go-Admin.txt"),
    ("Browser QR codes", "LICENSES/third-party/Browser-QR.txt"),
    ("DM Sans", "relay/ui/fonts/dm-sans-OFL.txt"),
    ("Newsreader", "relay/ui/fonts/newsreader-OFL.txt"),
    ("Documentation and artwork", "LICENSES/CC-BY-4.0.txt"),
    ("Android dependency graph, default build", "LICENSES/android-runtime.txt"),
    ("Protocol Buffers", "LICENSES/third-party/Protobuf-LICENSE.txt"),
    ("Container trust data", "LICENSES/third-party/MPL-2.0.txt"),
]


def credits():
    parts = []
    for label, src in SECTIONS:
        content = (ROOT / src).read_text(encoding="utf-8").strip()
        parts.append(f"{label}\n{'-' * len(label)}\n\n{content}")
    return "\n".join(line.rstrip() for line in "\n\n\n".join(parts).splitlines()) + "\n"


def review_errors():
    # Keep the review independent of the output generator. A different lockfile,
    # font, or upstream notice needs an explicit provenance review.
    inputs = [
        "engine/Cargo.lock", "engine/Cargo.toml", "relay/go.mod", "relay/go.sum", "iosApp/Package.swift", "package-lock.json",
        "package.json", "gradle/wrapper/*", "gradlew", "gradlew.bat",
        "web/fonts/*", "relay/ui/fonts/*", "relay/ui/vendor/*", "LICENSE", "LICENSES/CC-BY-4.0.txt",
        "LICENSES/third-party/*", "LICENSES/android-*",
    ]
    reviewed = {}
    if REVIEW.is_file():
        for line in REVIEW.read_text().splitlines():
            sha, file = line.split("  ", 1)
            reviewed[file] = sha
    candidates = {p.relative_to(ROOT).as_posix() for pattern in inputs for p in ROOT.glob(pattern)}
    for path in sorted(candidates | set(reviewed)):
        file = ROOT / path
        if not file.is_file():
            yield f"Removed input requires review: {path}"
            continue
        actual = hashlib.sha256(file.read_bytes()).hexdigest()
        if reviewed.get(path) != actual:
            yield f"{actual}  {path}"
    lock = json.loads((ROOT / "package-lock.json").read_text())
    for name, info in lock["packages"].items():
        if info.get("license") not in {"Apache-2.0", "MIT"}:
            yield f"Review npm license for {name}"
    for path in (ROOT / "relay/ui/fonts").iterdir():
        if path.read_bytes() != (ROOT / "web/fonts" / path.name).read_bytes():
            yield f"Inconsistent font distribution: {path.name}"
        if path.read_bytes() != (ROOT / "docs/papers/assets" / path.name).read_bytes():
            yield f"Inconsistent white paper font distribution: {path.name}"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="refresh credits after review")
    args = parser.parse_args()
    errors = list(review_errors())
    if errors:
        sys.exit("Review upstream terms and update LICENSES/reviewed-inputs.sha256 manually.\n"
                 + "\n".join(errors))
    expected = credits().encode("utf-8")
    if args.write:
        OUT.parent.mkdir(parents=True, exist_ok=True)
        OUT.write_bytes(expected)
    site = ROOT / "docs/papers/assets/credits.txt"
    if args.write:
        site.write_bytes(expected)
    if not OUT.exists() or OUT.read_bytes() != expected or not site.is_file() or site.read_bytes() != expected:
        sys.exit("Stale offline credits. Run python3 scripts/licenses.py --write")
    print("Reviewed dependency inputs and offline credits match.")


if __name__ == "__main__":
    main()

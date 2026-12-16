"""Fail if an active Rust target pulls a package absent from the reviewed notices."""
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
notices = (root / "LICENSES/third-party/Foundation.txt").read_text()
builds = (
    "x86_64-unknown-linux-gnu", "wasm32-unknown-unknown",
    "aarch64-linux-android", "x86_64-linux-android",
    "aarch64-apple-ios", "aarch64-apple-ios-sim", "aarch64-apple-darwin",
)
active = set()
for target in builds:
    tree = subprocess.check_output([
        "cargo", "tree", "--locked", "--target", target, "--prefix", "none",
        "--format", "{p}", "--edges", "normal,build",
    ], cwd=root / "engine", text=True)
    for line in tree.splitlines():
        name, version, *_ = line.split()
        if name != "sprigs-engine":
            active.add(f"{name} {version.removeprefix('v')}")
reviewed = {" ".join(line.split()[:2]) for line in notices.splitlines() if "    " in line}
missing = active - reviewed
if missing:
    raise SystemExit("Review licenses for " + ", ".join(sorted(missing)))
print(f"{len(active)} Rust dependencies across {len(builds)} targets have inventory entries.")

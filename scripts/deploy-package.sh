#!/usr/bin/env bash
# Build the deployable x86-64 ZIP without publishing an image or any credentials.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/deployment
mkdir -p "$dest" build/legal
image=$(docker compose -f deploy/compose.yaml config --images)
[[ -n $image && $image != *$'\n'* ]] || { echo "Expected one relay image." >&2; exit 1; }
case ${1:-} in
  '') bash scripts/relay-package.sh ;;
  --built) python3 scripts/licenses.py ;; # The current checkout was just built by relay-package.sh
  *) echo "Use deploy-package.sh [--built]" >&2; exit 2 ;;
esac
docker tag local-messaging-relay:alpha "$image"
docker save "$image" | gzip -n >"$dest/relay.tar.gz"
(cd "$dest" && sha256sum relay.tar.gz >relay.sha256)
# Match the published CA bundle in scripts/relay-package.sh. Never install
# these historical source files as a system trust store.
sourcefile=build/legal/debian-ca.tar.xz
if [[ ! -s $sourcefile ]]; then
    curl -fsSL --proto '=https' -o "$sourcefile" \
      'https://deb.debian.org/debian/pool/main/c/ca-certificates/ca-certificates_20250419+deb13u1.tar.xz'
fi
echo "1b2e3d0b90cfc62ac8033d64e18ea4649fbb2a01c937c9ac9d36e762da6b9446  $sourcefile" | sha256sum -c -
python3 - <<'PY'
from pathlib import Path
import tarfile
import zipfile

dest = Path("build/deployment")
archive = dest / "Sprigs-Deploy.zip"
prefix = "Sprigs-Deploy/"
with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED) as z:
    # Explicit list. Never archive a working deployment directory.
    for name in ("sprigs", "droplet", "install-ubuntu.sh", "compose.yaml", "compose.https.yaml",
                 "schedule-backups", "backup.py", "cloud-init.yaml", ".gitignore", "integrations/.gitkeep"):
        z.write(Path("deploy") / name, prefix + name)
    z.write("scripts/relay-backup.py", prefix + "relay-backup.py")
    z.write("docs/Deployment.pdf", prefix + "Start here.pdf")
    z.write("docs/Approval.pdf", prefix + "Approve a device.pdf")
    z.write("docs/WebPush.pdf", prefix + "Browser notifications.pdf")
    z.write("docs/Administration.pdf", prefix + "iPhone and passkeys.pdf")
    z.writestr(prefix+"docs/ADMINISTRATION.md", Path("docs/ADMINISTRATION.md").read_text().replace("../deploy/DEPLOY.md", "../DEPLOY.md"))
    guide = Path("deploy/DEPLOY.md").read_text().replace("](../", "](")
    z.writestr(prefix+"DEPLOY.md", guide)
    for name in ("relay.tar.gz", "relay.sha256"):
        z.write(dest / name, prefix + name)
    for name in ("NOTICE", "LICENSE", "LICENSING.md", "docs/FOUNDATION.md", "protocol/FOUNDATION.md", "protocol/events.proto", "docs/DEPENDENCIES.md", "docs/RESILIENCE.md",
                 "docs/PUSH.md", "docs/WEB-PUSH.md", "docs/screens/web-alerts.png", "docs/screens/phone-inbox.png", "protocol/FEDERATION.md", "protocol/DIRECTORY.md", "protocol/MANAGED.md",
                 "relay/OPERATIONS.md", "relay/ui/legal/credits.txt", "docs/screens/deploy-domain.png",
                 "docs/screens/admin-connect.png", "docs/screens/admin-create.png", "docs/screens/admin-team.png",
                 "docs/screens/admin-login.png", "docs/screens/admin-overview.png",
                 "docs/screens/relay-overview.png", "docs/screens/relay-phone.png", "docs/screens/relay-isolation.png",
                 "docs/APPROVAL.md", "docs/screens/approval-request.png", "docs/screens/approval-review.png",
                 "docs/screens/deploy-access.png", "docs/screens/deploy-review.png"):
        if name.endswith(".md"):
            z.writestr(prefix + name, Path(name).read_text().replace("../deploy/DEPLOY.md", "../DEPLOY.md"))
        else:
            z.write(name, prefix + name)
    for path in [*Path("LICENSES").rglob("*"), *Path("relay/ui/fonts").glob("*-OFL.txt")]:
        if path.is_file():
            z.write(path, prefix + str(path))
    if Path("relay/ui/engine/sprigs_engine_bg.wasm").is_file():
        import hashlib, os, tomllib
        source = Path(os.environ.get("CARGO_HOME", Path.home()/".cargo")) / "registry/cache"
        for package in tomllib.loads(Path("engine/Cargo.lock").read_text())["package"]:
            if package["name"].startswith("hpke-rs"):
                filename = package["name"] + "-" + package["version"] + ".crate"
                archive_path = next(source.glob("*/" + filename))
                assert hashlib.sha256(archive_path.read_bytes()).hexdigest() == package["checksum"]
                z.write(archive_path, prefix+"sources/hpke/"+filename)
    with tarfile.open("build/legal/debian-ca.tar.xz") as source:
        for name in ("certdata.txt", "nssckbi.h"):
            z.writestr(prefix + "sources/mozilla/" + name, source.extractfile("ca-certificates/mozilla/" + name).read())
with zipfile.ZipFile(archive) as check:
    assert check.testzip() is None
print(archive)
PY

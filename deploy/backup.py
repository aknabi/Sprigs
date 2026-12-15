"""One-writer encrypted backups of the Compose volume, including its operator key."""
import datetime
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tarfile
import tempfile

tool = Path("relay-backup.py")
if not tool.exists():
    tool = Path("../scripts/relay-backup.py")
key = Path(os.environ.get("SPRIGS_BACKUP_KEY", "backup.key")).absolute()
archive_dir = Path(os.environ.get("SPRIGS_BACKUPS", "backups")).resolve()
compose = ["docker", "compose", "-f", "compose.yaml"]
mode_file = Path(".mode")
if mode_file.exists() and mode_file.read_text().strip() == "https":
    compose += ["-f", "compose.https.yaml"]


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def output(*args):
    return subprocess.check_output(args, text=True).strip()


def crypt(action, archive, state=None):
    command = [sys.executable, str(tool), action, "--archive", str(archive), "--key", str(key)]
    if state:
        command += ["--data", str(state)]
    run(*command)


def backup(folder, daily):
    if output(*compose, "exec", "-T", "relay", "/relay", "probe") != "running":
        sys.exit("Finish setup before backing up.")
    if not key.exists():
        if daily or any(archive_dir.glob("*.gpg")):
            sys.exit("Restore the missing backup key before continuing.")
        with key.open("x") as f:
            f.write(secrets.token_hex(32) + "\n")
        print("Save a private off-host copy of", key, "separately from your archives.")
    archive_dir.mkdir(mode=0o700, parents=True, exist_ok=True)
    label = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    archive = archive_dir / ("sprigs-" + label + ".gpg")
    folder.mkdir()
    run(*compose, "stop", "relay")
    try:
        run(*compose, "cp", "relay:/data/.", str(folder))
    finally:
        run(*compose, "start", "relay")
    crypt("create", archive, folder)
    crypt("verify", archive)
    if daily:
        # Keep the latest seven verified scheduled copies, plus manual backups.
        scheduled = archive.with_name("daily-" + archive.name)
        archive.rename(scheduled)
        for old in sorted(archive_dir.glob("daily-sprigs-????????T??????Z.gpg"))[:-7]:
            old.unlink()


def restore(folder, archive):
    # Require a fresh Compose project. Never merge with an existing volume.
    crypt("restore", archive, folder)
    deployment = json.loads((folder / "members.json").read_bytes())["installation"]
    operator = (folder / "operator").read_bytes().strip()
    if hashlib.sha256(operator).hexdigest() != deployment["ownerDigest"]:
        sys.exit("The archive does not contain the matching operator file.")
    mode = "https" if deployment["domain"] else "local"
    if mode_file.exists() and mode_file.read_text().strip() != mode:
        sys.exit("Use a fresh deployment directory for this archive.")
    config = json.loads(output(*compose, "config", "--format", "json"))
    volume = config["volumes"]["data"]["name"]
    if volume in output("docker", "volume", "ls", "--format", "{{.Name}}").splitlines():
        sys.exit("Refusing to overwrite an existing data volume. Use a fresh project or host.")
    if output(*compose, "ps", "-aq"):
        sys.exit("Restore requires an unused Compose project.")
    mode_file.write_text(mode + "\n")
    if mode == "https" and "compose.https.yaml" not in compose:
        compose.extend(["-f", "compose.https.yaml"])
    run(*compose, "create", "relay")
    container = output(*compose, "ps", "-aq", "relay")
    def owner(info):
        info.uid = info.gid = 65532
        info.uname = info.gname = ""
        return info
    with tempfile.TemporaryFile() as tar:
        with tarfile.open(fileobj=tar, mode="w") as data:
            for entry in folder.iterdir():
                data.add(entry, arcname=entry.name, filter=owner)
        tar.seek(0)
        run("docker", "cp", "-a", "-", container + ":/data", stdin=tar)
    print("Restored offline. Check integration files and revocations, then run bash sprigs start.")


if __name__ == "__main__":
    os.umask(0o077)
    # Keep temporary copies on disk with the deployment on small hosts.
    os.environ.setdefault("TMPDIR", str(Path.cwd()))
    if not shutil.which("gpg") or not tool.is_file():
        sys.exit("Install GnuPG and check that relay-backup.py is present.")
    try:
        with tempfile.TemporaryDirectory() as tmp:
            state = Path(tmp) / "data"
            if sys.argv[1:] in (["backup"], ["backup", "--daily"]):
                backup(state, "--daily" in sys.argv)
            elif len(sys.argv) == 3 and sys.argv[1] == "restore":
                restore(state, Path(sys.argv[2]))
            elif len(sys.argv) == 3 and sys.argv[1] == "verify":
                crypt("verify", Path(sys.argv[2]))
            else:
                sys.exit("Use backup, verify ARCHIVE or restore ARCHIVE.")
    except (OSError, KeyError, ValueError, subprocess.CalledProcessError) as err:
        sys.exit(str(err))

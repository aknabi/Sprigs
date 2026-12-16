#!/usr/bin/env python3
"""Offline Droplet rehearsal. Stub both network commands, even when doctl is installed."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
address = "192.0.2.43"
payload = {"sprigs", "compose.yaml", "compose.https.yaml", "install-ubuntu.sh",
           "backup.py", "relay-backup.py", "schedule-backups", "relay.tar.gz", "relay.sha256"}

with tempfile.TemporaryDirectory() as work:
    base = Path(work)
    remote = base / "remote"
    remote.mkdir()
    record = base / "log"
    for name in ("droplet", "cloud-init.yaml", "sprigs", "compose.yaml", "compose.https.yaml",
                 "install-ubuntu.sh", "backup.py", "schedule-backups"):
        shutil.copy(root / "deploy" / name, base)
    shutil.copy(root / "scripts" / "relay-backup.py", base)
    image = b"example image"
    (base / "relay.tar.gz").write_bytes(image)
    (base / "relay.sha256").write_text(hashlib.sha256(image).hexdigest()+"  relay.tar.gz\n")
    (base / "backup.key").write_text("never upload this")
    (base / ".mode").write_text("local")
    (base / "integrations").mkdir()
    (base / "integrations/node.key").write_text("never upload this either")

    def stub(name, script):
        path = base / name
        path.write_text('#!/bin/bash\nset -eu\necho "' + name + ' $*" >>"$LOG"\n' + script)
        path.chmod(0o700)

    stub("doctl", 'echo ' + address)
    stub("ssh", """
case "$*" in
    *"tar --no-same-owner"*) tar xf - -C "$REMOTE";;
    *"cloud-init status --wait"*) true;;
    *"bash sprigs token"*) true;;
    *) exit 5;;
esac
""")
    # Use a private PATH so a missing stub can never contact a real provider.
    for name in ("bash", "dirname", "tar", "sha256sum"):
        (base / name).symlink_to(shutil.which(name))
    env = {"PATH": str(base), "LOG": str(record), "REMOTE": str(remote), "LC_ALL": "C"}

    def run(*args, answer="", success=True):
        record.write_text("")
        result = subprocess.run(["bash", "droplet", *args], input=answer, cwd=base,
                                env=env, text=True, capture_output=True)
        assert (result.returncode == 0) == success, result
        return record.read_text()

    for invalid in ("192.0.2.256", "-oProxyCommand=bad", "dev.example.org", ""):
        assert not run("connect", invalid, success=False)
    create = ["create", "cedar", "nyc3", "1234"]
    assert not run(*create, answer="no\n", success=False)
    calls = run(*create, answer="CREATE\n")
    assert calls.count("doctl compute droplet create cedar") == 1
    assert "--image ubuntu-24-04-x64 --size s-1vcpu-1gb" in calls
    assert "--ssh-keys 1234 --user-data-file cloud-init.yaml" in calls
    assert "cloud-init status --wait" in calls and "StrictHostKeyChecking=no" not in calls
    assert {f.name for f in remote.iterdir()} == payload
    assert "doctl" not in run(address)
    stage = run("prepare", address)
    assert "install-ubuntu.sh prepare" in stage and "bash sprigs token" not in stage
    (base / "relay.tar.gz").write_bytes(b"bad")
    assert not run(*create, answer="CREATE\n", success=False)
    tunnel = run("connect", address)
    assert "root@" + address in tunnel and "-L 127.0.0.1:8791:127.0.0.1:8791" in tunnel
    assert "ExitOnForwardFailure=yes" in tunnel and tunnel.count("ssh ") == 1
    assert "doctl" not in tunnel and "tar " not in tunnel
    # Rehearse package installation, image loading and mode selection in a sandbox.
    stub("systemctl", "true")
    stub("apt-get", "true")
    stub("docker", """
case "$*" in
    "compose version") exit 1;;
    *"config --images") echo sprigs-relay:test-release;;
    "version --format "*) echo amd64;;
    *"/relay probe") echo setup;;
esac
""")
    (base / "mkdir").symlink_to(shutil.which("mkdir"))
    (base / "cat").symlink_to(shutil.which("cat"))
    install = (remote / "install-ubuntu.sh").read_text().replace("cd /opt/sprigs", 'cd "$REMOTE"')
    record.write_text("")
    def bootstrap(mode="install"):
        return subprocess.run(["bash", "-c", install, "installer", mode], cwd=remote, env=env, text=True, capture_output=True)
    staged = bootstrap("prepare")
    assert staged.returncode == 0 and not (remote / ".mode").exists(), staged
    assert "up -d" not in record.read_text()
    record.write_text("")
    result = bootstrap()
    assert result.returncode == 0, result
    assert (remote / ".mode").read_text().strip() == "https"
    commands = record.read_text()
    assert "apt-get install -y docker.io docker-compose-v2" in commands
    assert "docker load -i relay.tar.gz" in commands and "-f compose.https.yaml up -d" in commands
    (remote / "relay.tar.gz").write_bytes(b"bad")
    record.write_text("")
    assert "docker image inspect sprigs-relay:test-release" in commands
    assert bootstrap().returncode != 0
    assert all(line.endswith("config --images") for line in record.read_text().splitlines())
    print("PASS offline Droplet simulation, purchase gate, upload allowlist, SSH tunnel, installer and checksum refusal")

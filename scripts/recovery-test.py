#!/usr/bin/env python3
"""Exercise offline backup and a fresh restart with an isolated, temporary relay."""
import contextlib
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request

tool = Path(__file__).with_name("relay-backup.py")
binary = os.environ["TEST_RELAY"]
secret = secrets.token_hex(32)
os.umask(0o077)


@contextlib.contextmanager
def service(folder):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        host = "127.0.0.1:" + str(sock.getsockname()[1])
    process = subprocess.Popen([binary, "-managed", "-listen", host, "-data", str(folder)],
                               env={"RELAY_ADMIN": secret})
    def command(action):
        request = urllib.request.Request("http://" + host + "/v3/admin",
                  data=json.dumps({"action": action}).encode(),
                  headers={"Content-Type": "application/json", "Authorization": "Bearer " + secret})
        with urllib.request.urlopen(request, timeout=1) as response:
            return json.load(response)
    try:
        for _ in range(60):
            if process.poll() is not None:
                raise RuntimeError("relay stopped")
            try:
                command("status")
                break
            except OSError:
                time.sleep(0.05)
        yield command
    finally:
        process.terminate()
        process.wait(timeout=5)


def drill(root):
    data, target, key, archive = [root / name for name in ("live", "restored", "backup.key", "data.gpg")]
    key.write_text(secrets.token_hex(32))

    def run(action, folder=None, expected=True):
        args = [sys.executable, str(tool), action, "--archive", str(archive), "--key", str(key)]
        if folder:
            args.extend(["--data", str(folder)])
        result = subprocess.run(args, capture_output=True)
        if (result.returncode == 0) != expected:
            raise RuntimeError(action, result.stderr.decode())

    with service(data) as command:
        issued = command("invite")
        run("create", data, False)
        assert not archive.exists()
    registry = data / "members.json"
    original_registry = registry.read_bytes()
    for users in ({}, {"x": {"role": "viewer"}}, {"x": {"role": "owner", "recovery": "broken"}}):
        invalid = json.loads(original_registry)
        invalid["console"] = {"users": users}
        registry.write_text(json.dumps(invalid))
        run("create", data, False)
        assert not archive.exists()
    registry.write_bytes(original_registry)
    media = data / "attachments" / ("a" * 64)
    media.parent.mkdir(exist_ok=True)
    media.write_bytes(os.urandom(128))
    old = int(time.time()) - 600
    os.utime(media, (old, old))
    run("create", data)
    run("create", data, False)
    run("verify")
    run("restore", target)
    run("restore", target, False)
    copy = target / media.relative_to(data)
    assert copy.read_bytes() == media.read_bytes() and int(copy.stat().st_mtime) == old
    with service(target) as command:
        assert issued["id"] in command("status")["registry"]["invitations"]
    original = archive.read_bytes()
    assert issued["id"].encode() not in original
    archive.write_bytes(original[:-16])
    run("restore", root / "bad", False)
    assert not (root / "bad").exists()
    archive.write_bytes(original)
    key.write_text(secrets.token_hex(32))
    run("verify", expected=False)
    print("PASS exclusive backup, verify, restored service and invitation, preserved TTL, wrong key and truncation")


with tempfile.TemporaryDirectory() as scratch:
    drill(Path(scratch))

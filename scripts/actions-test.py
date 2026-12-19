"""Offline checks for the one-time setup and sender. No real GitHub or SSH calls."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
revision = "a" * 40


def run(script, *args, success=True, **extra):
    result = subprocess.run(["bash", str(root / script), *args], env={**env, **extra},
                            stdin=subprocess.DEVNULL, capture_output=True)
    assert (result.returncode == 0) == success, (script, result.stderr.decode())
    assert key.encode() not in result.stdout + result.stderr


with tempfile.TemporaryDirectory() as tmp:
    base = Path(tmp)
    env = dict(os.environ, PATH=tmp + os.pathsep + os.environ["PATH"], STUB=tmp,
               GITHUB_REF="refs/heads/main", GITHUB_SHA=revision,
               GITHUB_REPOSITORY="aknabi/Sprigs", GH_TOKEN="test-only", TMPDIR=tmp)
    subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(base / "fixture")], check=True)
    key = (base / "fixture").read_text()
    for name, body in {
        "gh": r"""
echo "$*" >>"$STUB/calls"
case "$*" in
  'auth status '*) ;;
  *'.permissions.admin'*) echo true ;;
  *'environments --jq '*) ;;
  *'-X PUT '*) grep -q '"custom_branch_policies":true' ;;
  *'production --jq '*) echo true ;;
  *'-X POST '*) touch "$STUB/policy" ;;
  *'deployment-branch-policies --jq '*) test ! -f "$STUB/policy" || echo branch:main ;;
  'variable set '*) ;;
  'secret set '*) grep -qE 'PRIVATE KEY|ssh-ed25519' ;;
  'workflow run check.yml --ref main '*) ;;
  *'git/ref/heads/main '*) echo "${TIP:-$GITHUB_SHA}" ;;
  *) exit 99 ;;
esac
""",
        "ssh": r"""
[[ "$*" == *StrictHostKeyChecking=yes* ]]
case "${!#}" in
  *ssh_host_ed25519_key.pub*) cat "$STUB/fixture.pub" ;;
  *authorized_keys*) tar -tf - >"$STUB/installed" ;;
  check) echo ready ;;
  deploy\ *)
    [[ "$*" == *HostKeyAlgorithms=ssh-ed25519* ]]
    echo "${!#}" >"$STUB/command"
    cat >"$STUB/payload" ;;
  *) exit 99 ;;
esac
""",
    }.items():
        tool = base / name
        tool.write_text("#!/usr/bin/env bash\nset -eu\n" + body)
        tool.chmod(0o700)

    run("deploy/enable-actions", "192.0.2.10")
    assert set((base / "installed").read_text().splitlines()) == {"key.pub", "Dockerfile.binary", "receive"}
    calls = (base / "calls").read_text()
    assert calls.count("--env production") == 2
    assert calls.index("name=main") < calls.index("secret set") < calls.index("--body true") < calls.index("workflow run")
    print("PASS main-only setup, public-key-only transfer and gated first run")

    release = base / "release"
    release.mkdir()
    files = {"relay": b"sample relay", "credits.txt": b"sample credits"}
    hashes = []
    for name, data in files.items():
        (release / name).write_bytes(data)
        hashes.append(hashlib.sha256(data).hexdigest())
    (release / "release.sha256").write_text("".join(f"{h}  {n}\n" for h, n in zip(hashes, files)))
    env.update(SPRIGS_KEY=key, SPRIGS_HOST_KEY=(base / "fixture.pub").read_text())
    run("deploy/actions/send", str(release), GITHUB_REF="refs/heads/other", success=False)
    run("deploy/actions/send", str(release), TIP="b" * 40)
    assert not (base / "payload").exists()
    run("deploy/actions/send", str(release))
    assert (base / "payload").read_bytes() == b"".join(files.values())
    assert (base / "command").read_text().split() == ["deploy", revision, "12", *hashes]
    (base / "payload").unlink()
    (release / "relay").write_bytes(b"modified")
    run("deploy/actions/send", str(release), success=False)
    assert not (base / "payload").exists()
    print("PASS stale and off-branch refusal, matching upload and corrupt artifact rejection")

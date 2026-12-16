#!/usr/bin/env python3
"""Offline managed-relay backup. Use private directories and a separate random key file."""
import argparse
import getpass
import hashlib
import hmac
import fcntl
import json
import os
import re
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tarfile
import tempfile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def validate_registry(folder):
    document = json.loads((folder / "members.json").read_bytes())
    require(isinstance(document, dict) and all(isinstance(document.get(key), dict)
                for key in ("policy", "devices", "invitations")), "Invalid managed registry")
    if "console" not in document:
        return None  # The legacy token registry has no owner recovery codes.
    directory = document["console"]
    users = directory.get("users") if isinstance(directory, dict) else None
    require(isinstance(users, dict), "Invalid administrator directory")
    owners = []
    for user in users.values():
        require(isinstance(user, dict), "Invalid administrator")
        if user.get("role") != "owner":
            continue
        digest = user.get("recovery")
        require(isinstance(digest, str) and re.fullmatch("[0-9a-f]{64}", digest),
                "Invalid owner recovery digest")
        owners.append(digest)
    require(owners, "Missing owner recovery digest")
    return owners


def authorize_restore(owners, location=None):
    """Require independent owner confirmation before publishing a restored directory."""
    if owners is None:
        return
    if location:
        source = Path(location)
        require(not source.is_symlink() and source.is_file() and
                source.stat().st_mode & 0o077 == 0 and source.stat().st_size <= 256,
                "Use a private owner recovery file with mode 0600")
        code = source.read_text().strip()
    else:
        require(sys.stdin.isatty(), "Restore needs an owner recovery code. Use a terminal or SPRIGS_RESTORE_CODE_FILE.")
        code = getpass.getpass("Owner recovery code from the backup date: ").strip()
    digest = hashlib.sha256(code.encode()).hexdigest()
    require(any(hmac.compare_digest(saved, digest) for saved in owners), "Owner confirmation failed")


def crypt(key, source, destination, decrypt=False):
    mode = ["--decrypt"] if decrypt else [
        "--symmetric", "--cipher-algo", "AES256", "--compress-algo", "none",
        "--s2k-mode", "3", "--s2k-digest-algo", "SHA512",
    ]
    with tempfile.TemporaryDirectory() as home, key.open("rb") as credential, tempfile.TemporaryFile() as status:
        meta = os.fstat(credential.fileno())
        require(stat.S_ISREG(meta.st_mode) and meta.st_mode & 0o077 == 0 and
                32 <= meta.st_size <= 256, "Use a private random backup key file, mode 0600")
        material = credential.read().rstrip(b"\r\n")
        require(32 <= len(material) and b"\n" not in material and b"\r" not in material,
                "Invalid backup key file")
        credential.seek(0)
        # A separate descriptor keeps the secret out of the command line and process environment.
        subprocess.run(["gpg", "--no-options", "--homedir", home, "--batch", "--quiet",
                        "--no-symkey-cache", "--pinentry-mode", "loopback",
                        "--status-fd", str(status.fileno()), "--passphrase-fd", str(credential.fileno()), "--output", "-", *mode],
                       pass_fds=(credential.fileno(), status.fileno()), stdin=source, stdout=destination, check=True)
        if decrypt:
            status.seek(0)
            fields = status.read().splitlines()
            require(b"[GNUPG:] DECRYPTION_OKAY" in fields and b"[GNUPG:] GOODMDC" in fields,
                    "Expected an integrity-protected encrypted backup")


def create(folder, archive, key):
    require(folder.is_dir() and not folder.is_symlink(), "Use the managed data directory")
    for item in (key, archive):
        require(folder.resolve() not in item.resolve().parents, "Keep archives and keys outside data")
    require(not archive.exists(), "Use a new archive path")
    with (folder / ".relay.lock").open("a+b") as lock, tempfile.TemporaryFile() as plain:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        validate_registry(folder)
        with tarfile.open(fileobj=plain, mode="w") as tar:
            for path in sorted(folder.rglob("*")):
                if path == folder / ".relay.lock":
                    continue
                require(not path.is_symlink() and (path.is_dir() or
                        (path.is_file() and path.stat().st_nlink == 1)), "Unexpected link or special file")
                tar.add(path, arcname=str(path.relative_to(folder)), recursive=False)
        plain.seek(0)
        with tempfile.NamedTemporaryFile(dir=archive.parent) as output:
            crypt(key, plain, output)
            os.fsync(output.fileno())
            os.link(output.name, archive)


def restore(archive, key, destination=None):
    if destination:
        require(not os.path.lexists(destination), "Restore requires a new directory")
    # Verify the complete OpenPGP message before interpreting a single tar header.
    with tempfile.TemporaryFile() as plain, archive.open("rb") as source:
        crypt(key, source, plain, decrypt=True)
        plain.seek(0)
        with tempfile.TemporaryDirectory(dir=destination.parent if destination else None) as temp:
            stage = Path(temp) / "data"
            stage.mkdir(mode=0o700)
            with tarfile.open(fileobj=plain, mode="r:") as tar:
                seen = set()
                for item in tar:
                    parts = item.name.split("/")
                    require(not any(p in ("", ".", "..", ".relay.lock") for p in parts)
                            and item.name not in seen and (item.isdir() or item.isreg()),
                            "Unexpected path, link or duplicate in backup")
                    seen.add(item.name)
                    path = stage.joinpath(*parts)
                    if item.isdir():
                        path.mkdir(mode=0o700, parents=True, exist_ok=True)
                        continue
                    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                    with tar.extractfile(item) as data, path.open("xb") as output:
                        shutil.copyfileobj(data, output)
                        output.flush()
                        os.fsync(output.fileno())
                    os.utime(path, (item.mtime, item.mtime))
            owners = validate_registry(stage)
            if destination:
                authorize_restore(owners, os.environ.get("SPRIGS_RESTORE_CODE_FILE"))
                require(not os.path.lexists(destination), "Restore target appeared during validation")
                stage.rename(destination)


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["create", "verify", "restore"])
    parser.add_argument("--data", type=Path)
    parser.add_argument("--archive", required=True, type=Path)
    parser.add_argument("--key", required=True, type=Path)
    args = parser.parse_args()
    require(args.key.is_file() and not args.key.is_symlink(), "Use a regular backup key file")
    require(bool(args.data) == (args.action != "verify"), "Use --data for create and restore only")
    if args.action == "create":
        create(args.data, args.archive, args.key)
    else:
        restore(args.archive, args.key, args.data)
    print("Completed", args.action)


if __name__ == "__main__":
    try:
        main()
    except BlockingIOError:
        sys.exit("Stop the relay before backing up.")
    except (OSError, ValueError, tarfile.TarError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))

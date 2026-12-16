"""Loopback-only test lab. No participant private key or shared secret passes through the runner."""
from contextlib import contextmanager, ExitStack
from pathlib import Path
import base64
import hashlib
import http.client
import json
import os
import secrets
import select
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time

BUILD = Path("build/interop")
ANDROID = ["java", "-jar", str(BUILD / "android-peer.jar")]
APPLE = [str(BUILD / "swift-build/debug/ApplePeer")]


def require(condition, label):
    if not condition:
        raise RuntimeError(label)


class Relay:
    def __init__(self, path, port):
        self.path = Path(path)
        self.admin = secrets.token_hex(32)
        self.port = port
        self.process = None

    def request(self, method, path, headers=None, body=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
        try:
            conn.request(method, path, headers=headers or {}, body=body)
            response = conn.getresponse()
            return response.status, response.read()
        finally:
            conn.close()

    def start(self):
        self.process = subprocess.Popen(
            [str(BUILD / "relay"), "-data", str(self.path), "-listen", "127.0.0.1:" + str(self.port)],
            env={"RELAY_ADMIN": self.admin}, stdout=subprocess.DEVNULL)
        # Readiness is an HTTP contract. Startup prose can change independently.
        for _ in range(80):
            require(self.process.poll() is None, "Relay exited, check the loopback port")
            try:
                if self.request("GET", "/healthz")[0] == 204:
                    return
            except OSError:
                pass
            time.sleep(.05)
        raise RuntimeError("Relay unavailable")

    def stop(self):
        if self.process is not None:
            self.process.terminate()
            self.process.wait(timeout=5)
            self.process = None

    def pair(self):
        def new_box():
            status, body = self.request("POST", "/v1/slots", {"Authorization": "Bearer " + self.admin})
            require(status == 201, "Provisioning failed")
            return json.loads(body)
        a, b = new_box(), new_box()
        def setup(own, other):
            return ".".join(["spr1", own["slot"], own["read"], other["slot"], other["write"]])
        return setup(a, b), setup(b, a)

    def snapshot(self):
        with sqlite3.connect(self.path / "mail.sqlite") as db:
            slots = {key: json.loads(data) for key,data in db.execute("SELECT id,metadata FROM mailboxes")}
            for key, slot in slots.items():
                slot["Messages"] = [
                    dict(ID=i, Bytes=base64.b64encode(b).decode() if b else None,
                         Digest=d, Media=m, Until=u) for i,b,d,m,u in db.execute(
                             "SELECT id,payload,digest,media,expires FROM deliveries WHERE mailbox=? ORDER BY sequence", (key,))
                ]
        return json.dumps(slots).encode()

    def record(self, code):
        records = json.loads(self.snapshot())[code.split(".")[1]]["Messages"]
        return next((r for r in records if r["Bytes"]), None)

    def simulate(self, snapshot, change=None):
        # Only the disposable lab restores and edits deliveries with the relay stopped.
        self.stop()
        data = json.loads(snapshot)
        if change:
            change(next(r for s in data.values() for r in s["Messages"] if r["Bytes"]))
        with sqlite3.connect(self.path / "mail.sqlite") as db:
            db.execute("DELETE FROM deliveries")
            for key,slot in data.items():
                for r in slot["Messages"]:
                    db.execute("INSERT INTO deliveries(mailbox,id,payload,digest,media,expires) VALUES (?,?,?,?,?,?)",
                               (key,r["ID"],base64.b64decode(r["Bytes"]) if r["Bytes"] else None,
                                r["Digest"],r["Media"],r["Until"]))
        self.start()


@contextmanager
def local_relay(port=0):
    if not port:
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
    with tempfile.TemporaryDirectory(prefix="sprigs-lab-") as directory:
        relay = Relay(directory, port)
        try:
            relay.start()
            yield relay
        finally:
            relay.stop()


def encode(text):
    return base64.b64encode(text.encode()).decode() or "-"


def peer_response(stream, verb, timeout=20):
    # Each command yields one line. Keep the same deadline across partial reads.
    deadline = time.monotonic() + timeout
    data = bytearray()
    while not data.endswith(b"\n"):
        remaining = deadline - time.monotonic()
        require(remaining > 0 and select.select([stream], [], [], remaining)[0],
                "Timed out waiting for " + verb)
        chunk = os.read(stream.fileno(), 4096)
        require(chunk, "Peer exited during " + verb)
        data.extend(chunk)
        require(len(data) <= 32768, "Oversize peer response")
    return data.decode().rstrip("\n").split("|")


@contextmanager
def device(command, code, port):
    # The only secrets passed to a device are its own mailbox capabilities over stdin.
    env = {k: v for k, v in os.environ.items() if k in ("PATH", "HOME", "JAVA_HOME", "LANG", "LD_LIBRARY_PATH")}
    proc = subprocess.Popen(command + [str(port)], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            text=True, env=env)
    try:
        proc.stdin.write(code + "\n")

        def act(verb, topic="", text="", ok=True):
            line = verb if verb != "send" else f"send {encode(topic)} {encode(text)}"
            proc.stdin.write(line + "\n")
            proc.stdin.flush()
            fields = peer_response(proc.stdout, verb)
            require(len(fields) == 8, "Peer exited during " + verb)
            status, fp, approved, confirmed, pending, n, name, body = fields
            require(status == ("ok" if ok else "error"), "Unexpected result for " + verb)
            return dict(fp=fp, ready=approved == confirmed == "1", pending=pending == "1",
                        count=int(n), last=(name, body))
        yield act
    finally:
        proc.stdin.close()
        proc.wait(timeout=8)
        proc.stdout.close()


def check_pairing(other, label):
    # A replacement public key in the disposable relay must change the displayed code.
    with local_relay() as relay, ExitStack() as stack:
        left, right = relay.pair()
        extra, dest = relay.pair()
        c = stack.enter_context(device(ANDROID, extra, relay.port))
        a = stack.enter_context(device(ANDROID, left, relay.port))
        b = stack.enter_context(device(other, right, relay.port))
        empty = relay.snapshot()
        c("sync")
        replacement = relay.record(dest)
        relay.simulate(empty)
        a("sync")
        require(replacement["Bytes"] != relay.record(right)["Bytes"], "Public key reused")
        def substitute(record):
            record.update(Bytes=replacement["Bytes"], Digest=replacement["Digest"])
        relay.simulate(relay.snapshot(), substitute)
        fb = b("sync")["fp"]
        fa = a("sync")["fp"]
        require(fa != fb and "-" not in (fa, fb), "Replacement key undetected")
        # Even if the users skip the comparison, encrypted confirmations must fail.
        a("approve")
        b("approve")
        for peer in (a, b):
            require(not peer("sync", ok=False)["ready"], "Unrelated key accepted")
            peer("send", "", "must stay local", ok=False)
        print("PASS", label, "replaced public key changes safety code and prevents confirmation", flush=True)


def exchange(other, label):
    with local_relay() as relay, ExitStack() as stack:
        left, right = relay.pair()
        a = stack.enter_context(device(ANDROID, left, relay.port))
        b = stack.enter_context(device(other, right, relay.port))
        a("approve", ok=False)
        require(a("sync")["fp"] == "-", "Expected first public key only")
        fb = b("sync")["fp"]
        fa = a("sync")["fp"]
        require(fa == fb and len(fa.replace(" ", "")) == 32, "Safety codes differ")
        a("approve")
        a("send", "", "too early", ok=False)
        b("sync")
        b("send", "", "still too early", ok=False)
        require(b("approve")["ready"] and a("sync")["ready"], "Approval incomplete")
        print("PASS", label, "matching safety codes and both approvals required", flush=True)

        def roundtrip(sender, receiver, dest, topic, body, count, restart=False):
            sender("send", topic, body)
            record = relay.record(dest)
            wire = base64.b64decode(record["Bytes"])
            require(wire[0] == 2 and body.encode() not in wire and (not topic or topic.encode() not in wire),
                    "Expected encrypted payload including topic")
            snapshot = relay.snapshot()
            for token in left.split(".")[2::2] + right.split(".")[2::2]:
                require(token.encode() not in snapshot, "Exposed capability in spool")
            if restart:
                relay.simulate(snapshot)
            view = receiver("sync")
            require(view["count"] == count and view["last"] == (encode(topic), encode(body)),
                    "Incorrect decryption or duplicate message")
            require(relay.record(dest) is None, "Missing acknowledgment")
            return snapshot

        snap = roundtrip(a, b, right, "", "Hello from the Android side 🍊", 1, restart=True)
        relay.simulate(snap)
        require(b("sync")["count"] == 1 and relay.record(right) is None, "Lost ACK caused duplicate")
        roundtrip(b, a, left, "Drinks next week", "¿Nos vemos el jueves? 🥤", 2)
        print("PASS", label, "two-way Unicode, encrypted topic, relay restart, lost ACK and redelivery", flush=True)

        relay.stop()
        require(a("send", "Job hunting", "Retry after outage", ok=False)["pending"], "No retry entry")
        relay.start()
        a("sync")
        require(b("sync")["last"] == (encode("Job hunting"), encode("Retry after outage")), "Retry failed")
        b("send", "", "x" * 16385, ok=False)
        require(relay.record(left) is None, "Oversize message was uploaded")
        print("PASS", label, "offline retry and size limit", flush=True)

        # A corrupt record must never enter history or be acknowledged, in either direction.
        for n, sender, receiver, dest in [(4, a, b, right), (5, b, a, left)]:
            sender("send", "Integrity test", "Authentic text " + str(n))
            snapshot = relay.snapshot()
            def flip(record):
                data = bytearray(base64.b64decode(record["Bytes"]))
                data[-1] ^= 1
                record["Bytes"] = base64.b64encode(data).decode()
                record["Digest"] = hashlib.sha256(data).hexdigest()
            for change in (flip, lambda r: r.update(ID=secrets.token_hex(16))):
                relay.simulate(snapshot, change)
                require(receiver("sync", ok=False)["count"] == n - 1 and relay.record(dest) is not None,
                        "Tampered record was shown or acknowledged")
            relay.simulate(snapshot)
            require(receiver("sync")["count"] == n, "Original failed after recovery")
        print("PASS", label, "both clients reject corrupted tags and substituted envelope IDs", flush=True)

        for count, (sender, receiver, dest) in enumerate([(a, b, right), (b, a, left)], 6):
            sender("send", "é" * 65, "oversize topic", ok=False)
            sender("send", "", "  ", ok=False)
            roundtrip(sender, receiver, dest, "é" * 64, "🍊" * 4096, count)
        print("PASS", label, "UTF-8 byte boundaries for body and topic in both directions", flush=True)


def main():
    mode = sys.argv[1]
    if mode in ("android", "check"):
        pairs = [(ANDROID, "Kotlin ↔ Kotlin")]
        if mode == "check":
            pairs.append((APPLE, "Kotlin ↔ Swift"))
        for other, label in pairs:
            check_pairing(other, label)
            exchange(other, label)
    elif mode == "ui":
        with local_relay(8787) as relay, tempfile.TemporaryDirectory() as work:
            codes = Path(work) / "setup"
            codes.write_text("\n".join(relay.pair()))
            subprocess.run(["./gradlew", "-Pandroid", ":androidApp:testDebugUnitTest",
                            "--tests", "messaging.android.RelayScreenTest"],
                           env=dict(os.environ, SPRIGS_UI_CODES=str(codes)), check=True)
    elif mode == "demo":
        with local_relay(8787) as relay:
            print("Local lab only. Use two different codes. Do not share or log them.")
            for number, code in enumerate(relay.pair(), 1):
                print(f"Device {number}   {code}")
            input("Press Return to stop and discard both mailboxes. ")
    else:
        raise SystemExit("Use android, check, ui or demo")


if __name__ == "__main__":
    main()

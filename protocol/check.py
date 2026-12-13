"""Portable acceptance probe. Point it at a disposable, isolated test relay only."""
from http.client import HTTPConnection, HTTPSConnection
from urllib.parse import urlparse
import os, secrets, json

target = urlparse(os.getenv("RELAY_URL","http://127.0.0.1:8787"))
if target.scheme != "https" and target.hostname not in ("127.0.0.1","localhost"):
    raise ValueError("use TLS off loopback")
client = HTTPSConnection if target.scheme=="https" else HTTPConnection
def check(method, route, capability, status, data=None, **extra):
    conn=client(target.hostname,target.port,timeout=5)
    conn.request(method, "/v1/"+route, data, {"Authorization":"Bearer "+capability, **extra})
    response=conn.getresponse()
    content=response.read()
    conn.close()
    if response.status!=status:
        raise AssertionError(f"{method} {route}: {response.status}, expected {status}")
    return content
box=json.loads(check("POST","slots",os.environ["RELAY_ADMIN"],201))
try:
    slot={"X-Slot":box["slot"]}
    ident=secrets.token_hex(16)
    payload=secrets.token_bytes(128)
    for code in (201,204):
        check("PUT","envelopes/"+ident,box["write"],code,payload,**slot)
    check("GET","envelopes",box["write"],403,**slot)
    for _ in range(2):
        if check("GET","envelopes",box["read"],200,**slot)!=payload:
            raise AssertionError("incorrect replay")
    check("POST","ack",box["read"],204,**slot,**{"X-Envelope-ID":ident})
    check("GET","envelopes",box["read"],204,**slot)
finally:
    check("POST","revoke",box["revoke"],204,**{"X-Slot":box["slot"]})
check("GET","envelopes",box["read"],403,**slot)
print("PASS provision, retry, scoped read, replay, acknowledgment, revocation")

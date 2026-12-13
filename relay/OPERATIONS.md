# Operating the managed relay · 0.3 alpha

Use one process, one private data directory and synthetic users. Internet deployment, public enrollment and real company directory integration need a separate review. An operator can revoke delivery, observe metadata or withhold messages. An operator deploying the web client also controls its executable code. Keep access to the management interface on a restricted network.

## First run

For a private local lab with open enrollment, run `scripts/mobile-relay.sh` from the repository root. It stores a randomly generated credential at `build/phone-delivery/operator` and state under `build/phone-delivery/spool`. It listens on 127.0.0.1 port 8789. The test phones reach it using `adb reverse tcp:8789 tcp:8789`. The user inbox is at [the local client](http://127.0.0.1:8789/ui/) and the operator console is at [local administration](http://127.0.0.1:8789/ui/admin.html). Do not share the token or forward the console. The Cloud phone preview excludes administration.

To run a second, invitation-only service on the same host, start in the relay directory. Go 1.24 or newer is required to build from source. With a prebuilt executable replace `go run .` with its path.

```sh
umask 077
mkdir -p "$HOME/.sprigs/friends"
cd "$HOME/.sprigs/friends"
if [ ! -f operator ]; then (set -C && openssl rand -hex 32 > operator); fi
export RELAY_ADMIN="$(cat operator)"
cd -
go run . -managed -name Friends -registration invite,trusted \
  -listen 127.0.0.1:8790 -data "$HOME/.sprigs/friends/data"
```

Open `http://127.0.0.1:8790/ui/admin.html` on that host. Paste the operator token into the **Operator token** field. Create a one-use invitation and give it privately to the intended tester. A bare ticket is transferable. An identity-bound ticket requires the chosen verification method. Confirm the service address separately. Lock the console after use. This single administrator credential has full control. No role separation or hardware administrator authentication is provided.

The name and registration flags initialize a **new** registry. Existing services load `members.json`. Use the console to change their policy. Restarting with a different flag does not overwrite that policy. Clearing all methods stops new registrations. Revoke a device explicitly to stop its existing sessions. Use a separate data directory, operator credential and HTTPS hostname per service.

## Choosing an admission policy

Enabled methods are alternative ways in. An additional review checkbox applies to all of them. Allowing open membership alongside a corporate method lets users choose open membership. A device label is chosen by its owner and proves nothing about who they are.

| Setting | What the operator learns | Recommended use |
| --- | --- | --- |
| open | Possession of a newly generated relay key | Disposable lab |
| manual | Device key plus an unverified label | Compare the entire pending device ID over an existing trusted channel before approval |
| invite | Possession of a one-use, 24-hour bearer ticket | Small trusted circle with secure delivery of tickets |
| trusted | The invitee proved possession of the specific profile key bound by an active member | Friends who already verified an encrypted direct connection. Bootstrap with another method, then close it |
| email | Access to an email mailbox by an eight-digit one-time code | Verification for a community. By itself it admits anyone with a working email address |
| oidc-* | Verified issuer and subject from an external identity provider | Company-managed accounts with a subject allowlist or a verified, email-bound invitation |

**To admit the Hans you know**, compare safety codes over a trusted channel, then sponsor that existing profile from its Android chat. A copied ticket cannot be redeemed with another profile key. The server sees a hash of the invited profile key, which can link this membership to another invitation. A new Work profile has a different key. Use a separate corporate invitation or company identity for it.

**For a company**, enable only the company method. Configure allowed provider subjects, require a relay invitation and restrict the ticket to the verified address when appropriate. Review the first enrollment and test offboarding. Do not also enable plain invitations to enforce a combined identity-and-invitation policy. OIDC authenticates during enrollment. Removing an employee at the identity provider does not revoke an already admitted relay key. Revoke it in the console too. A single provider account can enroll multiple keys.

## Identity providers

Set `RELAY_PROVIDERS` to an operator-owned JSON file outside the repository. Example configuration with placeholder values follows.

```json
{
  "oidc-company": {
    "Issuer": "https://id.example.test",
    "Origin": "https://relay.example.test",
    "ClientID": "registered-client-id",
    "SecretEnv": "COMPANY_OIDC_SECRET",
    "RequireInvite": true,
    "Subjects": ["provider-assigned-subject"]
  }
}
```

Set the named secret in the process environment. Register the exact redirect URI `https://relay.example.test/v3/callback`. The issuer must support OIDC discovery, code exchange and ID tokens. Blank or omitted Subjects permits all valid subjects for that method. Use provider-assigned IDs, not display names. An email restriction requires a verified email claim. An email hidden behind an Apple private relay may differ from the expected address.

Google uses issuer `https://accounts.google.com`. Sign in with Apple uses `https://appleid.apple.com`, a registered Services ID, a verified return URL and a signed, expiring client secret generated outside this service. Rotate secrets before expiry. Validate each provider’s support for the configured code flow in staging. Google and Apple live sign-ins remain unverified. Only a disposable local provider has run through the verifier.

The relay uses PKCE, a nonce, a one-use state and a secure HTTP-only browser cookie. It returns an eight-digit receipt, valid for three minutes with at most five guesses. Enter it in the app on the original device. Following a forwarded browser URL alone cannot complete another device’s enrollment. The email method uses an eight-digit code valid for ten minutes with at most five guesses. Configure `RELAY_SMTP` as an implicit-TLS host and port, for example `mail.example.test:465`, and `RELAY_FROM`. Optional SMTP authentication uses `RELAY_SMTP_USER` and `RELAY_SMTP_PASSWORD`. The current asynchronous sender has no delivery report. Test mail delivery before enabling this route.

## Hosts and containers

For a separate test host provide a valid certificate chain and key via `-cert /path/to/chain.pem -key /path/to/key.pem`. A non-loopback managed listener requires both. Android accepts HTTPS and the exact loopback HTTP host. Use a real trusted test certificate for a remote device. Bind operator routes privately with network controls. A relay enrollment never authorizes Android to silently switch existing connections or fail over to another service.

Run `bash scripts/relay-build.sh` in the repository root for Linux amd64, ARM64 and ARMv7, plus macOS Intel and Apple silicon. Use ARM64 for a Pi with a 64-bit OS and ARMv7 for supported 32-bit systems. The Mac binaries are unsigned. The ESP32-P4 needs separate ESP-IDF firmware.

Build locally with `docker build -t local-messaging-relay:alpha relay`. Alternatively run `bash scripts/relay-package.sh` on a Debian-compatible Linux development host with Docker and the Mozilla CA bundle installed. It builds the scratch image using the static Linux binary and public trust anchors. Load the packaged image with `docker load -i relay-linux-amd64-image.tar.gz`. The container runs as UID 65532. Ensure the mounted certificate, private key and data volume are accessible only to the appropriate account. Keep the token in a secret manager.

```sh
docker volume create sprigs-test
docker run --rm -e RELAY_ADMIN -p 127.0.0.1:8787:8787 \
  -v sprigs-test:/data -v "$PWD/certs:/certs:ro" \
  local-messaging-relay:alpha -managed -registration invite \
  -cert /certs/chain.pem -key /certs/key.pem
```

Use `bash scripts/managed-smoke.sh` for a disposable trusted TLS check with no permanent keys. Use `IMAGE=local-messaging-relay:alpha bash scripts/container-smoke.sh` for the older mailbox probe. Neither test deploys anything externally.

## Recovery and capacity

Back up the operator secret and the entire stopped data directory together. Protect both. The spool contains delivery metadata, token hashes and ciphertext. The registry contains device IDs, labels, admission method, timestamps, external subjects and invitation hashes. Attachments are named by ciphertext hash. Changing the operator secret affects deterministic capability reissuance. Do not start a second writer or mix development modes against one directory.

Initial limits are 100 devices, 32 connections per device, 256 records per mailbox and 168 hours of retention. Attachments are capped at 8 MiB each and 512 MiB total. Established slots currently persist after a local disconnect, so a busy service can exhaust capacity. Sessions and pending sign-in transactions are memory-only. After a restart a device must prove possession again. A blocked or revoked key cannot resume. Revocation cannot retract delivered data or prevent fresh registration through an overly permissive policy.

For pilot use, replace whole-file snapshots with transactional storage, implement slot reclamation and restore drills, add bounded operation and tenant limits, add scoped administrator authentication and audit trails, and complete independent client and protocol review.

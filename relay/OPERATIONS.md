# Operating the managed relay · 0.3.8 alpha

**Fresh installation for 0.4.** Use a new local data directory or Docker volume. The relay refuses a previous `spool.json`. Keep that directory intact for its original binary. There is no in-place conversion. One writer owns `mail.sqlite`. Stop it before copying the entire private directory, including WAL and SHM files when present, registry, secrets, ledgers and media. Never copy a running database by itself. Restore into an empty isolated directory with matching keys. The [MLS test guide](../docs/FOUNDATION.md) explains the optional module, enrollment and recovery limits. Budget up to sixteen stored objects per 8 MiB MLS file.

Use one process, one private data directory and synthetic users. Internet deployment, public enrollment and real company directory integration need a separate review. An operator can revoke delivery, observe metadata or withhold messages. An operator deploying the web client also controls its executable code. Keep the management listener on loopback. Review the additional exposure before enabling a dedicated HTTPS sign-in page.

## Docker and DigitalOcean

For a new installation, use the [illustrated deployment guide](../deploy/DEPLOY.md). In the deployment folder run `bash sprigs start` locally or use `bash droplet IP` from the deployment ZIP for a fresh Ubuntu 24.04 x86-64 server. Unlock the [private console](http://127.0.0.1:8791/admin) with the operator token. The Droplet helper opens an SSH tunnel. Use `bash droplet connect IP` to reconnect later. Check public HTTPS separately before issuing tickets.

The wizard starts with ten devices, one-use invitations, seven days of retention, 512 MiB of file storage and 50 GiB of monthly file downloads. Federation and push start off. Configure federation or a custom provider file before finishing setup. Browser notifications can be enabled later. Docker uses a dedicated project and volume. Run `bash sprigs backup` on the host. Secure the resulting archive and key separately off-host. Review the guide before enabling scheduled backups, restoring, upgrading or resizing.

The remaining launcher, flags and manual backup examples describe the standalone service. Do not mix those commands with the wizard’s volume.

## Dashboard passkeys

For a new team, follow the [iPhone and administrator guide](../docs/ADMINISTRATION.md). After launching the relay, choose **Set up passkeys** in the private console. On an HTTPS Docker host, an alternative is `bash sprigs phone` over SSH. Keep the chat address and dashboard address separate. Passkeys also work on `http://localhost:8791` through a private tunnel. Choose one sign-in address before enrollment. Protect its DNS and keep the original browser origin, including the port, through restores. Do not mix this mode with the legacy `-operators` file.

After the first verified enrollment, token sign-in is disabled. Passkey users get individual sessions. Owners manage the team under **Administrators**. Give each person an individual name, a role and a single-use setup link. Only share the ten-minute link through a verified private channel. After an incident check administrator accounts, work bindings, passkeys, active sessions, pending links and **Activity**. Removing a synced passkey revokes every copy. The relay cannot identify separate physical copies held by a passkey provider.

### Corporate dashboard sign-in

Use a **dedicated** OpenID Connect web client for the opt-in HTTPS dashboard. Enable authorization code flow and PKCE. Register exactly `https://manage.example.org/v3/console/callback` with your own hostname. Enforce MFA at the provider. Keep membership providers separate.

On the Docker host put this configuration in `integrations/admin-oidc.json`. Replace the examples with values from the provider. Restrict the regular file to mode 0600 and make it readable by the relay UID 65532. Protect the file separately from backups. Restart with `bash sprigs stop` followed by `bash sprigs start`.

```json
{
  "issuer": "https://login.example.org/tenant",
  "clientID": "sprigs-admin",
  "clientSecret": "replace-with-the-private-client-secret"
}
```

As an owner, open **Administrators → Manage** beside an enrolled person. Attach the exact OIDC subject (`sub`) verified by IT for this specific client. Changing that binding signs the person out. Only an existing mapped account can use **Use work account**. Identity comes from the issuer, client and subject. A matching email or chat registration grants no rights. Work sign-in still requires a personal passkey for sensitive operations. If discovery fails, the callback is unavailable and passkeys continue to work. Review logs and restart after correcting configuration.

For offboarding, remove the administrator in Sprigs too. Provider deactivation alone does not end existing sessions or disable passkeys. There is no automatic employee provisioning or directory synchronization.

## Optional push notifications

**Existing HTTPS relay.** After installing r4, sign in as owner and choose **Manage alerts → Enable browser notifications**. Give a service contact email and test this browser. No restart or third-party developer account is required. Protect the generated `web-push.pem` with the rest of the private data. Back up after enabling. See [phone setup](../docs/WEB-PUSH.md). An existing provider file remains authoritative.

Start with push disabled. **System → Storage and delivery** shows the gateway, push options and aggregate statistics. Inspect `GET /v3/capabilities` on your public-facing relay address to see what clients can discover before joining. Keep this read-only route accessible through the reverse proxy. It only reports configured features and the other public origins in a current shared directory. You can enable push with either a local or a shared directory. Use the [user guide](../docs/CONNECTED.md#check-a-relay-before-joining) to explain which services your community can contact. Endpoints are private device credentials. Keep the data directory and backups protected. The relay continues to queue mail if a hint fails. There is no public push service in this build.

For a signed rehearsal without vendor accounts, build the binary or extract the relay package. Set `TEST_RELAY` to its absolute path and run `node scripts/pilot-load.cjs --push` with Node 22 or later. This launches a separate disposable service. To add providers, follow the [gateway guide](../docs/PUSH.md). Set `SPRIGS_PUSH_CONFIG` before using the starter or pass `-push-config` directly. Keep each credential file mode 0600. Reconcile restored memberships before re-enabling delivery after a restore.

## Start a private relay

**From the downloaded relay package**, extract the archive and open a terminal in the folder that contains `start-relay.sh`. On Linux or macOS run

```sh
bash start-relay.sh
```

**From a source checkout**, install Go 1.27.5 and the [browser engine toolchain](../docs/FOUNDATION.md#build-from-a-checkout). The release script builds the MLS browser module before embedding it. In the repository root run

```sh
bash scripts/relay-build.sh
bash scripts/start-relay.sh
```

The launcher selects the executable for your computer. It starts a local relay called Friends with invitation-only enrollment on first use. Both ports are local to this computer. Keep the terminal open while using it. Press Ctrl+C to stop it. Run the same command to restart.

1. Open [the operator console](http://127.0.0.1:8791/admin). The client is on [a different port](http://127.0.0.1:8790/ui/).
2. In a separate private terminal, read the token with `cat "$HOME/.sprigs/friends/operator"`. Paste it into **Admin access key** and choose **Unlock**. Avoid screen sharing, clipboard syncing and shell logs. Protect the file as you would a password. Before passkey enrollment, the token grants full control of this relay.
3. Choose **Create invitation**. Optionally add a device nickname, choose how long the code should last and select **Create code**. Copy the code before closing the window. The relay saves a hash and cannot display it again.
4. Test with a separate browser profile on this computer. Open the client, enter a sample name, choose **Invitation** and paste the invitation code. Refresh **Devices** in the console to confirm that the nickname followed the invitation. Each device needs its own ticket. Joining a relay gives no permission to message another person.
5. Choose **Lock** when finished. The page also locks after ten minutes without input and when you leave it. The browser keeps the operator token in page memory only. Locking this page does not invalidate a copied credential.

A local address such as `127.0.0.1` always points to the device using it. For people on other devices, configure the separate HTTPS service below before sharing an address. Never include a ticket or operator token in a URL.

![Overview with sample devices and a monthly warning target. These readings belong to the demonstration server.](../docs/screens/relay-overview.png){width=4.75in}

## Day-to-day tasks

[Desktop overview](../docs/screens/relay-overview.png) · [Phone overview](../docs/screens/relay-phone.png). The examples use disposable test devices and ports.

- **Overview** shows server usage, pending requests, capacity, unused invitations, active sessions and recent changes. A chat device session can remain valid for 15 minutes after the app closes. It is not a presence indicator. Overview and System refresh about every 30 seconds while visible and idle. An open dialog, focused control in the workspace or expanded peer details can pause refresh. Use **Refresh** for an immediate check.
- **Devices** lets you search by nickname, reported name, email or request code. Ask the person to use **Copy request code** and send it in an existing trusted conversation. Paste it in search, open **Review** and confirm the sender. [Follow the illustrated steps](../docs/APPROVAL.md) for in-person comparison or a mismatch. A short reference can locate a row but cannot establish identity. Choose **Later** if unsure. **Decline** permanently blocks that registration.
- **Device nickname** is an optional reminder for the admin team. It stays out of conversations. Saving it during approval updates both together. For an existing device choose **Details → Save nickname**. Older clients and admin tools can still use the full device ID. The dashboard compares the complete ID locally and asks you to confirm who sent it. The admin API still trusts the approving administrator to perform that check.
- **Suspend** signs a device out and keeps its mailboxes subject to normal expiry. Use **Restore access** to allow a fresh sign-in. On a passkey dashboard, **Suspend**, **Restore access** and **Revoke** each require a fresh owner passkey confirmation. **Revoke** permanently blocks the key, voids its unused sponsorships and makes both halves of each affected connection eligible for removal. A revoked device needs a new key and admission. Other previously admitted devices stay admitted. Use identity search to check all of a departing employee’s keys.
- **Invitations** lists outstanding tickets, restrictions, sponsors and expiry. To withdraw one, open **Details** and choose **Cancel invitation**. Changing the allowed methods can make a ticket inactive. Cancel it if it must remain unusable after the method returns. Redeemed tickets disappear. To stop the recipient’s access, use **Devices**.
- **Access & limits** offers quick setup for invitation only, individual review or closed registration. Review enabled methods and choose **Save changes**. Clearing all methods pauses new registrations. Existing keys and pending requests keep their states. A warning appears before discarding edits. If another console changes the policy, refresh and reapply your changes to the current settings.
- **Activity** retains the last 150 membership, invitation, settings and manual cleanup events. **Export log** downloads JSON with timestamps, action types, identifiers and selected method names. It excludes message contents, usable tickets and verification codes. Named mode records the operator identifier for successful console changes. Passkey and work sessions record the administrator name. With the shared credential the actor is always operator. This log can be overwritten or rolled back by someone with host access.
- **System** reports relay transport, management isolation, configured sign-in methods, queue counts and attachment usage. **Clean up now** runs the same expiry rules as the minute timer. It removes expired records, stale pairings, expired attachments and permanently revoked mailboxes. It cannot retract copies already downloaded.

### Server usage

Open **Overview** or **System** and choose **Usage details**. The first CPU reading takes about five seconds. All signed-in operators can review aggregate readings. Only owners can change the monthly target. The relay sends no measurements to an external monitoring service.

| Reading | What it covers | When a warning appears |
| --- | --- | --- |
| CPU | Average utilization over the last five seconds. A single spike is usually unimportant. | At least 85% for a minute |
| Memory | Used and available capacity for the reported host or group. | At least 90% used |
| Disk | The filesystem containing the private relay data. This includes other files and excludes free blocks reserved for administrators. | At least 90% used |
| Sent | Estimated outbound data for the current UTC month, including transfers to other relays. | At least 90% of a target you set |

**Set a warning.** Choose **Usage details → Edit monthly target** or go to **Access & limits → Capacity and retention**. Enter a whole number of GiB and save. For example, a target of 1,000 GiB warns at 900 GiB. Zero leaves the counter visible and disables that warning. This setting never blocks delivery or purchases more capacity. The separate [download caps](#control-download-costs) still apply.

**Check the scope.** Linux reports host CPU and memory unless the current control group exposes a usable v2 limit for that resource. A group can include other processes. Memory excludes inactive file cache in a limited group. For host memory, the relay uses the operating system’s estimate of available RAM. Some Docker environments share the outer host’s limits. On macOS or where Linux counters are unavailable, the panel labels relay process CPU and estimated Go runtime memory. A reading without a known maximum has no percentage bar.

**Compare with your provider.** The estimate starts when this version begins recording and rolls over at the start of each UTC month. It tracks response bodies on the public service and outgoing peer request bodies, including retries. It excludes administrative routes, headers, TLS overhead, email, push provider calls and unrelated services. Proxy caching, interrupted transfers and billing rules can also change the result. Use your provider’s reports and billing alerts for actual costs.

The relay saves only two byte counters and the tracking start time in `traffic.json`. It checkpoints changes every 30 seconds and when stopped normally. A crash can lose recent observations. Restoring a backup can roll back totals. If the file is unreadable, delivery continues with a temporary count and a warning. Preserve the file and verify storage permissions before restarting.

**Deciding when to resize.** Check readings during your busiest hours. If delivery slows and CPU or memory warnings persist, review other processes and container limits. On a Droplet, back up first and leave disk size fixed when resizing CPU and RAM if you want to scale down later. If only the attachment allowance or device limit is full, inspect those application limits separately. A bigger server leaves them unchanged.

### Handle directory

The default is **This service only**. Registered users can optionally claim a name in the connected browser. The service never publishes its local directory. Leave the default for a family or private organization. A shared directory connects multiple operators through an explicit trust agreement. Follow the [directory operating guide](../protocol/DIRECTORY.md) to create it, inspect custodian signatures and restore a failed writer. In **System**, watch policy expiry and the directory version. Protect the entire data directory, including `names/`, and any separately supplied node key. Run a single writer per data set. Never share a live data store between servers.

### Short-name registry rehearsal (local only)

Managed short names such as `hans@maker-relay` are **not available**. Ordinary relays do not use the registry, and they need no registry or DNS credentials. Leave it off. Developers can rehearse the opt-in role on one machine with `relay registry -data DIR -zone names.test`. It listens only on loopback and accepts only `.test` zones. DNS is kept in a local zone file. It reaches relay endpoints only through a routes file that maps public addresses to loopback listeners, and it trusts only a disposable CA file. Use a fresh directory and synthetic keys. Never point it at a real zone, provider, CA or user data. Stop the role before running `-rotate`, `-backup NEWDIR` or `-audit LABEL`. To rehearse a restore, start the role on the backup directory with `-zonefile` naming the original zone file. Writes stay disabled until the zone has been reconciled. The [registry notes](registry/README.md) describe the API, limits, signing keys and open questions.

### Private chat across relays

Leave a private installation on its default settings. To allow private chat between members of different services in one signed directory, follow [operator setup](../protocol/FEDERATION.md#operator-setup). Enable federation only after updating all nodes. No extra Sprigs service or relay-to-relay user account is required. Each operator controls their own admissions and push service.

Check **System → Private chats** and **Storage and delivery → Waiting for other relays**. The second count is part of the total queue and includes pending handshakes. If it stays high, check both homes’ clocks, signed policy version and expiry, HTTPS route, free space, body size and media allowance. A failed transfer holds later messages on that route until retry or expiry. Encrypted files use storage at both homes. Allow for outbound transfer attempts at the sender as well as downloads by the recipient.

## Emergency peer isolation

1. Open **System → Other relays** as the owner. Match the address and full public key using a trusted channel. **Allowed** describes policy only. **Retrying later** means automatic recovery is pending. **Limit reached** indicates a local resource refusal. Counts reset at restart.
2. Select **Pause relay** and confirm the key. This records the pause and operator together. It stops directed exchanges with that key and its stored address on this installation, including introductions and peer snapshot pulls. Other trusted peers can continue. Pausing the writer also closes new shared lookups until a trusted writer is available. Public snapshots can still be downloaded anonymously. A local pause does not change any other operator’s policy.
3. Check **Activity**, restart if needed, and confirm the entry is still **Paused here**. A replacement key at the stored origin also remains on hold. Preserve an encrypted backup. Keep the pause until you have verified the operator, key, policy and any queued mail that could resume. A retired key can retain a pause so a restored policy cannot silently re-enable it.
4. To resume, select **Remove pause**. Unexpired work can leave immediately. A previous automatic hold or retry can still delay a transfer. If the private node key is compromised, keep the pause. Revoke any separate push grant and rotate operator and identity-provider credentials as appropriate.

![An owner pauses Hans’s home while another relay remains available.](../docs/screens/relay-isolation.png){width=6in}

### Network-wide key removal

The custodians can prepare a successor policy excluding one node. Start with the latest verified policy, confirm the entire node public key and use a new output file. In the example, `PEER` contains that key.

```sh
./relay directory update -file network.json -out successor.json -remove-node "$PEER"
./relay directory sign -file successor.json -key custodian.key
# Obtain the remaining required custodian signatures before inspection.
./relay directory inspect -file successor.json
```

Check the proposed origins, keys, expiry, previous digest and quorum offline. Distribute the verified policy to the remaining operators. Bring the writer up first, then check every mirror. Divergent policy versions can temporarily hold delivery. Removal is effective on adoption. Older disconnected copies can continue until expiry. A primary must be replaced with a verified checkpoint using [directory succession](../protocol/DIRECTORY.md) before or during removal. Never sign a writer replacement based on an unverified last snapshot.

For the incident checklist, upgrade and downgrade cautions, service profiles, resource limits and remaining risks see [resilience review](../docs/RESILIENCE.md). Keep management behind a local listener and protect external access independently.

### Credits and service retirement

Open **System** → **Licenses and credits**. The embedded file at `/ui/legal/credits.txt` works from the local service. Keep the [required notices](../docs/DEPENDENCIES.md) and matching certificate sources with any redistribution. The portable relay package includes the source data for its bundled Mozilla trust anchors under `sources/mozilla/`.

If retiring a service, give advance warning over an independently verified channel while you still control the domain. Help users configure independent services, pause the outgoing address and close old web sessions. Withdraw old invitation links and sign-in redirects. Protect or destroy backups according to your retention policy. Never redirect a mailbox to a new operator without explicit authorization. Review the [shutdown procedure](../docs/CONTINUITY.md).

## Set paths and ports yourself

The launcher uses `$HOME/.sprigs/friends`. Set `SPRIGS_RELAY_HOME` to change this location. To run directly from the relay source directory use the following equivalent command. For a prebuilt executable, replace `go run .` with its path.

```sh
go run . -managed -name Friends -registration invite \
  -operator-file "$HOME/.sprigs/friends/operator" \
  -data "$HOME/.sprigs/friends/data" \
  -listen 127.0.0.1:8790 -admin-listen 127.0.0.1:8791
```

The relay generates a random operator token in a file with mode 0600 on first use. The operator file must be a regular file, readable only by its owner. A missing file on an existing relay stops startup. Restore the original. Alternatively supply a random secret of at least 32 characters through `RELAY_ADMIN` and omit `-operator-file`. Use a separate data directory, secret and address for each relay. Name and registration flags initialize a new registry. After that, edit the settings in the console.

The `-admin-listen` option moves the console and management API to a separate loopback listener. Without this option, both share the delivery listener. For a remote server keep the management port private. With SSH access, forward only the console to your own computer using `ssh -N -L 127.0.0.1:8791:127.0.0.1:8791 user@server`. Then open the local console address. Use network controls to keep untrusted users off the host.

### Existing phone development service

For a private local lab with open enrollment, run `scripts/mobile-relay.sh` from the repository root. It stores a randomly generated credential at `build/phone-delivery/operator` and state under `build/phone-delivery/spool`. It listens on 127.0.0.1 port 8789. The test phones reach it using `adb reverse tcp:8789 tcp:8789`. The user inbox is at [the local client](http://127.0.0.1:8789/ui/) and the operator console is at [local administration](http://127.0.0.1:8789/ui/admin.html). Do not share the token or forward the console. The Cloud phone preview excludes administration.

## Choosing an admission policy

Enabled methods are alternative ways in. An additional review checkbox applies to all of them. Allowing open membership alongside a corporate method lets users choose open membership. The app supplies the reported device name. A private label is entered by the operator and stays in the registry. Neither establishes identity.

| Setting | What the operator learns | Recommended use |
| --- | --- | --- |
| open | Possession of a newly generated relay key | Disposable lab |
| manual | Device key plus an unverified label | Match the full request code through an existing trusted conversation |
| invite | Possession of a single-use ticket, valid for 1 hour to 7 days, normally 24 hours | Small trusted circle with secure delivery of tickets |
| trusted | The invitee proved possession of the specific profile key bound by an active member | Friends who already verified an encrypted direct connection. Bootstrap with another method, then close it |
| email | Access to an email mailbox by an eight-digit one-time code | Verification for a community. By itself it admits anyone with a working email address |
| oidc-* | Verified issuer and subject from an external identity provider | Company-managed accounts with a subject allowlist or a verified, email-bound invitation |

**To admit the Hans you know**, compare safety codes over a trusted channel, then sponsor that existing profile from its Android chat. A copied ticket cannot be redeemed with another profile key. The server sees a hash of the invited profile key, which can link this membership to another invitation. A new Work profile has a different key. Use a separate corporate invitation or company identity for it.

**For a company**, enable only the company method. Turn on **Require sign-in and an invitation code** to enforce both checks across enabled sign-in providers. An email-bound ticket adds a match against that verified address. A ticket without an address can be used by any qualifying provider account. Configure allowed provider subjects, require a relay invitation and restrict the ticket to the verified address when appropriate. Review the first enrollment and test offboarding. Do not also enable plain invitations to enforce a combined identity-and-invitation policy. OIDC authenticates during enrollment. Removing an employee at the identity provider does not revoke an already admitted relay key. Revoke it in the console too. A single provider account can enroll multiple keys.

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

Set the named secret in the process environment. Register the exact redirect URI `https://relay.example.test/v3/callback`. The issuer must support OIDC discovery, code exchange and ID tokens. Blank or omitted Subjects permits all valid subjects for that method. Use provider-assigned IDs. Display names can change. An email restriction requires a verified email claim. An email hidden behind an Apple private relay may differ from the expected address.

Google uses issuer `https://accounts.google.com`. Sign in with Apple uses `https://appleid.apple.com`, a registered Services ID, a verified return URL and a signed, expiring client secret generated outside this service. Rotate secrets before expiry. Validate each provider’s support for the configured code flow in staging. Google and Apple live sign-ins remain unverified. Only a disposable local provider has run through the verifier.

The relay uses PKCE, a nonce, a one-use state and a secure HTTP-only browser cookie. It returns an eight-digit receipt, valid for three minutes with at most five guesses. Enter it in the app on the original device. Following a forwarded browser URL alone cannot complete another device’s enrollment. The email method uses an eight-digit code valid for ten minutes with at most five guesses. Configure `RELAY_SMTP` as an implicit-TLS host and port, for example `mail.example.test:465`, and `RELAY_FROM`. Optional SMTP authentication uses `RELAY_SMTP_USER` and `RELAY_SMTP_PASSWORD`. System shows an alert when the last SMTP handoff failed. The relay cannot verify final delivery. Test mail delivery before enabling this route.

## Hosts and containers

For a separate test host provide a valid certificate chain and key via `-cert /path/to/chain.pem -key /path/to/key.pem`. A non-loopback managed listener requires both. Android accepts HTTPS and the exact loopback HTTP host. Use a real trusted test certificate for a remote device. Use `-admin-listen 127.0.0.1:8791` for private management. Set `-public-url https://relay.example.test` to the actual HTTPS origin clients use. This enables **Copy address and ticket**. The origin must contain no path, trailing slash, credentials, query or fragment. This option configures sharing only. DNS, certificate setup and networking remain separate. A relay enrollment never authorizes Android to silently switch existing connections or fail over to another service.

Run `bash scripts/relay-build.sh` in the repository root for Linux amd64, ARM64 and ARMv7, plus macOS Intel and Apple silicon. Use ARM64 for a Pi with a 64-bit OS and ARMv7 for supported 32-bit systems. The Mac binaries are unsigned. The ESP32-P4 needs separate ESP-IDF firmware.

Build locally with `docker build -t local-messaging-relay:alpha relay`. Alternatively run `bash scripts/relay-package.sh` on a Debian-compatible Linux development host with Docker and the Mozilla CA bundle installed. It builds the scratch image using the static Linux binary and public trust anchors. Load the packaged image with `docker load -i relay-linux-amd64-image.tar.gz`. The container runs as UID 65532. Ensure the mounted certificate, private key and data volume are accessible only to the appropriate account. Keep the token in a secret manager. The example expects a high-entropy RELAY_ADMIN in the environment. It shares the HTTPS listener for both functions on the Docker host. Never publish this example on all network interfaces. A loopback listener inside a container is local to that container.

```sh
docker volume create sprigs-test
docker run --rm -e RELAY_ADMIN -p 127.0.0.1:8787:8787 \
  -v sprigs-test:/data -v "$PWD/certs:/certs:ro" \
  local-messaging-relay:alpha -managed -registration invite \
  -cert /certs/chain.pem -key /certs/key.pem
```

Use `bash scripts/managed-smoke.sh` for a disposable trusted TLS check with no permanent keys. Use `IMAGE=local-messaging-relay:alpha bash scripts/container-smoke.sh` for the older mailbox probe. Neither test deploys anything externally.

## Control download costs

For a small invitation-only pilot, add `-monthly-media-mib 51200` to the managed command above to allow 50 GiB of encrypted attachment downloads and outbound peer transfers each UTC calendar month. The flag is optional. Its default of zero disables that cap and its reservation meter. The outbound estimate remains available. Restart with the same data directory to change the allowance. Use **Access & limits** to limit admissions and connections independently.

**Overview** shows download usage when enabled. **System** warns at 90%. The relay reserves each requested file’s full encrypted size before streaming. Repeated, interrupted and group downloads each count. If a file exceeds the remaining budget, the relay returns HTTP 429. A smaller file can still fit. One destination can consume half the allowance, and peer forwarding together can consume three quarters. A waiting attachment can delay later text in the same mailbox. Other mailboxes continue under their own limits. Media can expire before the next month. An unreadable meter prevents startup and a reservation that cannot be persisted fails with 503.

For a shared directory, `-monthly-snapshot-mib 10240` sets a separate example cap of 10 GiB per UTC month for outgoing snapshot bodies. The default is zero, which disables this monthly cap. Conditional cache hits use no body allowance. Check the directory budget under **System**. If exhausted, mirrors may become stale and new requests may pause. Leave capacity for updates. The in-memory minute limit operates regardless of the monthly setting.

Back up `media-transfer.json`, `snapshot-transfer.json` and `media-sources.json` when present, with the rest of the state. Removing a ledger or restoring stale data can undercount this month’s traffic. Traffic during an interval with metering disabled is outside the allowance. Keep the host clock accurate and use one writer. This limit excludes ordinary API traffic, unsolicited requests, network overhead and other hosting charges. Set provider alerts and monitor actual outbound bytes separately. See the [hosting comparison](../docs/APP-REVIEW.md).

## Delegating access with a legacy operator file

Use this section only on a server without a passkey directory. For legacy delegation, keep the original service key in place for pairing. Start with `-admin-listen 127.0.0.1:8791 -operators /private/operators.json`. The console then accepts only individual credentials. Changes to this file take effect after restart. Secure the management port through an SSH tunnel or an authentication gateway with MFA. The application token alone is a bearer credential.

| Role | Authority |
| --- | --- |
| viewer | Inspect status, device and invitation metadata, access policy and activity. Export the log. |
| registrar | Viewer access plus ticket creation and cancellation, manual approval and denial, and device labels. |
| owner | All actions including policy changes, suspension, revocation and cleanup. |

Create the private file in a directory restricted to the service owner. Replace the example names and roles first. Each generated token must go privately to that operator. Keep only the hashes in the JSON file. Never reuse the service key or use a human password.

```sh
umask 077
python3 - <<'PY'
import hashlib, json, secrets
users = [("lee", "owner"), ("pat", "registrar"), ("kim", "viewer")]
entries = []
with open("operators.json", "x") as config:
    for name, role in users:
        key = secrets.token_urlsafe(32)
        with open(name + ".token", "x") as output:
            output.write(key + "\n")
        entries.append(dict(name=name, role=role, sha256=hashlib.sha256(key.encode()).hexdigest()))
    json.dump(entries, config)
PY
```

Use a unique lowercase identifier of up to 48 characters per person. Keep at least one owner. Remove a compromised credential and restart before trusting the console again. The last 150 changes are a local activity history. For regulated use, an external audit sink and stronger authentication remain necessary.

## Encrypted offline backup

For a passkey-enabled registry, also archive each relevant owner recovery code separately and date it. Restore prompts for one that matched an owner at the backup date. For a noninteractive restore, supply the path to a private 0600 file via `SPRIGS_RESTORE_CODE_FILE`. The supported tool checks proof before publishing the restored directory. The backup key remains the decryption secret. Host administrators with the key can access the decrypted contents independently. A restored registry may revive revoked permissions and old recovery codes. Restore in isolation, review the team and rotate codes before admitting traffic.

Run the following on the host from the repository root with Python 3 and GnuPG 2.4. Use a private, encrypted working volume with space for the data, a temporary tar file and the encrypted archive. Keep the key separately from the archive and the relay operator secret. Generate the backup key once.

```sh
umask 077
python3 -c 'import secrets; f=open("backup.key","x"); print(secrets.token_hex(32),file=f); f.close()'
python3 scripts/relay-backup.py create --data data --key backup.key --archive pilot.gpg
python3 scripts/relay-backup.py verify --key backup.key --archive pilot.gpg
python3 scripts/relay-backup.py restore --data recovered --key backup.key --archive pilot.gpg
```

Stop the writer before creation. The tool takes the relay lock, excludes the lock file and refuses links, special files and existing targets. It authenticates the encrypted stream, checks archive paths and validates the registry before making the restored directory available. It preserves attachment timestamps. Verification does not establish that the copy is current or that every provider is configured correctly. Run the following recovery checklist before serving traffic.

## Recovery and capacity

1. Stop the process before backing up. Securely copy the entire private data directory, including `members.json`, `mail.sqlite` and its sidecars, any `traffic.json`, `snapshot-transfer.json` and `media-transfer.json` files, and `attachments/`. Preserve permissions and timestamps. Back up the operator file separately along with any TLS and provider configuration. Use protected storage.
2. Restore to a new private directory on one host. Use the same operator secret. Changing it affects the relay’s ability to reissue pairing capabilities. Never run two writers against the same directory.
3. Start with the same options. Check the relay name, enabled methods, device and invitation lists, queue totals and recent events before allowing traffic. An old backup can undo revocations or revive redeemed tickets. Revoke lost devices and cancel outstanding invitations again as needed. Clients must authenticate again after restart.

The standalone defaults are 100 devices, 32 connections per device, 256 records per mailbox and 168 hours of retention. Pending and suspended devices count toward capacity. Each connection uses two mailboxes. Retry markers share space with queued messages. Attachments have an 8 MiB limit each and 512 MiB total by default. Docker setup allows 128 MiB to 64 GiB of file storage. The console reports application usage. Monitor free disk on the host as well. A shorter retention setting affects new envelopes and **all** stored attachments. Old envelopes keep their original expiry.

| Symptom | What to check |
| --- | --- |
| No invitation can be generated | Make sure a ticket or verification method is enabled and there is room for another device. Cancel unused tickets if the invitation limit is full. |
| A ticket fails | Confirm the relay address, method, expiry, email match and sponsor state. A cancelled or redeemed ticket cannot be reused. |
| The console is offline | Check the process and tunnel. A public listener with separate administration returns 404 for the console by design. Check `GET /healthz` on the delivery listener for HTTP 204. This checks process reachability only. |
| Messages stop arriving | Check for a full queue, expired session, paused device or storage warning. Let recipients reconnect and acknowledge deliveries. Check directory ownership and free disk space. |
| Someone left the company | Remove provider access and revoke all their relay keys. Check outstanding invitations and pending requests separately. |

The registry holds device IDs, operator labels, reported names, verified addresses, external subjects, timestamps, admission methods, invitation hashes and recent activity. Delivery storage includes token hashes, metadata and ciphertext. Attachments expire independently. Local disconnects between active devices can leave allocated mailboxes. Mailbox and delivery records share SQLite transactions. Registration and configuration remain separate. Use the passkey console, rehearse offboarding and require independent security review before wider operation.

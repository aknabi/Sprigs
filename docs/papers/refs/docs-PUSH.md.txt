# Sprigs 0.4.0-alpha.1 · r8 · Push notifications

**Operator and developer guide · 19 December 2026**

Push is optional. A new relay starts with it off. A relay stores encrypted mail first. A failed provider cannot prevent submission or consume the stored envelope. For browser delivery, follow the [two-page setup guide](WEB-PUSH.md). To change the behavior on a phone, see the [user instructions](CONNECTED.md#notifications-and-temporary-alerts).

## Enable browser delivery on an existing relay

Use the r8 image and the existing private data volume. A normal upgrade leaves browser notifications off until an owner enables them. No Apple or Firebase developer account, external gateway, rerun of the wizard or new port is needed. Browser vendors still run the delivery services.

1. Back up the existing installation. Upgrade and reload the dashboard. Sign in as owner and choose **Overview → Manage alerts → Enable browser notifications**. You can also find it under **System**. The relay needs HTTPS or a configured public HTTPS origin behind a proxy. A loopback-only trial cannot enable it.
2. Enter a contact email for delivery issues. Sprigs uses it in the signed request to the browser provider. Confirm the change. The relay creates its own P-256 signing key and immediately advertises `web` in `GET /v3/capabilities`. Preserve the new key in a fresh encrypted backup.
3. Choose **Send test notification**. Grant notification permission for the dashboard if asked. On a passkey account, confirm this one test with Touch ID, Face ID or your security key. Keep the dashboard open for up to a minute. Results appear below the button. The temporary subscription belongs to a separate dashboard worker and does not enroll the inbox or contact chat members.
4. Launch the connected inbox. Choose **Settings → Get alerts with this tab closed** on each supported device. Allow notifications and check Settings again. Close the chat window and have an approved contact send a message on an unmuted topic. Tap the generic alert and check the highlighted unread message in that topic. Use **Only alert me with this tab open** to opt out.

**If a passkey prompt closes.** Look under the test button for the result. A cancelled confirmation sends nothing. A delivery service accepting the test means the relay submitted it. Browser confirmation means the worker requested a visible alert. Focus or system settings can still silence it. If the worker receives the test and cannot display it, the dashboard reports that separately. The status survives a dashboard refresh within the session and clears on lock or page reload. **Delivery details → Tests accepted / sent** counts provider attempts since restart. A check that stops before submission leaves that counter unchanged.

**Clicking an alert in r8.** An ordinary notification opens the current topic of the newest eligible arrival in the batch. The browser keeps one random reference with the matching chat type, chat ID and message ID in its encrypted local index. Only the random reference goes into notification data. No message details or reference go in the URL or relay wake. The worker focuses the inbox writer or opens the inbox and waits briefly for the page to receive the click. The inbox checks the reference and the current message before selecting it. A newer alert supersedes the reference. Opening consumes it. Disabling alerts clears it and profile transfers exclude it. A stale, muted, hidden, recalled, removed or already read destination never selects a different chat. Temporary muted alerts have no destination.

**Dashboard tests.** The browser withdraws its temporary subscription after each attempt. The separate test worker stays installed to handle a later click. That click opens **System → Browser notifications** after owner sign-in. It sends no second test. Keep the private dashboard tunnel available. On a Mac where an alert goes straight to Notification Center, check the website in **System Settings → Notifications** and the current Focus. The dashboard and chat site can have different permissions.

**Dashboard test errors in r7.** Older versions used the same error for provider rejections and network problems. A failed test now distinguishes a DNS lookup failure, certificate verification failure, timeout or other connection error from a reply by the delivery service. If a service replied, check the status code below the button. Tests appear under **Delivery details → Tests accepted / sent**. The four main counters exclude tests. These totals reset on restart.

- **401 or 403** · Check the service contact email and the server clock. Keep the existing signing key. If Apple reports `VapidPkHashMismatch`, reload the dashboard and try a fresh subscription.
- **404 or 410** · Try the test again with a fresh registration. **429 or 5xx from the provider** · Wait a few minutes before retrying.
- **400** · Record the short reason, if shown. Share only the displayed code. The owner response excludes endpoint paths, raw provider messages and signing material. The relay cannot reconstruct a previous failure code.

The embedded gateway reuses a signed VAPID token for one hour per authorized delivery origin while running, with a two-hour expiry. Restarting or replacing the gateway creates a new cache. Direct tests request high urgency and omit the optional grouping header. Ordinary browser wakes use normal urgency and a stable URL-safe grouping value. Both have a 60-second lifetime and empty bodies. See [Apple’s Web Push requirements and error codes](https://developer.apple.com/documentation/usernotifications/sending-web-push-notifications-in-web-apps-and-browsers).

**If delivery stops.** Check **Browsers signed up** for active registrations. Reopen the inbox at least weekly. Check OS permission, Focus, mute and battery controls. On iPhone or iPad use the installed Home Screen web app on 16.4 or newer. The dashboard and chat app use separate permissions. For a provider failure check DNS, server time and outgoing HTTPS. The built-in option accepts only exact endpoints at `fcm.googleapis.com`, `jmt17.google.com`, `updates.push.services.mozilla.com` and `web.push.apple.com`. Other providers require a reviewed manual configuration. Browser support and endpoint hosts vary.

**Chromium registration error on r4.** Chromium 156 can issue a Google delivery address at `jmt17.google.com`. The r4 built-in gateway rejects this address with HTTP 400. Upgrade to r5 or later using the existing volume, then retry **Get alerts with this tab closed**. For a manually configured web gateway add the exact hostname to its allowed list. Do not copy complete subscription addresses into logs or tickets.

**Browser compatibility.** The client needs a browser that can register a module service worker. Firefox 146 in the pilot could receive a diagnostic Web Push, but could not start the Sprigs worker. Confirm registration inside the chat app. Dashboard tests use a separate worker.

**Statistics.** Accepted counts requests taken by providers. Failed includes transient errors. Expired addresses are endpoints retired by the provider. Delivery details show timestamps, busy queue drops and separate test counts. Counters start at process launch and cannot establish whether a person saw an alert. The relay sends an empty wake request. The vendor can observe the endpoint, operator address and timing. Generic browser activity notices are possible.

**Pause and restore.** Under **Change settings** update the address or select **Turn off for everyone**. A request already in flight can arrive. Unexpired registrations can resume with the original key. Keep `web-push.pem` (mode 0600) next to `members.json` in the private data directory. A missing or mismatched key leaves the inbox available and shows **Needs attention**. Restore the matching key from backup with the relay stopped and restart. Never post keys or endpoint URLs in support requests.

**Manual configurations.** An existing `-push-config` or Docker provider file selected at setup takes precedence. The dashboard reports its status and leaves the file under operator control. Use the provider instructions below for native apps, custom allowlists or a forwarding gateway.

## Checking a relay

The app can ask the chosen relay about push before registration. Open **Delivery services** on Android, **Delivery service** on Apple or **Settings** in the browser. The [example with Petra](CONNECTED.md#check-a-relay-before-joining) also explains how to check contact reach. The two settings are independent. There is no public Sprigs gateway deployed in the alpha.

An operator can compare `GET /v3/capabilities` with **System → Storage and delivery → Push options**. See the [discovery contract](../protocol/MANAGED.md#relay-capabilities). A forwarder reports its configured provider list. Check the actual gateway, app identifiers, allowed hosts, subscription and device permissions separately. APNs and Firebase credentials must match the installed app. A community operator can use an authorized gateway without receiving the app publisher’s private keys. Do not copy production credentials onto community relays.

## Notifications for federated chats

Only the recipient’s home relay can use their push registration. When Alex sends a message to Petra on another relay, Alex’s relay forwards the sealed envelope to Petra’s home. On first acceptance her home can send the same generic wake as for local mail. A retry of that envelope does not trigger a second wake while the retry marker is present. The sender’s service never needs Petra’s provider token. A user on a relay without push must still open the app or rely on supported background checks.

A wake asks the device to check for mail. The device applies its local visibility and mute rules. Hidden conversations stay silent by default. Existing time-limited exceptions and immediate cancellation remain device-local. Neither relay receives the hidden list or exception schedule. See the [federation test](TESTING.md#federated-private-messaging).

## Message identity and retry behavior

Compare message IDs within the same person or group before and after each delivery batch. A topic move can change the ordinary badge when a message crosses a mute boundary. It must not produce an arrival alert. A recall and a new post in the same batch can leave the count unchanged while still warranting an alert. The connected web client and its worker share this rule. Android applies it to in-app and background alerts. The Swift client also checks local history on cold wake. Temporary alert grants stay local and never add to the ordinary badge.

The Go gateway treats HTTP 410 as a retired endpoint. It also recognizes HTTP 404 for Web Push and UnifiedPush, an FCM 404 with a structured `UNREGISTERED` detail and an APNs 400 with a `BadDeviceToken` reason. Free-form error text and truncated provider JSON do not retire a token. Check provider logs for other failures.

## First rehearsal

From a source checkout with Go 1.26 or newer and Node 22 or newer, run the following in the repository root.

```sh
mkdir -p build
(cd relay && go build -o ../build/relay .)
TEST_RELAY="$PWD/build/relay" node scripts/pilot-load.cjs --push
```

This starts a private service on a random loopback port, enrolls two signed test identities, pairs them and sends an opaque envelope. It verifies a revision change only for the recipient, unchanged payload bytes, endpoint rotation, withdrawal and admin redaction. The service and throwaway data are removed after the run. The simulated provider makes no vendor requests.

For an interactive test of the relay API, use a dedicated directory and a mode-0600 configuration outside Git. The simulator accepts only provider `simulated` with a random 32-byte base64url token. It is an API test double. It does not drive the notification bar on a physical phone.

```sh
umask 077
mkdir -p "$HOME/.sprigs/wake-lab"
printf '%s\n' '{"simulated":true}' > "$HOME/.sprigs/wake-lab/push.json"
build/relay -managed -registration invite -listen 127.0.0.1:8790 \
  -admin-listen 127.0.0.1:8791 -data "$HOME/.sprigs/wake-lab/data" \
  -operator-file "$HOME/.sprigs/wake-lab/operator" \
  -push-config "$HOME/.sprigs/wake-lab/push.json"
```

Open the management console at `http://127.0.0.1:8791/admin`. Under **System**, check the gateway status, registration count and accepted, failed and dropped hints. Counters start at process launch. A provider acceptance says nothing about whether a notification appeared or a person read a message.

## Running with real providers

Use private files readable by the service account only. The gateway rejects configurations and key files with group or other permissions. Keep these out of the web root, Git and client binaries. In a container mount the files read-only, readable by UID 65532, and use their in-container paths. Do not mount the operator secret on a standalone gateway.

### Embedded gateway

Place only the configured sections of this example in a private JSON file. The examples below use placeholders. Remove providers that lack credentials. Use the same `-push-config` flag as the rehearsal. The starter script also accepts `SPRIGS_PUSH_CONFIG` pointing to this file. Restart after changes.

```json
{
  "apns": {
    "team": "TEAMID",
    "keyID": "KEYID",
    "topic": "org.example.messaging.preview",
    "keyFile": "/private/AuthKey.p8",
    "sandbox": true
  },
  "firebaseFile": "/private/firebase-service-account.json",
  "unifiedHosts": ["push.example.org"],
  "webHosts": ["fcm.googleapis.com", "jmt17.google.com", "updates.push.services.mozilla.com", "web.push.apple.com"],
  "vapidFile": "/private/vapid.pem",
  "subject": "mailto:operator@example.org"
}
```

Only allow exact, trusted HTTPS push hosts, including the port when it is present in the subscription. Confirm the actual browser endpoint host before enabling it. For example, some Apple endpoints have a hostname prefix. Wildcards are unsupported. Avoid shared administrative hosts or hosts exposing privileged paths. An enrolled client can choose a path on an allowed host. Restrict outbound access at the network layer. Credentials and registration endpoints must never be logged. The HTTP client rejects redirects.

### Separate gateway

To isolate provider credentials, add `secret` to the provider configuration above. Generate a different high-entropy secret for each trust boundary, for example with `openssl rand -hex 32`. Run `build/relay push -config /private/push-gateway.json -listen 127.0.0.1:8792`. The private listener accepts only `POST /wake` with the matching bearer secret and a validated target. It permits four concurrent requests and 240 attempts per minute per credential, up to 16 concurrent requests overall. For another host use an authenticated TLS reverse proxy and network restrictions. Never expose the loopback HTTP listener directly.

The relay uses a separate configuration. List only providers supported by the gateway. When forwarding Web Push, supply the matching VAPID public key as `publicVAPID`, the uncompressed 65-byte P-256 point encoded as unpadded base64url. The relay never needs the gateway’s Apple, VAPID or Google private keys.

```json
{
  "forward": "http://127.0.0.1:8792/wake",
  "secret": "REPLACE_WITH_THE_SAME_RANDOM_SECRET",
  "providers": ["apns", "fcm", "unified"]
}
```

A shared gateway sees the endpoint and timing. It accepts requests from a trusted relay. There is no public relay registration service or dependency on a Sprigs domain. For a single operator the existing secret represents a single trust boundary.

### Independent gateway grants

When several trusted operators share one private gateway, replace the gateway-side `secret` with a `clients` array. Use a different high-entropy secret for each relay, transmitted privately. Store only its SHA-256 digest in the gateway configuration. Each forwarding relay uses its own original secret in the relay-side file. Only explicitly listed, configured providers are authorized. Do not mix the two authorization modes.

```json
{
  "unifiedHosts": ["push.example.org"],
  "clients": [
    {"name": "makers", "sha256": "REPLACE_WITH_64_HEX_DIGITS", "providers": ["unified"]},
    {"name": "friends", "sha256": "REPLACE_WITH_A_DIFFERENT_DIGEST", "providers": ["unified"]}
  ]
}
```

Generate each private token on a secure host. For example, run the following in a private directory with a fresh filename. Use the printed digest in the gateway file. Put only the contents of the private file in the corresponding relay’s `secret` field. Never commit or log it.

```sh
umask 077
python3 -c 'import hashlib,secrets; t=secrets.token_hex(32); open("makers.token","x").write(t); print(hashlib.sha256(t.encode()).hexdigest())'
```

The gateway supports up to 64 distinct named grants. To revoke one, remove its entry and restart the gateway. Other credentials stay valid. A federation pause has no effect on a separately configured push grant. Keep the gateway’s network access private and protect its provider hosts and credentials. A grant authorizes provider requests and does not prove that the relay owns a given subscription. Use separate gateway instances for unrelated trust boundaries.

## Client provisioning

| Channel | Required setup | How the device responds |
| --- | --- | --- |
| Android without Google | The default APK includes the UnifiedPush connector. Install a compatible distributor and authorize its HTTPS host at the gateway. | Choose the distributor in notification settings. The connector schedules a sync job. Periodic checks remain available. |
| Firebase Cloud Messaging | Register the Android application, enable HTTP v1, supply client configuration and a separate server credential. | A data-only `wake` schedules the same job. The app creates eligible notifications locally. |
| Apple Push Notification service | Enable Push Notifications on the signed identifier. Match the environment, team, key and bundle topic. | An APNs background hint requests a protected sync. Foreground opening still fetches mail. |
| Browser | Use HTTPS, service workers, notification permission and a VAPID pair. On supported iPhones install the site as a Home Screen app. | The worker and tab use one exclusive state lock. Only the lock holder processes the encrypted mailbox. |

### Android build

The default variant does not include Firebase. For an optional Firebase build, copy the following **client** values from the Android app configuration into private Gradle user properties. Match `applicationId` to the Firebase registration. Never put a service account file in the APK.

```properties
sprigsAppId=YOUR_FIREBASE_MOBILE_APP_ID
sprigsSenderId=YOUR_PROJECT_NUMBER
sprigsProjectId=YOUR_PROJECT_ID
sprigsApiKey=YOUR_RESTRICTED_ANDROID_API_KEY
```

Run `./gradlew -Pandroid -PsprigsFirebase=true :androidApp:assembleDebug :androidApp:verifyRuntimeLicenses`. The SDK initializes messaging only after opt-in. The app can compile without project values, in which case Firebase is unavailable. Use a project-only service account authorized to send FCM messages. Configure its JSON file solely on the gateway. The adapter signs an OAuth grant for the messaging scope and uses Google’s fixed token and HTTP v1 endpoints. Check provider terms before distributing this variant.

### Apple signing

Generate the Xcode project using `iosApp/project.yml`. Set `SPRIGS_PUSH_ENTITLEMENTS=Push.entitlements` for the iOS build or `SPRIGS_MAC_ENTITLEMENTS=MacPush.entitlements` for the Mac target. Use profiles with the Push Notifications capability. The iOS plists include the remote-notification background mode. The configuration selects development for Debug and production for Release. Match `sandbox` on the gateway. Production includes TestFlight. The gateway has one APNs topic and environment per instance. Use separate deployments for different bundles or environments.

The client requests alert, sound and badge authorization. It registers the token with the relay and retries while in the foreground. Notifications contain no navigation to a private conversation. Protected storage stays protected. iOS can delay or discard a wake, particularly after force-quit, while locked, when Background App Refresh is disabled or when system budgets are exhausted. The iOS handler ends its callback after 22 seconds. Build, provision and verify the actual iPhone and Mac applications before relying on them.

### Web Push and UnifiedPush

For a manually configured web gateway only, generate an unencrypted PKCS#8 P-256 private key with restricted file permissions. Keep the same key across normal restarts. A rotation may require unsubscribing and enabling Web Push again.

```sh
umask 077
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:prime256v1 -out vapid.pem
openssl pkey -in vapid.pem -pubout -outform DER | tail -c 65 | openssl base64 -A | tr '+/' '-_' | tr -d '='
```

Web Push requests use a signed VAPID assertion scoped to the endpoint origin. There is no payload. UnifiedPush targets must accept an empty HTTPS POST. Distributors requiring additional authorization or encrypted payloads need separate interoperability testing. Recheck installed distributor permissions and use the periodic fallback when unsupported. Some browsers require a visible notification on a push and can show their own background activity notice. Browser profiles do not support the Android hidden inbox.

## Wire contract and failure handling

| Request | Successful response |
| --- | --- |
| `GET /v3/push` | 200 with the public VAPID `key`, empty if disabled. The `registered` field contains the calling device’s provider for an unexpired, supported registration, otherwise an empty string. Only simulation adds a per-device opaque `revision`. |
| `POST /v3/push` with `{"provider":"fcm","token":"…"}` | 204 replaces the current device target. Other providers are `apns`, `unified`, `web` and `simulated`. |
| `DELETE /v3/push` | 204 withdraws the target. Repeating the operation is safe. |

All operations require the current active `X-Device` session. No caller-supplied recipient is accepted. An inactive session returns 401. Invalid targets and extra JSON fields return 400. A disabled gateway returns 404 for discovery and registration. Write failure returns 503. A relay with no gateway can still forget an old registration. Repeated registration renews the lease at most once per day. The seven-day lease means a long-inactive installation can need to reopen the app. A paused relay receives no new client requests, including cleanup. Existing registrations expire or can be withdrawn by the operator.

The relay commits a new envelope before queueing a recipient ID. Four workers share 512 queue positions and coalesce pending work per device. A full queue drops a hint. Each worker checks activation, lease and current target immediately before dispatch. Invalidated provider tokens are removed only if the lease is unchanged. A provider call already in flight cannot be recalled. No provider failure deletes mail. The application fetches, verifies, saves and acknowledges through the ordinary protocol. A foreground poll or Android periodic job can recover a missed wake within message retention.

Registrations are endpoint secrets stored in the private membership registry, including encrypted operator backup copies. Before restoring an older backup, keep provider forwarding disabled, reconcile revoked devices and stale endpoints, then confirm current registrations. Use separate credentials per environment. Rotate exposed credentials at the provider, replace files, restart and test with sample devices.

## Release tests

Run the [test matrix](TESTING.md#push-and-temporary-alerts) before rollout. Repeat each case on actual phones, including revoked permissions, multiple services, process death, clock changes, reboot, a pending message at the instant of cancellation, paired watches and OS notification history. Verify Google Play and Google-free Android separately. Vendor credentials, signed builds, real distributors and physical-device observations remain outstanding.

# Sprigs · App review and hosting decision

14 December 2026 · 0.3.2 alpha · Private testing with invented data

## Where to start

**Use Cloudflare for DNS and a small server with persistent storage for the existing Go relay.** Start by inviting 25 test devices. Keep registration closed to the public. Use the same HTTPS origin for delivery and the connected browser. The Android and Apple builds can carry that address. You can change hosting later without changing the address everyone uses.

A branded domain is optional. Local development works without one. A stable provider hostname with trusted HTTPS is sufficient for a pilot if you can keep it. A subdomain you control makes migration easier. Moving to a fresh server also requires moving the relay state and operator secret securely with the old writer stopped. DNS alone cannot move someone’s mailbox.

## Review against familiar chat workflows

People should be able to chat before learning about topics. **Main** is always available. The name resumes work, the number catches up and the arrow lists topics. One row represents each person or group. A connection request still requires verification by both people.

![The connected Android inbox with a draft and a separate unread shortcut.](screens/android-chats.png){width=1.95in}

| Task | Finding and change in this build |
| --- | --- |
| Find a conversation | The browser expanded all topics at once. Android separated groups from people. Both now show recent chats, a preview, time and All, Unread, Groups and Drafts filters. Search includes topic names. |
| Catch up | The browser’s count could land in a draft. The count now opens the newest unread topic directly. A name still prioritizes the latest draft. Android bounds each read to the last displayed message so it cannot clear a later arrival. |
| Keep reading | A reader looking at older messages can jump to the latest. Search and an open action menu should preserve unread state. An Android search has a separate scroll position. |
| Reply and organize | The browser now quotes a reply within the current topic. Removing or recalling the source suppresses its quotation. Moving or deleting the last post leaves the original topic usable. |
| Start privately | A new Android profile can use a preset service or choose a private one. Enrollment and permission to message another person are separate. A group owner invites members. Joining never grants a direct chat with each member. |
| Continue on Apple | SwiftUI changes add chat and topic search, topic previews and draft restoration in the encrypted index. Apple SDK compilation, accessibility, actual devices and feature parity remain unverified. |

![A group conversation in the connected browser with topics collapsed.](screens/connected.png){width=5.8in}

### Release priorities

1. **Before using sensitive messages**, obtain independent protocol and implementation review. The alpha lacks forward secrecy. A group owner currently forwards messages and must sync. The web origin supplies executable code and can compromise browser-held data. A separately built native app offers a different trust boundary.
2. **Before inviting the public**, test sustained connections, offline retries, abuse controls, backups and restoration with the expected number of peers and attachment sizes. Measure response time, memory, disk writes and outbound bytes. The JSON snapshot writer can bottleneck. A device limit gives no performance guarantee.
3. **Before claiming everyday parity**, validate delivery states and notifications on physical devices. Android can use a push gateway with periodic checks as a fallback. Live provider testing, an independently authenticated group protocol, complete native Apple features and concurrent multi-device accounts remain open. Check large type, screen readers and folded and unfolded layouts on actual hardware. Hidden activity must stay silent by default, with no preview or badge during a timed exception.

## Cloudflare and cost control

These are USD list-price examples checked on 14 December 2026. Allowances can be shared with other workloads. Prices exclude tax, domains, backups and optional services. Recheck terms before deploying. Use the [editable hosting calculator](Hosting.xlsx) to try different workloads.

| Option | Cost drivers and practical fit |
| --- | --- |
| One DigitalOcean Basic Droplet | The $6 monthly size lists 1 GiB RAM, 1 vCPU, 25 GiB SSD and 1,000 GiB of outbound transfer for a full month. Allowance accrues over time and pools across the team. Excess outbound traffic costs $0.01/GiB. This runs the current binary. |
| Cloudflare DNS | Point a DNS-only record at the server. Terminate trusted HTTPS at the origin. A proxied record puts Cloudflare in the TLS path and exposes request metadata and credentials there. Keep administration private. Exclude APIs, invitations, identity flows and media from caches and logs. |
| Cloudflare R2 Standard | A strong next step for encrypted files. Internet egress is free. The monthly free tier covers 10 GB-month, 1 million Class A and 10 million Class B operations. Storage and requests above those levels cost money. A private bucket, short-lived authorized transfers, expiry cleanup and new client and relay code are needed. Serving each file through the VPS still uses its outbound transfer. |
| Cloudflare Containers | The default disk is ephemeral across sleep and restart. Keeping registrations, mailboxes and budgets there risks data loss. Containers require Workers Paid and add memory, CPU, disk and regional transfer charges. An always-on setting alone cannot ensure durability. |
| A Cloudflare-native service | A Worker could authenticate devices, SQLite-backed Durable Objects could serialize mailbox updates, and R2 could store ciphertext. Use hibernating WebSockets while active, bounded offline queues and lightweight wake-ups on mobile. This requires a new storage and delivery implementation, compatibility tests and a security review. |

**Why polling matters.** An open browser waits up to ten seconds for a relay change before checking its mailboxes. At 100 devices, 30 minutes per day, 10 mailboxes each and 30 days, a quiet month models 5.4 million reads and 540,000 wait requests. Early arrivals, active background tabs, mobile apps, retries and sign-in add traffic. This is a planning baseline. Measure actual demand on your host.

Using the historical example rates in this review, 5.94 million requests per month is above 100,000 per day on average. A $5 monthly Workers plan including 10 million requests would cover that number. One Durable Object request per read could add roughly $0.75 at $0.15 per million after the first million, rounding up. CPU, duration, database activity and files are extra. Check current prices before deployment. The Go service currently incurs neither Cloudflare request charge.

**How to limit a surprise bill**

- Set invitation-only enrollment, 25 devices and initially 8 connections per device in **Access & limits**. These are pilot choices. Pause admissions if the pilot fills. Avoid automatic scaling and keep operator access on loopback behind an authenticated tunnel.
- Start the managed relay with `-monthly-media-mib 51200` for a 50 GiB download allowance. Default is off. At 90% the console warns. An over-budget file gets HTTP 429. Text continues, and the next UTC month gets a fresh allowance. Older files may expire before then.
- The separate 512 MiB attachment store can fill long before reaching the download allowance. For example, 25 devices sending one 2 MiB photo daily need roughly 350 MiB retained for seven days before overhead. The same file downloaded by ten people consumes ten transfers.
- Check **actual outbound bytes** as well as storage and request volume. Set provider alerts and a separate outbound traffic threshold with a tested response, such as stopping public delivery at the host firewall before running out of allowance. Retain private management access. Alerts alone cannot enforce a maximum bill. The media limit excludes other responses, network overhead and abusive traffic.
- Keep browser pages and APIs on the same origin. A separate static deployment on Pages would require routing the existing API paths and reviewing browser storage and trust boundaries. Changing the browser origin creates a different local profile.

### Building for first use

- Android accepts `./gradlew -Pandroid -PsprigsRelay=https://relay.example.org :androidApp:assembleDebug` with a trusted HTTPS origin. Update the example address before building. Existing contacts retain their own origin.
- Set `SPRIGS_RELAY_HOST=relay.example.org` in Xcode for iOS or macOS. Supply the hostname only. Native testing is outstanding.
- The supplied debug APK defaults to development loopback. A physical phone needs a reachable HTTPS service or development forwarding. The connected web client is served at `/ui/`. On an invitation-only service each new device still needs the operator’s ticket.

## One identity across a Mac, iPhone and Android

**Available today.** An Android phone can grant its connected browser one visible direct topic for up to 24 hours. A five-minute code confirms the link. Only future text is delegated. New replies pass through the phone. The current browser discards that local view and queued replies on processing revocation or expiry. Previously delivered, stored or in-flight copies may survive. A transfer archive moves a profile and includes hidden history. Never use restore to run two active copies.

**Recommended next design.** Keep the primary phone in charge of which content can leave it. This adds a delay when it is offline. The relay can queue opaque encrypted updates until a device returns, so the three devices need no simultaneous connection or central password account. It is asynchronous relay delivery. A direct peer connection would be an optional optimization.

1. Give each device its own hardware-protected keys where supported. Pair nearby by scanning a short-lived, single-use QR code and comparing a safety code. Require local authentication on the primary phone. Sign the new public keys and a versioned device list. The private identity key stays on the primary phone.
2. Begin with no shared topics or history. Approve visible topics explicitly for each device. Use independent encrypted sessions, per-device queues, expiry, replay protection and idempotent acknowledgments. Reject stale device lists. Require separate approval for employer-managed services.
3. Filter on the primary device **before encryption for linked devices**, including each queued retry. Exclude hidden contacts, topic names, messages, media, reply excerpts, previews, drafts, counts, search records, notifications, PINs and alternate-PIN state. Hold uncertain events for the phone to classify. Never send a complete transcript for the receiving UI to filter.
4. On hide, cancel queued work, end the grant and request local deletion without disclosing why. On loss, revoke the device, reject future sends, rotate affected sessions and require fresh pairing. No remote action can guarantee erasure of data a device already held.
5. Test a lost offline Mac, replayed pairing, an old signed roster, a hide during retry, moved messages, quotes, delivery after revocation, and absence of hidden names, counts and notifications. Review key recovery separately before enabling the feature.

## Provider references

[DigitalOcean plans](https://www.digitalocean.com/pricing/droplets) · [Transfer](https://docs.digitalocean.com/platform/billing/bandwidth/) · [Spend alerts](https://docs.digitalocean.com/platform/billing/spend-alerts/)

[Cloudflare storage behavior](https://developers.cloudflare.com/containers/faq/) · [Containers](https://developers.cloudflare.com/containers/platform/pricing/) · [Workers](https://developers.cloudflare.com/workers/platform/pricing/) · [Durable Objects](https://developers.cloudflare.com/durable-objects/platform/pricing/) · [R2](https://developers.cloudflare.com/r2/pricing/)

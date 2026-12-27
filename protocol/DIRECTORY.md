# Handles and public message requests

**Sprigs 0.3.8 · Go, Android, SwiftUI and connected browser**

An ordinary user creates a display name as before. No lookup is needed to chat by invitation. Each managed relay has a private namespace by default. A group of operators can explicitly join a shared namespace. One string such as @petra is unique inside it. There is no assumption that unrelated private services agree on that string. A shared namespace can span multiple servers and survive the loss of the founding domain.

## Client behavior

The connected Android and Apple clients use the same authenticated POST endpoint as the browser. They check the audience and current policy again before publishing. Lookups strip one optional leading @, reject non-ASCII input before folding case, and send an exact name. The UI distinguishes a self-reported display name from an answer tied to the previously resolved handle. An unverifiable envelope has no reply or invitation control. Each active profile polls for requests in the foreground after claiming or sending. Android excludes paused services and both hidden views. These introductions never create a chat, a system notification or an unread-chat badge.

The Android controls live in `androidApp/src/main/kotlin/messaging/android/Handles.kt` with protocol code in `shared/src/jvmMain/kotlin/messaging/client/Handles.kt`. The Apple interface is in `iosApp/Sources/HandleScreens.swift`. The shared Swift transport is in `iosApp/Sources/Relay/Handles.swift`. The [test record](../docs/TESTING.md) separates transport checks from native UI validation.

### Identifying the destination

The [relay report](MANAGED.md#relay-capabilities) lists participating origins before registration. For a successful remote lookup the response also supplies a display-only `homeOrigin` derived from the signed policy for the card’s `home` node. It is an optional assertion by the connected relay outside the owner signature. Never store it as part of the signed binding or follow it as a new destination. The verified home node ID determines whether the contact is local. Local and remote results explain which action the recipient permits and when a common relay is needed. Old servers may omit the origin. A closed or missing handle reveals no extra information.

### Interrupted requests

A 403 when sending to a selected handle invalidates the displayed result. It can reflect a changed revision or another refusal. A new lookup must verify the binding and show the audience again. The client never resends the draft merely because a lookup succeeds. An unexpected key or service change remains a separate verification failure.

To reply, re-read status, match the request ID and proof, check its lifetime, then verify and decrypt it. Save the exact signed envelope, any invitation code and the prepared route in encrypted client storage. An invitation becomes visible as a private request only after the send succeeds. A definite refusal triggers cancellation when the code is unclaimed. An ambiguous response leaves the original answer available for an explicit retry. Once delivery is confirmed, finish installation and dismissal without sending again. Retry while the original request is live. A deleted or expired request cannot authorize a new reply.

A local send stages the note, replay marker and reply route in one snapshot under the directory lock. A refusal discards that staged change. For remote delivery the initiating service commits the return route before forwarding. There is no cross-service transaction. Recipient and local-card indexes are derived from persisted state at startup and after commits. The file format is unchanged.

## Trust boundaries

- A display name is a label. A handle is a signed binding between a canonical name and a separately generated signing key. Neither authenticates a real-world person. The first claim is first-come, first-served under the selected service's admission policy. Reserve prominent names through controlled admission before widening enrollment.
- Open **My handle** in your profile or browser settings. Each client generates a P-256 signing key and a distinct P-256 inbox agreement key. Android stores them in the selected service entry in its encrypted profile. Apple uses an authenticated file with the installation’s device-only Keychain-backed file key. The browser uses its encrypted local profile. The public inbox does not reuse private conversation keys. Each device account can reserve one name. There is no release or reassignment endpoint. The original signing key, inbox key, device account and home node must agree to update its policy.
- **Closed** reserves the name. Ordinary lookup returns the same response as a missing name. **Connection requests only** permits a short introduction with a display name. **Public inbox** also permits the first message. Shared directories replicate the public record even when closed. A holder can close an inbox without giving away the name. Key loss currently requires a new identity and different handle.
- **Find by handle** resolves the exact name. In the browser the user can also type @petra in the existing code field. There is no approximate match or silent fallback into a different namespace. Each client verifies the owner signature and stores the highest accepted revision. A different owner, delivery key, account or home, a conflicting same-revision record or an older revision stops the flow. The clients pin the directory and their own route locally. The first lookup trusts the selected service for completeness and the initial answer. The browser trusts its serving relay to verify the registry and provide executable code. Compromise of that origin remains a serious threat.
- An admitted user of any participating relay can write to a public inbox without publishing a handle. Public refers to that network. Anonymous internet users cannot POST plaintext into a mailbox. A request permits one encrypted reply. Participants on the same service or in a [federated network](FEDERATION.md) may use that reply for a 15-minute invitation. Each person compares safety codes and approves before exchanging private messages. Without federation, a shared directory only permits introductions and one reply between services.

## Operating the service

Use the ordinary [private launcher](../relay/OPERATIONS.md) for a family installation. No directory flags, extra process or public domain are needed. In the console, **System → Handles** distinguishes local, primary, mirror and stale. A shared policy expiry warning appears with less than 30 days left. The relay takes a single-writer lock on its local data directory on Linux and macOS. Never put a second copy of a live writer on a different host.

For a shared directory, use independent machines with secure clocks. Keep root keys offline with different people. Relay node keys stay on their respective servers. Include at least one mirror outside the original operator, domain and hosting account. The same Go binary provides the service, signed publication, replication and offline commands. A node can be dedicated to the directory by closing user admission and isolating management.

### Create a shared namespace

The examples use a binary named `relay` in the current folder. Run each key command on the appropriate machine, in a private directory outside the web tree and Git. Each prints only the public key. Avoid sending the private files to other operators.

```sh
umask 077
./relay directory key -key node.key
./relay directory key -key custodian.key
```

Collect the public strings in A, B and C for three nodes and R1, R2 and R3 for three independent custodians. Replace the example hosts with your own trusted HTTPS origins. The first listed node has no special privileges unless explicitly selected as primary.

```sh
./relay directory create -file network.json \
  -nodes "$A=https://a.example.org,$B=https://b.example.net,$C=https://c.example.com" \
  -primary "$A" -roots "$R1,$R2,$R3" -threshold 2
```

For private messaging between relays, upgrade every node and add `-federation` to the creation command. Existing networks need a signed [policy update](FEDERATION.md#operator-setup). Confirm that all operators consent to the new traffic and metadata.

Each signer independently checks the exact public keys, origins, namespace, threshold and expiration against the agreed values. Pass only the resulting JSON file to the next signer. Each of two custodians runs the signing command on their own copy of the preceding signed file with their own key. Inspect the final quorum and compare the displayed initial root fingerprint via an independent channel before provisioning each machine.

```sh
./relay directory sign -file network.json -key custodian.key
./relay directory inspect -file network.json
```

Start the primary first, then the mirrors. Give each operator its own data, private node key, operator credentials and TLS material. Initialize a new network with fresh data. Never copy a local namespace over a shared one. Keep the operator port private.

```sh
./relay -managed -registration invite -operator-file private/operator \
  -data private/data -listen :8787 -admin-listen 127.0.0.1:8791 \
  -directory network.json -directory-key node.key \
  -cert fullchain.pem -key tls.key
```

Expose the correct TLS port in the signed origin. If fronted by a reverse proxy, preserve signed responses, request bodies and the Sprigs-Receipt header, exclude APIs from intermediary caching and protect TLS on each hop. Only literal 127.0.0.1 with an explicit port may use HTTP in test configurations. Inbound membership is invitation-only in this example. A node signing enrollment requests is responsible for controlling its own users.

### Renew or change addresses

The signed policy contains the current primary, authorized node keys and mirror origins. Default lifetime is 365 days. Begin renewal well before expiry. Build on the latest complete chain. To renew without changing addresses omit the nodes argument. To move a service, keep its key and include the complete updated node list. Review and sign the new file just as for initial creation. New custodians and old custodians must both meet their respective thresholds on a root change.

```sh
./relay directory update -file network.json -out next.json \
  -nodes "$A=https://new.example.org,$B=https://b.example.net,$C=https://c.example.com"
```

Restart the primary with the signed next file. Mirrors can discover the new chain from a surviving address. If every listed domain is lost, hand the signed file to each operator offline and restart with the new file. On existing nodes the stored root history must match the supplied history. A new node needs a verified bootstrap fingerprint. An arbitrary replacement domain cannot provide that trust by itself.

### Transfer the writer or recover from loss

1. Fence the original writer. Stop admissions and writes, keep the last consistent snapshot and compare sequence numbers across surviving copies. Do not leave an old writer active. A partition can otherwise produce conflicting claims.
2. Select the most recent authentic checkpoint. Copy the exact public snapshot from the successor’s `private/data/names/snapshot.json` or the public endpoint. A surviving copy may omit writes that had not replicated when the server failed. Reconcile differences before signing. Keep the original chain and a protected backup.
3. Propose a transfer. The signed change pins the digest of that checkpoint. The successor must hold the matching snapshot. In this example B survives as writer and C remains a mirror.

```sh
./relay directory update -file network.json -out successor.json \
  -primary "$B" -nodes "$B=https://b.example.net,$C=https://c.example.com" \
  -checkpoint final.json
```

4. Obtain quorum signatures and inspect the new file. Start B with its existing private storage and key and the signed successor policy. A new directory node can import a verified checkpoint once into empty storage with `-directory-import final.json`. This restores the public ledger only. Keep the existing private service data for membership, requests and delivery.
5. Check the version on C, resolve a known handle, send a test request and claim a new name. A missing custodian quorum freezes changes. There is no bypass key. Independently transferring a public directory does not recover the inboxes, private device keys or history of a lost service.

## Removing an operator

A local owner can pause a peer even while the signed directory still lists it. This excludes the peer from local reachability hints and directed operations. Anonymous public snapshots retain the shared record. Use [the emergency procedure](../relay/OPERATIONS.md#emergency-peer-isolation) for `directory update -remove-node`. Removing a node does not free its names for someone else. The signed history and existing bindings are preserved. See [limits by peer](../docs/RESILIENCE.md#implemented-safeguards).

## Protocol and limits

The same-origin endpoint `POST /v3/names` requires one active X-Device session and JSON. Operations are status, claim, lookup, send, dismiss and block. Exact fields and signed byte order are defined by [Go](../relay/names_inbox.go) and [Web Crypto](../relay/ui/wire.js). Requests are capped at 8 KiB. Only a service’s own admitted device may mutate its account. Names match `[a-z][a-z0-9_]{2,23}` excluding reserved service names. The UI strips the @ prefix and lowercases ASCII input.

A signed card binds the network, name, stable home relay key, pseudonymous account reference, owner public key, inbox key, policy and strictly increasing revision. The reference is a domain-separated HMAC of the authenticated device identifier. Operators never exchange bearer sessions. The writer admits one winning claim under a lock, signs the resulting snapshot and saves it with a synchronized temporary file, atomic rename and directory sync.

The shared endpoint `GET /directory/v1/snapshot` returns the signed chain and public book. Local mode does not expose it. The offline Ed25519 quorum signs consecutive root versions with prior-policy digest, expiration, network, node keys and role assignments. The online primary signs a complete ledger with a monotonic revision and a maximum 72-hour lifetime. It refreshes during the last 24 hours. Every 30 seconds mirrors check the primary and rotate through other witnesses. ETags suppress unchanged transfers. Clients never derive network destinations from user input. An expired or unverifiable book cannot authorize new lookups. A mirror is eventually consistent. A first lookup immediately after registration may need a retry.

Node-to-node POSTs to `/directory/v1/forward` bind the policy digest, sending and receiving node, account, operation, expiry and payload. The recipient signs a receipt for the exact request and result. Only nodes named in the policy can forward. Redirects are rejected. The envelope uses ephemeral P-256 ECDH, HKDF-SHA-256 and AES-GCM with authenticated routing fields. The sender signs those fields and the ciphertext. Recipient-side verification precedes display. A request never opens a private mailbox. Signed responses confirm service handling only.

Incoming requests last up to 24 hours, with at most 40 pending per device. A reply is allowed once while the original request is live. The originating relay commits the digest of the signed request fields and the expected response route before forwarding. It atomically persists the consumed state with the first accepted reply and retains it through the request’s expiry. Identical retries before consumption are safe. A changed request under the same ID or retry after consumption is refused. Repeating an already delivered note cannot restore a dismissed copy. A reply accepted while the parent was live may arrive later. Clients retain the expected sender key, source account and home for the reply’s own lifetime, bounded by 24 hours plus one minute of clock tolerance after parent expiry. Expired expectations are pruned on the next send. The relay enforces single use. Replacing it with an old backup can also restore old authorizations. Blocking targets both the sender’s public inbox key and their originating account in this queue. A new identity can evade it. The implementation limits sends, lookups, writes, pending replies, replay markers and total storage entries. It stores up to 20,000 cards per directory with a 32 MiB transfer limit. These bounds are not throughput guarantees. The registry rewrites a full snapshot on mutation. Use admission controls and network-level request limits.

## Evidence and outstanding work

Run `go test -race ./...` in relay and `TEST_RELAY=./build/continuity/relay node scripts/directory.cjs` from the repository after building the Go binary and installing Playwright and Chromium. Tests exercise concurrent claims, tampering, stale versions, owner authorization, receipt checks in real delivery, blocking, quorum transfer and an old mirror after the first writer shuts down.

Review unresolved issues before public use. They include lost user keys, handle disputes, namespace squatting, registration abuse, domain changes at a browser origin, consistency under partitions, large snapshot costs and independent review of the protocol. There is no global namespace launch, third-party root operator, direct messages across unrelated providers, signed audit log with public witnesses or audited end-to-end recovery in this build. No outside service or account was created.

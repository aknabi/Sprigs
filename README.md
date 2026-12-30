# Sprigs

Sprigs is an open-source messaging app with end-to-end encryption for one-to-one and group chats. You can run it on your own server. **Each person or group has a Main conversation and separate topics you can name.**

Say you and Petra are planning drinks, trading job leads and catching up. Keep everyday hellos in **Main**, pick a date in **Drinks** and share vacancies in **Job hunt**. Each topic remembers its messages, drafts and unread count. Select Petra to resume your latest draft, jump to the newest unread message or return to Main when you're caught up.

[Open Sprigs](https://relay.sprigs.net/ui/) · [iOS and Android](#ios-and-android) · [Federation](#relay-federation) · [Security](#security) · [Repository map](#repository-structure) · [Try it locally](#try-it-locally) · [Run a relay](#run-your-own-relay) · [User guide](docs/CONNECTED.md)

> **Alpha software.** Use invented names, messages and files. Sprigs still needs independent security review. [Read the current limits](#security).

![The Sprigs browser inbox showing a group chat and its topics](docs/screens/connected.png)

## Project goal

Make private messaging easy to use and possible to run independently. A family, club or company should be able to host its own service and keep talking even if the original Sprigs service goes away.

- **Choose who can reach you.** Create a profile on your device. You don't need a phone number or a public @handle. Both people must approve a private chat. Joining the same group gives members no automatic access to each other's private inboxes.
- **Keep message contents private.** Apps encrypt messages and attachments before sending them. The keys used to read them stay on participants' devices.
- **Keep parts of your life apart.** Use separate profiles with their own identity, contacts and private notes. Invite people by QR code, link or a [reusable invitation](docs/CONNECTED.md#invite-by-qr-code-or-link) you can revoke.
- **Choose where messages travel.** Use a service you trust or host one yourself. Independent services can agree to exchange messages so friends can stay on their own services.

## How Sprigs works

A **relay** is a server that holds encrypted messages until the recipient comes online. One relay is enough for a whole community. The browser app comes with it, so you can try Sprigs without installing a phone app.

```mermaid
flowchart LR
    A["Alex's app"] <-->|Encrypted messages| R["Home relay"]
    R <-->|Encrypted messages| B["Petra's app"]
    R <-->|Optional federation| S["Another relay"]
    S <-->|Encrypted messages| C["Lea's app"]
```

When Alex sends Petra a photo, Alex's app encrypts it, the relay stores it and Petra's app decrypts it. The relay can see delivery details such as timing and size. Each person checks their own relay for messages and notifications.

## The default Sprigs relay

You can try Sprigs without running a server. Open the [sprigs.net web inbox](https://relay.sprigs.net/ui/) or enter `https://relay.sprigs.net` as the **Delivery service** in a native test build. Follow the registration steps shown for your device. If you're waiting for approval, return in the same browser profile. Once approved, use **Connect** to invite someone.

The default relay is a pilot. It currently offers browser notifications and connects people registered on that relay. Its @handles are local, and it has no federation partners. Check **How does this service work?** before joining or **Settings** afterward for [current capabilities](docs/CONNECTED.md#check-a-relay-before-joining).

You can also [host your own relay](#run-your-own-relay). It can run independently of sprigs.net, including its own sign-up rules and invitations. If a relay goes offline, chats that depend on it can stop. Other relays do not automatically take over its inboxes. See [how to reconnect](docs/CONTINUITY.md).

## Relay federation

**Federation lets people on different relays chat while each stays registered with their own service.** Suppose Alex uses a community relay and Lea uses one run by her club. If the operators have enabled federation together, Alex can find Lea by her @handle, exchange invitations and send encrypted messages and files across both services.

1. Lea enables connection requests for her handle. Alex chooses **Find by handle**, checks Lea's relay address and chooses **Ask to connect**.
2. Lea opens **Message requests** and chooses **Invite to private chat**. Alex opens the invitation. Both compare safety codes over a trusted channel and approve.
3. Alex's relay forwards encrypted messages to Lea's relay for delivery. Each operator controls who can join their service, how long queued messages stay there and which notifications it supports.

**For operators**, federation is off by default. Participating relays must agree on a signed directory listing their addresses and public keys, enable private chat in that shared policy and exchange traffic over HTTPS. A shared directory alone can allow introductions and a single reply. Ongoing chat requires federation. Handles are unique within their directory, so always check the service shown with a result.

[Try two relays locally](protocol/FEDERATION.md#local-rehearsal) · [Follow the connection walkthrough](docs/CONNECTED.md#chat-with-petra-on-another-relay) · [Configure federation](protocol/FEDERATION.md#operator-setup) · [Manage relay trust and abuse](docs/RESILIENCE.md)

## iOS and Android

We plan to submit the official **Sprigs** apps to the **Apple App Store** and **Google Play** after testing and security review. Store releases are pending. Today you can [build the test apps](#build-the-apps) or [add the web inbox to your Home Screen](docs/WEB-PUSH.md).

Both native apps support private and group chats, topics, attachments and optional notifications. The iOS app uses SwiftUI and the Android app uses Jetpack Compose. Android also has a separate PIN-protected hidden inbox. That feature is still pending on iOS. Notification delivery depends on the relay, device permissions and platform setup.

## Security

- **Verify the person.** A display name or @handle helps you find someone. Compare all eight groups of the safety code in person or on a trusted call before you approve a connection. Stop if anything differs.
- **Know what the relay sees.** Message and file contents are encrypted on the sending device. Operators can still observe delivery times, sizes and routing information. In a federated chat, both relays handle that traffic. Browser users also trust the host to deliver the app code.
- **Understand the chat type.** Ordinary direct chats lack forward secrecy. If a long-term key is compromised, earlier messages may be at risk. Builds with Message Layer Security (MLS) use it by default for new groups on one relay. Cross-relay groups depend on the owner's device to forward messages.
- **Protect your device.** Joining or creating an MLS chat disables profile transfer. There is no supported recovery after losing that device. Clearing browser data can also erase keys and history.

Sprigs is in alpha and still needs independent security review. Use test data only. Read the [internal security review](docs/SECURITY.md) and [test results](docs/TESTING.md) before running a pilot.

<a id="repository-components"></a>

## Repository structure

Sprigs is a **polyglot monorepo**. A *monorepo* keeps several related projects in one Git repository. *Polyglot* means those projects use multiple programming languages. Here, one change can update a message format, the clients that read it and the tests that check they agree. Each project still has its own build tools.

For a first change, pick the part you want to work on. You can [run the relay and browser inbox](#try-it-locally) with Go, Bash and OpenSSL without installing Rust or either mobile toolchain. If you want to change the live inbox, start in [`relay/ui/`](relay/ui/). Use [`web/`](web/) for the offline demo. The [information website](https://sprigs.net/) is maintained separately and publishes the manuals from this repository.

| Component | What it does |
| --- | --- |
| [Web client and dashboard](relay/ui/) | The browser inbox lets people connect, chat and manage topics. A separate dashboard lets operators approve devices, issue invitations and check usage. |
| [Go relay](relay/) | Registers devices, queues encrypted messages in SQLite, stores encrypted files and serves both web interfaces. Supports optional notifications and federation. |
| [Shared Kotlin code](shared/) | Provides the Kotlin Multiplatform inbox model for the demos and messaging code for Android. Apple builds also link the sample framework. Swift and JavaScript implement their own connected inboxes. |
| [Android](androidApp/) and [Apple](iosApp/) | Provide native interfaces with Jetpack Compose on Android and SwiftUI on iOS and macOS. Handle local storage, device security and notifications. |
| [Rust messaging engine](engine/) | Implements Message Layer Security (MLS) for supported chats. Native apps use it directly and browsers load a WebAssembly build. It lets group members chat while the owner is offline. |
| [Offline demo](web/) | Runs sample conversations in a browser using Kotlin/JS. For real message delivery, use the web client in `relay/ui`. |
| [Deployment](deploy/) and [scripts](scripts/) | Package the relay, start local services, build clients and run tests. |
| [ESP32-P4 prototype](firmware/esp32p4/) | Tests a small mailbox index in C on a development computer. |
| [Protocol](protocol/) and [docs](docs/) | Describe how clients exchange data, how to operate the service and what has been tested. |

### Component dependencies

Solid arrows point from a library to the apps that use it. Dashed arrows show which apps talk to the Go relay. The Rust engine runs on each device for Message Layer Security (MLS) chats.

```mermaid
flowchart TD
    K["Shared Kotlin code"] --> D["Offline demo"]
    K --> A["Android"]
    K --> I["iOS and macOS"]
    E["Rust MLS engine"] --> A
    E --> I
    E --> W["Browser inbox"]
    A -.-> R["Go relay"]
    I -.-> R
    W -.-> R
```

The relay serves the browser inbox and dashboard. The offline demo runs entirely in the browser. See the [engineering guide](docs/ENGINEERING.md#working-in-the-monorepo) for build commands, test coverage and how to change a protocol across clients.

## Try it locally

Start with two people on one computer. You'll need Git, Bash, Go 1.26 or later, OpenSSL and a current browser. The first build downloads Go dependencies.

```sh
git clone https://github.com/aknabi/Sprigs.git
cd Sprigs
bash scripts/mobile-relay.sh
```

Leave the terminal running. This starts the relay and browser inbox together. Registration is open on this computer, so keep the service on the loopback address.

1. Open [the local inbox](http://127.0.0.1:8789/ui/) in **two separate browser profiles** or two different browsers. Two tabs in one profile share an identity.
2. Enter **Alex** in one and **Petra** in the other. Choose **Continue** in each.
3. As Alex, choose **Connect → Invite someone**. As Petra, choose **Connect**, paste Alex's invitation code and select **Request connection**.
4. Compare the full safety code on both screens. With a friend, compare in person or on a trusted call. Only if the codes agree, select **Codes match · Accept** on both sides.
5. Send a hello in **Main**. Open the chat header, choose **+ New topic**, enter **Drinks**, select **Create topic** and send “Still on for Thursday?” On the other side, open the chat header and choose **Drinks** to see it.

Press **Ctrl+C** to stop the relay. The same command restarts it. The relay keeps test data in `build/phone-delivery/`. Each browser profile holds its own keys and history. Clearing site data can erase access to that identity.

**Next, try a group.** The quick start above supports ordinary chats. For groups that work while the owner is offline, [build the browser engine](docs/FOUNDATION.md#build-from-a-checkout) before starting the relay, then choose **New group** and leave **Chat while the owner is offline** on. The owner invites approved contacts and each invitee chooses **Join group**.

## Run your own relay

To try the administrator experience locally, install Docker Engine 28+ with Compose 2.24.4+ and run these commands from the repository root. This uses a separate data volume and different ports from the quick start.

```sh
cd deploy
bash sprigs start
bash sprigs token
```

Open the [private dashboard](http://127.0.0.1:8791/admin), enter the admin access key printed by the second command and follow the setup wizard. Keep that key private. Give members invitations from the dashboard. Open [the member inbox](http://127.0.0.1:8790/ui/) in a separate browser profile. Run `bash sprigs stop` from `deploy/` when finished.

For an internet-facing pilot, follow the [Docker and DigitalOcean guide](deploy/DEPLOY.md) for HTTPS and private dashboard access. The [administrator guide](docs/ADMINISTRATION.md) covers passkeys, roles and approvals. The [operations guide](relay/OPERATIONS.md) covers sign-in options, usage limits and recovery.

The default relay supports [automatic deployment from GitHub](deploy/DEPLOY.md#automatic-updates-from-github). Once enabled, each push to `main` must pass all six checks before the relay can update.

## Build the apps

| Goal | Start here |
| --- | --- |
| Run a connected browser on Windows, Linux or macOS | [Local setup](#try-it-locally) or [Home Screen and notification setup](docs/WEB-PUSH.md) |
| Build Android | [Android setup](docs/ENGINEERING.md#android) and [Rust targets and build commands](docs/FOUNDATION.md#build-from-a-checkout). Use JDK 17, SDK 36, Build Tools 35.0.0 and NDK 27.3.13750724. |
| Build iOS or macOS | Use a Mac with Xcode, XcodeGen, JDK 17 and the [Apple build prerequisites](docs/ENGINEERING.md#ios-and-macos). Run `bash scripts/apple-build.sh ios` or `bash scripts/apple-build.sh macos`. |
| Explore the offline browser demo | With JDK 21, Node.js 22+, npm and Python 3, run `npm ci --ignore-scripts`, then `npm run build` and `python3 -m http.server 3000 --bind 127.0.0.1 --directory build/web`. Open [the demo](http://127.0.0.1:3000/). |

For a first contribution, read the [engineering guide](docs/ENGINEERING.md) and [test guide](docs/TESTING.md). Run these checks from the repository root with Node.js 22+ and Go installed.

```sh
npm ci --ignore-scripts
node scripts/chat-rules.mjs
(cd relay && go test ./...)
```

Keep real messages, private keys, live server settings and personal data out of commits, screenshots and public reports.

## Release notes

**0.4.0-alpha.1** starts with fresh client profiles and a fresh relay data directory. Keep older data separate. Apple builds and real-device delivery still need validation. See the [release setup and compatibility guide](docs/FOUNDATION.md).

<details>
<summary>More guides, design papers and test results</summary>

- **Using Sprigs** · [Android and demo guide](docs/USER-GUIDE.md) · [Deutsch](docs/BENUTZERHANDBUCH.md) · [Handles and requests](docs/CONNECTED.md#handles-and-message-requests) · [Chat across relays](docs/CONNECTED.md#chat-with-petra-on-another-relay) · [Temporary alerts](docs/CONNECTED.md#notifications-and-temporary-alerts)
- **Hosting** · [Cost calculator](docs/Hosting.xlsx) · [Push providers](docs/PUSH.md) · [Relay review](relay/REVIEW.md) · [Federation risks](docs/RESILIENCE.md) · [Emergency isolation](relay/OPERATIONS.md#emergency-peer-isolation) · [Service continuity](docs/CONTINUITY.md)
- **Design** · [Illustrated white papers](docs/index.html) · [Design PDF](docs/Design.pdf) · [Editable design](docs/Design.docx) · [Platform choices](docs/PLATFORMS.md) · [Roadmap](docs/MVP.md) · [ESP32-P4 prototype](firmware/esp32p4/README.md) · [LoRa research](docs/papers/lora.html)
- **Development** · [Relay](relay/README.md) · [Device protocol](protocol/MANAGED.md) · [Directory](protocol/DIRECTORY.md) · [MLS protocol](protocol/FOUNDATION.md) · [Code review](docs/CODE-REVIEW.md) · [Branding and languages](docs/ENGINEERING.md#branding-and-languages) · [Build the papers](scripts/whitepapers/README.md)

</details>

## License and attribution

Copyright © 2026 Bbug BV

Software is licensed under [Apache 2.0](LICENSE). Original documentation and artwork use [CC BY 4.0](LICENSES/CC-BY-4.0.txt). Credit **Sprigs contributors** and preserve applicable [notices](NOTICE). Commercial use and independent forks are welcome. See the [contribution terms](LICENSING.md) and [third-party credits](docs/DEPENDENCIES.md).

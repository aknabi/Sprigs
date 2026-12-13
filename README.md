# Sprigs · prototype

Select a person or group to resume your last draft, jump to the newest unread message or open **Main**, in that order. Each **topic** has its own history, draft and unread count. The project is organized for one Git repository with independent app, relay and firmware builds.

**Use sample data only.** The browser runs a local simulation. Anyone using the demo can switch identities. Reloading clears all changes. The test runner can exchange synthetic events through a development relay. The application does not yet provide real identity, private transport or end-to-end encryption.

## Start here

- [Try the demo](docs/USER-GUIDE.md) · [Deutsch](docs/BENUTZERHANDBUCH.md)
- [Build plan](docs/PLAN.md) · [Technical guide](docs/ENGINEERING.md)
- [First-party security audit](docs/SECURITY.md) · [Verification record](docs/TESTING.md)
- [Development relay](relay/README.md) · [Mailbox protocol](protocol/README.md) · [ESP32-P4 plan](firmware/esp32p4/README.md)
- [Full product design](docs/Design.pdf) · [Editable design](docs/Design.docx)

## Run in a browser

Use a JDK 21 installation, Node.js 22+, npm, Bash and Python 3. From the project root run

```sh
npm ci --ignore-scripts
npm test
npm run build
python3 -m http.server 3000 --bind 127.0.0.1 --directory build/web
```

Open [the local app](http://127.0.0.1:3000/). Use localhost or HTTPS for the browser UUID API. The browser build uses a pinned Kotlin compiler and the common Kotlin sources. No Android SDK, Xcode or relay is required for this demo.

## What runs

| Component | State |
| --- | --- |
| Shared Kotlin | JVM scenario tests and browser build verified |
| Browser | Responsive English and German demo with test identities and two sample profiles |
| Android and iOS | Compose and SwiftUI starter sources. Native SDK builds and device testing outstanding |
| Go relay | Independent test spool, loopback HTTP. Linux container tested, cross-builds produced |
| ESP32-P4 | Target specification and contract test only |
| Secure production delivery | Planned. See the [security gates](docs/SECURITY.md) |

## Git and identity

The default branch is `main`. No hosting account, app registration, remote or license has been selected. Do not publish private materials or sign a release until the project owner chooses distribution terms and production identifiers. Rename the app with [one display-name setting](docs/ENGINEERING.md#branding-and-languages). **Sprigs** is the provisional display name. **Sprigs Messenger** is the proposed store listing name. Neither has been reserved or cleared for trademark use.

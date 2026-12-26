# Sprigs · Deploy your relay

**Fresh installation for 0.4.** Use a new local data directory or Docker volume. The relay refuses a previous `spool.json`. Keep that directory intact for its original binary. There is no in-place conversion. One writer owns `mail.sqlite`. Stop it before copying the entire private directory, including WAL and SHM files when present, registry, secrets, ledgers and media. Never copy a running database by itself. Restore into an empty isolated directory with matching keys. The [MLS test guide](../docs/FOUNDATION.md) explains the optional module, enrollment and recovery limits. Budget up to sixteen stored objects per 8 MiB MLS file.

**Private pilot · 0.4.0-alpha.1 · Docker packaging revision r8**

One container runs the relay, web client and private setup wizard. The server stores its own identity in a persistent Docker volume. You can use a domain you control without any Sprigs account or registry. Use invented names, messages and attachments during this pilot.

## Choose a starting point

| Goal | What you need | First command |
|---|---|---|
| Try it on your computer | Docker and the deployment ZIP | `bash sprigs start` |
| Host a small group | Fresh Ubuntu 24.04 x86-64 Droplet and a domain | `bash droplet IP` |
| Use your own server | Docker, public DNS and TCP 443 | `bash sprigs start --https` |

Open the **Sprigs-Deploy** folder from a trusted copy of the deployment ZIP in a terminal. Verify the ZIP against a separately obtained release checksum. The included image checksum checks the transfer. Anyone able to change both files could replace the image.

### Try it locally

Use Bash and a current Docker installation running Linux containers on x86-64. Use Engine 28 or newer for loopback isolation and the Compose plugin v2.24.4 or newer. Check `docker version` and `docker compose version`. On an ARM Mac or Raspberry Pi use the source instructions below.

```sh
bash sprigs start
bash sprigs token
```

Open [the private console](http://127.0.0.1:8791/admin). Paste the output of `bash sprigs token` into **Admin access key**, choose **Unlock** and follow the three steps. Store the token in a password manager. It grants control over people and settings. Give a member an invitation, never this token. After launch, open [the local inbox](http://127.0.0.1:8790/ui/) in a separate browser profile.

Local mode stays on this computer. Choose a separate host for the public pilot. A local test does not turn into a public relay. Stop a local rehearsal with `bash sprigs stop` before opening a Droplet tunnel on the same laptop.

### From the Git checkout

Run `cd deploy` and use the same `bash sprigs start` command. With no bundled image, `bash sprigs prepare` builds from `../relay/Dockerfile` for the Docker host. It needs access to the Go builder image and modules. Use `bash sprigs update` to rebuild after a source change. For the prebuilt Droplet installer, use the ZIP or run `bash scripts/deploy-package.sh` at the repository root on the [reviewed Linux build host](../docs/DEPENDENCIES.md) and extract `build/deployment/Sprigs-Deploy.zip`.

## Set up a DigitalOcean Droplet

**Recommended for a first pilot.** Pick a fresh, dedicated Ubuntu 24.04 LTS x86-64 Droplet with an SSH key. Start with one shared vCPU and 1 GiB RAM for ten test devices. This is a starting configuration. Actual capacity depends on activity and attachments. Check [current prices](https://www.digitalocean.com/pricing/droplets) and set provider billing alerts.

1. Choose a region near your group. Use your own SSH key with root access. The optional `cloud-init.yaml` can be pasted as user data to preinstall prerequisites. It contains no secrets. The installer can install them without user data too.
2. Attach a [cloud firewall](https://docs.digitalocean.com/products/networking/firewalls/) allowing inbound SSH on TCP 22 only from your admin address and TCP 443 from the internet. Keep default outbound access for package downloads, DNS and certificates. Leave 80, 8790 and 8791 closed. Docker port publishing can bypass host firewall rules.
3. Create an A record for a name such as `chat.example.org` pointing at the Droplet IPv4. Use your real domain. Add AAAA only if IPv6 reaches this host too. With Cloudflare select **DNS only**. Wait for public DNS before launching.
4. On your computer, use Bash, OpenSSH, tar and sha256sum or shasum. Run the following in the deployment folder, replacing the example address.

```sh
bash droplet 192.0.2.43
```

Compare the SSH fingerprint with the one in the DigitalOcean web console before trusting it. For an Ed25519 host key, run `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` in that console. If you use a custom key, add it to your SSH agent first.

The helper waits for cloud-init, copies only installation files to `/opt/sprigs`, verifies the image, installs prerequisites, starts Docker and opens a private SSH tunnel. The Droplet creates the admin access key (also called the operator token). Keep the terminal open. Visit [the console on your computer](http://127.0.0.1:8791/admin) and paste the key into **Admin access key** to unlock it. **Ctrl+C** closes the tunnel. The relay keeps running. Reconnect with `bash droplet connect 192.0.2.43`.

### Optional creation with doctl

If you have [doctl](https://docs.digitalocean.com/reference/doctl/) authenticated locally and a registered SSH key, replace the example name, region and key ID in `bash droplet create cedar nyc3 12345678`. Type **CREATE** only when ready to purchase the `s-1vcpu-1gb` plan. This provisions one server, then runs the installer. Configure DNS and the firewall separately. If SSH fails, retry using the existing IP. Check your account before retrying creation. Billing continues until the Droplet is destroyed.

## Choose your address and access

**1 · Relay address** Give your relay a familiar name. On a server enter only the hostname, without a scheme, port or path. Read and accept the certificate terms if you control that domain. Public certificate logs disclose the name. The screenshots use a private test certificate and an example hostname that cannot receive a public certificate.

![The private wizard asks for a display name and the hostname you control.](../docs/screens/deploy-domain.png)

**2 · Access & limits** Leave **People with an invitation** selected for a small group. Each device needs a separate one-use invitation. Choose **People I approve** to review incoming requests yourself. Verify a requester through a channel you already trust.

![The pilot starts with ten devices and seven days of retention.](../docs/screens/deploy-access.png)

## Review and invite someone

Open **Storage, traffic and services** only if you want to change the defaults. The default 512 MiB attachment store holds at most 8,192 files of up to 8 MiB each. Allow disk space for messages, logs and backups as well. The example review shows a larger store and an optional outbound warning.

![The final review lists the address, access, storage and optional services before launch.](../docs/screens/deploy-review.png)

**3 · Review** Check the spelling of the domain. The address, file store, hard download allowances, federation and custom provider files are fixed for this installation. Go back to change them before choosing **Start relay**. The private setup closes. You can still change access, device count, retention and the outbound warning in the console.

1. For HTTPS, open `https://chat.example.org/ui/` using your real domain. The first connection triggers automatic certificate issuance. Retry after a short wait if necessary. Do not bypass a certificate warning. Check `/healthz` and `/v3/capabilities` on the same host. On the chat hostname, `/admin` should return 404.
2. If you chose invitations, select **Overview → Create invitation → Create code**. Send a separate invitation code and the service address privately to each person. If you chose manual review, [match each request code](../docs/APPROVAL.md). A second browser profile makes a second independent device.
3. Enroll both devices. Exchange a contact invitation, compare safety codes over a trusted channel, approve and send a test message. Relay access alone does not grant anyone permission to chat.
4. Lock the console and close the tunnel. Keep the operator token out of URLs, screenshots, support logs and chat messages.

## Sign in from an iPhone

After the private setup, choose **Set up passkeys**. Keep the default private mode to use localhost over SSH. For easier phone access, point another DNS name such as `manage.example.org` to this Droplet, select **Enable iPhone access** and enter the separate name. This explicitly makes a sign-in page public on HTTPS. Keep 8791 private. Choose a stable address. The passkeys bind to it.

![A separate HTTPS name lets an iPhone reach the dashboard on port 443.](../docs/screens/admin-connect.png)

1. Choose **Get setup link**. Scan the QR code with the iPhone Camera and open it in Safari within ten minutes. Keep it private.
2. Create and confirm a passkey. Save the one-use recovery code offline. The original token stops unlocking the console. Preserve its file in the Docker volume.
3. Bookmark your dashboard address ending in `/admin`. Open **Administrators** to add people, authorize other devices, review sessions and replace recovery codes. Keep a second owner or an independent backup passkey.

**Phone-only option.** From an iPhone SSH app, run `cd /opt/sprigs` and `bash sprigs phone` on a prepared HTTPS deployment. Follow the prompts and open the one-use link in Safari. On a new server this uses the default pilot settings. Existing settings stay unchanged. See the [iPhone and recovery guide](../docs/ADMINISTRATION.md) before enrollment.

## Keep the pilot affordable

On a Droplet, log in with `ssh root@192.0.2.43` and run `cd /opt/sprigs` before using server commands. The helper uses one Docker project named `sprigs` and one volume named `sprigs_data`. Keep the original folder, including its hidden `.mode` file. Only one relay should write the volume.

| Control | Effect |
|---|---|
| 10 devices and 32 connections per device | Pending and suspended devices count. Raise the limit deliberately in **Access & limits**. |
| Seven days of retention | Reducing retention can expire stored attachments immediately. Older envelopes keep their original expiry. |
| 50 GiB monthly file downloads | A hard cap on reserved encrypted downloads and outbound file transfers. Interrupted transfers still count. A waiting file can delay a mailbox. |
| Monthly outbound target | Optional warning at 90%. It starts off. Compare the estimate under **Usage details** with the provider’s bill. |
| Directory downloads | With federation enabled, the default hard snapshot allowance is 10 GiB per month. Exhaustion can delay updates. |

Meters reset by UTC calendar month. Zero disables the corresponding monthly cap or warning. None of these settings caps your total hosting bill. Monitor CPU, memory, disk, queue depth, service latency and provider bandwidth over several busy periods.

**Scaling up.** If the server stays busy, make and verify a backup first. Plan downtime, stop Sprigs, shut down cleanly and resize in DigitalOcean. Keep the disk size unchanged when increasing CPU and RAM if you want to shrink again later. A permanent disk expansion limits future downsizing. Start Sprigs, test the original address and review application limits separately.

### Optional services before first launch

For browser alerts alone, skip these files. After launch, select **Manage alerts → Enable browser notifications** in the [dashboard](../docs/WEB-PUSH.md). Back up again to protect the generated key. For federation, provision a [signed directory](../protocol/DIRECTORY.md) with [federation](../protocol/FEDERATION.md) enabled, the exact HTTPS origin and matching node key. Put `network.json` and `node.key` in `integrations/`. For a custom gateway, provide [push.json and provider files](../docs/PUSH.md) there, using container paths under `/integrations/`. The Droplet helper never uploads your credentials.

On a standard rootful Droplet use owner `65532:65532` and mode `0600` for those files. Permit that UID to traverse the directory. Adapt ownership for user namespaces on rootless hosts. The mount is read-only. Reopen the wizard after putting files in place. Only detected options appear. Invalid files prevent activation. Secure separate offline copies.

### Open invitations in the app

Invitation links work in any browser without setup. To open them in your signed iOS, macOS or Android app, the relay and the app must name each other.

1. Create `integrations/app-links.json` with only the apps you publish. For Apple, use the team ID and bundle ID. For Android, use the package name and the SHA-256 fingerprint of the signing certificate. With Play App Signing, copy the fingerprint from the Play Console.

```json
{
  "apple": ["ABCDE12345.org.example.app"],
  "android": [{"package": "org.example.app", "fingerprints": ["AA:BB:…"]}]
}
```

2. Restart Sprigs. The relay then serves `/.well-known/apple-app-site-association` and `/.well-known/assetlinks.json`. Both cover the invitation path only. A relay started by hand uses `-app-links FILE` with `-public-url`. An invalid file leaves links in the browser and logs one line.
3. Build Android with `-PsprigsRelay=https://your.address`. For Apple, set `SPRIGS_RELAY_HOST` to your host name. Set `SPRIGS_PUSH_ENTITLEMENTS=Links.entitlements` for iOS or `SPRIGS_MAC_ENTITLEMENTS=MacLinks.entitlements` for macOS, and sign with a provisioning profile that allows Associated Domains.

Apple and Google cache these files, so a change can take days to arrive. If an app doesn’t open, the link still works in the browser. Test on real devices before you rely on it.

## Back up and restore

Run a manual backup after setup. Docker needs to be running. Use Python 3 and GnuPG on the host. Leave free space for several copies of the volume. Temporary files include plaintext secrets. Use private, encrypted disk space and keep the deployment folder private.

```sh
bash sprigs backup
bash sprigs verify backups/sprigs-YYYYMMDDTHHMMSSZ.gpg
```

Use the actual filename in `backups/`. The backup pauses delivery briefly, copies the stopped volume, restarts the relay, then encrypts and verifies the archive. It includes the operator token, certificates, directory state, device registry and queued data. It cannot restore chat history held only on clients. Keep the generated `backup.key` in a secure place off the host, separate from the encrypted archives. Keep private copies of `integrations/` and the deployment release separately. Never commit them to Git.

On a Droplet, after securing the first backup, run `bash schedule-backups` in `/opt/sprigs` to enable the optional systemd timer. It runs at 03:15 UTC and can catch up after downtime. It retains the latest seven verified daily archives locally, plus manual copies. Monitor the job with `journalctl -u sprigs-backup.service`. Arrange an off-host copy and test it. Use `bash schedule-backups disable` to stop scheduling.

### Recover to a fresh host

1. Fence off the old host and keep public traffic away from the replacement. Restrict outbound access to peers and push providers during recovery. Use the same software version and original domain.
2. From your laptop run `bash droplet prepare NEW_IP` to stage a replacement without starting it. For another Docker host, extract a fresh deployment folder and use `bash sprigs prepare`. Do **not** run the normal installer or start command before restoring.
3. Securely transfer the archive, private `backup.key` and any integration files. On the new host in the deployment directory run the following, substituting the archive path.

```sh
chmod 600 backup.key
bash sprigs verify /private/backup.gpg
bash sprigs restore /private/backup.gpg
bash sprigs start
```

If passkeys were active, restore also prompts for an owner recovery code valid when the backup was made. Keep dated codes offline. The restore tool checks this code separately from GPG decryption. Review restored administrators, work bindings and passkeys before reconnecting.

Restore requires an unused Docker project. It checks the archive and operator identity and leaves the container stopped until the last command. Reconnect privately. Reconcile revocations, outstanding tickets and [peer isolation](../docs/RESILIENCE.md) before redirecting DNS or admitting traffic. A backup can revive an old ticket. Keep the old writer offline.

## Automatic updates from GitHub

This optional pipeline targets the existing **relay.sprigs.net** Ubuntu x86-64 Droplet. Other installations keep their manual update process. Every push to `main` runs the [complete workflow](https://github.com/aknabi/Sprigs/actions/workflows/check.yml). The Linux, Android, iOS, macOS and two MLS jobs must all succeed on the same revision. A failed or cancelled check prevents deployment. Pull requests and other branches cannot deploy. **Run workflow** on `main` repeats all the checks before deploying.

### Enable once from your Mac or Linux computer

Use a trusted checkout, the GitHub CLI (`gh`) signed in as an administrator of `aknabi/Sprigs`, and the computer you used for the original Droplet setup. On macOS you can install the CLI with `brew install gh`. Run `gh auth login` if needed. You need a working SSH connection to the Droplet as root with its host key already verified, a healthy HTTPS relay in `/opt/sprigs` and enough disk for backups and Docker builds. GitHub-hosted runners also need to reach SSH on port 22. If you restrict SSH to your own IP, keep that protection and arrange a trusted runner network first. Keep DNS pointing directly to the Droplet.

From the repository root, replace `DROPLET_IP` with the IP used for the original install.

```sh
bash deploy/enable-actions DROPLET_IP
```

The helper verifies HTTPS and the host key over your existing SSH connection. It creates a GitHub **production** environment restricted to the main branch and stops if existing rules conflict. It installs a fixed updater and container recipe on the server. It takes an initial backup if the backup key is missing. Expect a brief interruption. It generates a dedicated SSH key, installs its public half with a forced command and no forwarding, tests the connection and stores the private key and pinned host key as environment secrets. It enables the repository variable `SPRIGS_AUTO_DEPLOY` and starts the first fully checked release. No DigitalOcean token is needed. Your personal SSH key stays on your computer. Repeating setup rotates the deployment key.

**Protect main and the production secrets.** Anyone who can change the deployed code can change the web client and access the relay's data. Require reviewed changes to main, including workflow edits. Treat the deployment key as production access even though it cannot open an interactive shell. Never put it in a repository file. The deployment job alone receives the production secrets. Before setup, this job is skipped.

### What changes on a release

The MLS job builds a static Go relay containing the browser's WebAssembly module and tests that executable. The deployment job retrieves its own run's checksummed files. It checks the current main commit immediately before sending, skips superseded commits and serializes deployments. The host checks both files, builds a scratch image using the installed Dockerfile and Ubuntu trust store, and keeps Compose settings, integration files, certificates, identities and the data volume in place. Host scripts and the original ZIP are unchanged. Re-run setup to update the host recipe. Running `bash sprigs update` manually will reload the original packaged image.

The updater takes a verified encrypted backup before each switch and keeps the seven newest automatic release archives in `/opt/sprigs/actions/backups/`. Save the [backup key, recovery codes and archives](#back-up-and-restore) separately off-host. Allow for a brief pause during the backup and container replacement. Avoid scheduling a manual restore or another maintenance operation during a release.

The server checks the running image, internal probe, HTTPS health and inbox. A failed switch triggers an attempt to restore the previous image. It never restores an old database automatically. Pause updates before any incompatible format change. A host failure or an incompatible migration can require manual recovery.

### Check, pause or undo an update

- Follow **Actions → Sprigs checks and relay deployment**. On the Droplet, run `cd /opt/sprigs`, then `cat actions/current` for the last successful automatic release and `bash sprigs status` for health. Check the [public health endpoint](https://relay.sprigs.net/healthz) and [inbox](https://relay.sprigs.net/ui/).
- To stop future deployments set **Settings → Secrets and variables → Actions → Variables → SPRIGS_AUTO_DEPLOY** to `false`. For a host-side pause run `touch /opt/sprigs/actions/paused`. Let any in-progress switch finish. Remove that marker before resuming.
- To revert a compatible release, revert the change in Git and push to main. For emergency rollback, pause updates, check data compatibility and the backup, then in `/opt/sprigs` run `image=$(docker compose -f compose.yaml -f compose.https.yaml config --images)`, `docker tag "$image-previous" "$image"` and `bash sprigs start`. Verify HTTPS and message delivery again. The last automatic release record does not track manual changes.
- To revoke access, disable the variable, remove the line ending in `sprigs-actions-production` from the Droplet's root authorized keys and delete the two environment secrets `SPRIGS_DEPLOY_KEY` and `SPRIGS_HOST_KEY`. For a changed host key, verify the new fingerprint in the Droplet console before repeating setup.

## Updates and troubleshooting

**Update from r1 through r7.** Revision r8 opens the unread message when you tap an ordinary browser alert. Test alerts return to the dashboard. Close old Sprigs tabs and reopen them after updating. Test with a fresh alert. It keeps MLS selected for new groups on the same relay. It preserves the HTTPS repair, storage format, existing groups and operator settings. Take a backup, deploy the r8 ZIP using the same project and volume, then reload the dashboard and inbox and open **Connect → New group**. With an approved local contact, **Chat while the owner is offline** should be checked. All participants need compatible clients. See [the private test guide](../docs/FOUNDATION.md) before creating or joining a group. For builds directly from the Dockerfile, run `bash scripts/build-engine.sh` first so the Go build includes the browser engine. The packaged build script does this automatically.

**HTTPS repair for the original 0.4.0-alpha.1 ZIP.** The original image prevented the relay user from reading Docker DNS settings and the public CA bundle. A local probe could still show healthy. If logs show a Let's Encrypt lookup on `[::1]:53` followed by `missing certificate`, use the `0.4.0-alpha.1-r8` deployment ZIP. Close the old tunnel with Ctrl+C and run `bash droplet IP` from the newly extracted folder. The container restarts with the existing volume, identity and settings. The data format is unchanged. Keep the new ZIP for subsequent deployments. An update from the old ZIP would reintroduce the bug.

Open the public `/ui/` address to trigger issuance. Allow time for certificate validation. Expect HTTP 204 at `/healthz`, 200 at `/v3/capabilities` and `/ui/`, and 404 at `/admin`. If issuance still fails, inspect `bash sprigs logs` for the first error before `missing certificate`.

**Manual updates.** Host security updates and Sprigs releases are independent. Check the provider’s patch settings and schedule reboots. Keep the previous ZIP and a verified backup. Review migration notes. To upgrade a Droplet, run `bash droplet IP` from the new trusted ZIP. It reuses the same project and volume. Reconnecting with `bash droplet connect IP` performs no installation.

For your own Docker host, update the deployment files in place, preserving `.mode`, backup keys, archives, integration files and the Docker volume. Run `bash sprigs update`. Check the dashboard and one test delivery. If a rollback requires the previous data format, restore the matching pre-upgrade backup to a fresh project. Never run `docker compose down -v` on a live installation.

| Symptom | First check |
|---|---|
| Console unavailable | Run `bash sprigs status` on the server. Use the tunnel and the exact loopback URL. Close any local process using 8791. Never publish this port. |
| Status says setup | The process is healthy and waiting for the owner. No delivery listener is active yet. |
| Status says running but HTTPS fails | Check DNS A and AAAA, clock, TCP 443, proxy mode and certificate logs with `bash sprigs logs`. The status check is local. |
| Port 443 already in use | Use a dedicated host. The built-in certificate manager needs direct TLS access for validation and renewals. |
| Image or Compose error | Check the ZIP, x86-64 architecture, Docker Engine and Compose versions. An older Compose plugin may reject `!override`. |
| Volume, key or mode error | Stop. Confirm the Docker context, original mode, matching operator and volume. Recover from backup before creating a new identity. |
| Cloud-init failure | Review `cloud-init status --long` and package logs on the host. Fix the issue and rerun the installer with the same IP. |

For a non-Droplet server, use `bash sprigs start --https` on the host, then `ssh -N -L 127.0.0.1:8791:127.0.0.1:8791 user@server` on your computer. Read the token with `bash sprigs token` on the server. The same DNS and firewall rules apply.

**Pilot boundary.** Docker, local TLS and recovery were exercised on Linux. Droplet provisioning was simulated. Public certificate issuance, renewal, cloud costs, sustained capacity and independent security review remain unverified. See the [operator guide](../relay/OPERATIONS.md) for admission, monitoring and incident response.

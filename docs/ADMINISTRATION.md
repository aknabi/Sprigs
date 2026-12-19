# Sprigs · Administer from your iPhone

**Dashboard guide · 0.4.0-alpha.1 · r8**

An owner can approve devices, review usage, pause a peer and manage other administrators in Safari. You need a personal passkey for sensitive changes. Sprigs receives a signature. Face ID, Touch ID and device unlock details stay with your authenticator.

**Already signed in?** [Approve a device](APPROVAL.md) walks you through matching a request, checking the sender and adding a nickname only your admin team can see.

## Pair your first iPhone

**Set up the two addresses first.** For the Docker HTTPS deployment, point two DNS names you control at the same server. For example, use `chat.example.org` for messages and `manage.example.org` for administration. Choose DNS-only records and allow direct inbound TCP 443. Keep port 8791 private. The second name makes a sign-in page reachable over the internet and appears in certificate transparency logs. Keep both names under your control.

1. Complete [Docker setup](../deploy/DEPLOY.md) or update the existing installation. Unlock the private console using the original admin access key. Choose **Set up passkeys** in Overview.
2. Enter your administrator name and turn on **Enable iPhone access**. Enter the separate dashboard hostname, read the certificate terms and confirm domain control. Choose **Get setup link**.
3. Scan the QR code with the iPhone Camera. Open it in Safari within ten minutes. Check the hostname before continuing. Only the intended administrator should see the code or link.
4. Choose **Create passkey**, follow iOS prompts, then **Confirm passkey**. The second prompt tests the new key before the server commits the change. Save the one-use recovery code offline.

![The private console can issue the first owner’s link for a dedicated HTTPS address.](screens/admin-connect.png)

**Prefer private access?** Leave iPhone access off and choose **Open on this device** with the SSH tunnel running. Sign in at `http://localhost:8791/admin`. Keep using that same local address and port. The private tunnel must be on the device running the browser. The QR option requires the separate HTTPS name. Choose carefully. The registered origin is fixed after enrollment.

## Use Safari without a computer

If your HTTPS server already has the deployment files and Docker image, you can pair the first owner using a trusted SSH app on your iPhone. On a new server, run `bash sprigs start --https` from the deployment directory first. For a Droplet set up with the helper, run these commands on the server.

```sh
cd /opt/sprigs
bash sprigs phone
```

An empty installation asks for the chat name and domain. This shortcut uses invitation-only admission, ten devices, seven days, 512 MiB of file storage and 50 GiB of monthly file downloads. Push and federation start off. For other initial settings use the full private wizard. An existing relay keeps its settings.

Enter the separate dashboard hostname and your administrator name. Review the two addresses. Type **ACCEPT** only if you control them and agree to the certificate terms. Open the private link directly in Safari, create and confirm the passkey, then secure your recovery code. Keep the SSH session and scrollback private. Generating another first-owner link cancels the previous one. After enrollment the terminal cannot issue another first-owner link.

![Create and name the passkey on your iPhone.](screens/admin-create.png)

### Return to the dashboard

Open the clean address `https://manage.example.org/admin` using your own hostname. Bookmark it or use **Share → Add to Home Screen** in Safari. Choose **Sign in with a passkey**. Once paired, ordinary dashboard use needs no SSH connection on this HTTPS address.

The original admin access key stops granting console access after the first successful enrollment. Keep its file in the volume. The relay still needs the original service secret. `bash sprigs token` now shows the registered sign-in address.

## Manage people and devices

Open the menu on your iPhone and choose **Administrators**. An administrator account is independent of chat membership. A chat invitation cannot grant dashboard access.

| Role | Authority |
|---|---|
| Read only | Inspect operational status, device and invitation metadata and activity. Export the log. |
| Registration | Also approve or deny requests, create or cancel invitations and give devices nicknames. |
| Owner | Change relay policy, remove access, manage the team and review everyone’s sessions. |

**Invite someone.** Choose **Invite administrator**, give the person a unique name, select the least access needed and approve with your passkey. Share the ten-minute link privately over a verified channel. Cancel unused links under **Pending setup links**. The recipient saves a personal recovery code. For a company, enroll a second independent owner before depending on the service.

**Remove access.** Open **Manage** beside a name. A role change signs that person out. Removing an administrator revokes their sessions, passkeys and outstanding setup links. Another owner must change your own role or remove you. The last owner is protected.

![The phone view separates the team, personal passkeys and active sessions.](screens/admin-team.png)

## Recover and protect access

**Add a device.** A passkey synced by iCloud Keychain may already be available. To register another authenticator, choose **My passkeys → Add passkey**. Keep independent backup access. Rename or remove keys under **Manage**. Sign in with a different key before removing the current one. Removing a synced key blocks all its copies. The device label describes a credential and cannot identify individual physical copies.

**End a session.** Use **End session** to remove a browser’s current access, or **Lock** on the current device. To prevent future sign-in on a lost device also remove its passkey, secure any synced credential provider and check work access. Sessions expire after ten idle minutes or eight hours total. Automatic usage refreshes do not renew them.

**Lost your passkey?** Choose **Use recovery code** on the original dashboard address. Enter your personal code, create and confirm a replacement passkey, then store the newly issued code offline. This invalidates your old keys, sessions, work binding and outstanding setup links. A recovery code is as powerful as the account. Keep it separate from the phone and outside chat, email and shared clipboards.

While signed in, **Replace recovery code** issues a fresh code after passkey confirmation. The old code stops working for sign-in. Keep a dated offline record for any historical backup you still retain. If you lose every passkey and the recovery code, another owner can remove and reinvite you. There is no central reset service. A sole owner who loses all credentials can permanently lose access.

### Restore an encrypted backup

Follow the [deployment recovery procedure](../deploy/DEPLOY.md#back-up-and-restore). On archives made after passkey activation, the supported restore tool asks for the backup decryption key and a recovery code belonging to an owner **at the time of the backup**. Use an interactive terminal or a private mode-0600 file via `SPRIGS_RESTORE_CODE_FILE`. Verification alone does not require the owner code. The restore check does not consume your login code.

The owner check is enforced by the restore tool. Anyone controlling the host or holding the archive and decryption key can independently access the contents. Protect encrypted archives and keys separately. Isolate the restored host, reconcile access with current records, revoke obsolete administrators and replace recovery codes before reopening. Restoring an old archive may restore old credentials and permissions.

### Optional corporate sign-in

On the HTTPS dashboard, a server administrator can configure a dedicated OpenID Connect client. An owner then uses **Administrators → Manage** to bind an existing administrator to the exact subject from the identity provider. See [corporate configuration](../relay/OPERATIONS.md#corporate-dashboard-sign-in). Only mapped administrators can use **Use work account**. Require MFA at the provider. Sensitive changes still need a passkey.

Removing someone at the company provider alone leaves passkey access intact. Remove them in Sprigs too. Work account linking, changing roles, managing keys or sessions, changing policy, suspending, restoring or revoking a device, cleanup and peer controls require a fresh passkey check.

**Pilot scope.** Phone layouts and virtual passkeys were tested in Chromium. Real iPhone Safari, iCloud Keychain, individual security keys, public certificate issuance and a live company identity provider still need validation. Use sample data during the pilot.

## Browser notifications

The chat app can receive alerts with the inbox closed. The relay owner makes this option available. Each person chooses whether to use it. See the [phone setup guide](WEB-PUSH.md) for both steps.

1. Reload the r8 dashboard and choose **Overview → Manage alerts**. On a relay with a secure public address, select **Enable browser notifications**. Use a service email that browser providers can contact. Confirm with your passkey if prompted.
2. Select **Send test notification**. Allow notifications if prompted. Your passkey authorizes one test even when permission is already on. Read the result below the button. On iPhone, launch the dashboard from the Home Screen. Click the test alert to return to **System** and see confirmation. A locked dashboard requires sign-in. On Mac, check **System Settings → Notifications** for the dashboard site, plus Focus. Wait 30 seconds between attempts. For a failed test, check the advice below the button. Share the short code only. **Delivery details** lists test counts separately.
3. In the **chat app**, choose **Settings → Get alerts with this tab closed**. To verify actual delivery, close the inbox and ask an approved contact to send a message in an unmuted topic.

![Browser delivery counts and test controls](screens/web-alerts.png)

**Browsers signed up** counts active registrations. **Accepted** means a delivery provider took the request. The phone may still be silent. Expand **Delivery details** to see failures, skipped requests and test results. Delivery counters restart with the server.

**Change settings** updates the contact address or turns off new requests for everyone. Requests already sent can still arrive. The same key and unexpired registrations work again when you resume. Back up the private volume after enabling alerts. A missing key requires the original backup. A manually configured provider stays under server control.

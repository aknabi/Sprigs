# Sprigs 0.3.3 · Getting started

**14 December 2026 · Test build**

Use invented names, messages, PINs and files. The encryption protocol is experimental. It has no forward secrecy or independent security review. A person controlling the relay can see delivery metadata. A compromised web host could change the code your browser runs.

## First use

On Android, create a local profile with a display name. Builds can include a delivery service address. The development APK uses the local test service by default. On a separate phone, select **Use a private service** or open **Delivery services** under your initials. On an invitation-only service, enter the operator’s ticket before asking another person to connect. You can use an existing domain for your service. See the [hosting guide](APP-REVIEW.md) for build settings.

## Start with two people

A profile lives on a device. You can call yourself Hans even if someone else already uses that name. No public handle, phone number or central password account is required. Signing in to an organization gives that device permission to use its delivery service. It never gives coworkers permission to send you private messages.

1. Open the private simulator and choose **Phone A**. Tap **Your name**, type Alex in the bar below the phone and tap **Insert**. Allow a few seconds. Tap **Create profile**. Repeat on **Phone B** as Hans. Both phones already have a test delivery service.
2. On A choose **Invite someone**. Make a note of the 12 characters. The two simulated phones have separate clipboards. After the first connection you can invite people using **+**. A code is good for one person for 15 minutes.
3. On B choose **Enter a code**. Enter the code, then tap **Request connection**. On a real Android installation you can also open a shared invitation link. The code only works on the same delivery service.
4. Compare **all eight groups** of the longer safety code on both screens. With a friend, do this in person or on a trusted call. If anything differs, decline. Each person must select **Codes match · Accept**.
5. Send “Still on for Thursday?” in **Main**. Try **+ New topic** for “Jobs” and send a first message. Go back to the inbox on B and tap Alex to find the newest unread message.

![A real exchange between Android and the browser](screens/android-connected.png){width=1.95in}

## Find a conversation

Tap a name to continue the most recently edited draft. With no draft, the app goes to the newest unread message, then **Main** if everything is read. On Android and the web, tap the unread number to skip drafts. The number beside a name combines unread messages in all visible topics. Expand a person or group to pick a specific topic.

Use **All**, **Unread**, **Groups** and **Drafts** to filter the list. Search by person, group or topic. In the browser, select the chat header to change topics. When reading older messages, tap the down arrow to catch up.

![The Android inbox with a draft and an unread message](screens/android-chats.png){width=1.95in}

Tap a message to see available actions. On Android and the web, choose **Reply** to quote a message in that topic. You can delete your local copy, move your own message to another visible topic, or request a recall. Recall cannot erase screenshots, saved files or a copy someone already saw. Tap a chat header to search or manage it. **Block contact** rejects future requests using that same profile key. A newly created identity can make a new request.

### Make a group

Use **+ → New group** on Android or **Connect → New group** in the browser. Choose approved contacts on the same delivery service. The owner invites people and each invited person decides whether to join. Existing members do not vote. New members get future messages. No one gains a private conversation by joining.

The owner’s device forwards group messages. It needs to sync before other people will see them. The owner is a trusted participant. Blocking someone directly does not exclude them from groups owned by somebody else.

### Send photos, files and voice messages

On Android tap **+** beside the message field. Select a photo or video, choose an audio file or document, take a quick camera picture, or record a voice message. Allow microphone access when prompted. Stop and review a recording before sending. Recording is limited to two minutes. Quick camera mode captures a small preview. Use an existing photo for full resolution.

Files must be between 1 byte and 8 MiB. Downloads expire with the service’s retention period, normally seven days. The browser supports file upload and download. If the service reaches its monthly download limit, text still works. Ask your operator about availability before a file expires. Only download files you trust. Saving a copy places it outside the app’s privacy controls.

## Privacy on Android

- **Lock when I leave** uses Android biometrics or the device screen lock. Turn it on under your initials. It gates the screen. The running app can still use its keys.
- **Hide topic** hides a named topic. **Hide conversation** hides the entire person or group. Open **Hidden chats** under your initials to see hidden items with your separate 6–12 digit PIN. Leaving the hidden inbox or switching apps closes it.
- An additional PIN opens an empty hidden inbox. You can add further PINs without seeing a list or setup indicator. There is no forgotten-PIN reset. This controls the display. It cannot guarantee concealment during an inspection of the device, a backup or another participant’s screen.
- Hidden chats contribute no alert, visible search result, ordinary unread count or notification badge. Muted topics still count in the inbox. Under your initials, **Background notifications** enables periodic checks for the selected profile. Android schedules them roughly every 15 minutes or later. A generic notification carries the unmuted count. Launcher badge behavior depends on the device. Instant push is unavailable.

## Personal and work delivery

Tap your initials → **Delivery services**. The preconfigured service in the simulator is for testing. A separately installed APK needs a reachable service or development port forwarding. To keep identities separate, use **Switch to work** and create a second profile before adding an employer’s service.

1. Choose **Add a relay**, enter the exact HTTPS address your operator gave you, and choose **Check service**. Verify the address before entering an invitation or signing in.
2. Use a method offered by that service. For an invitation, enter the operator’s ticket. For manual review, compare the full device ID with the operator outside the app, then check membership after approval. For email use the code from your mailbox. For Google, Apple or company sign-in, return to the original app and enter the browser code. Never send that code to anyone.
3. Select **Make default** for new connections. Existing chats keep their original delivery service. A connection code and a relay ticket do different jobs. Both people must approve a chat even when they use the same service.
4. If the private service permits sponsorship, open an approved person’s details → **Invite to a relay** and choose the service. They receive an invitation in Main tied to their existing profile key. They must redeem it from that profile. A forwarded copy does not work with another key.

### If you lose trust in a service

Take Android offline. Tap your initials → **Delivery services** → **Pause delivery**. Repeat on each affected profile and device. You can still read your history. Pending messages wait on the device. Existing conversations on other services can continue when you reconnect.

Choose a trusted service as the default for new chats. Changing this setting cannot move an existing conversation. Keep the old profile and history. Removing a contact deletes its local chat. Before using **Resume delivery**, confirm with the original operator through a separate channel that they still control the address. Resuming can send waiting messages.

Avoid opening a website after its domain changes hands. A new operator can change the code your browser runs. See the [continuity guide](CONTINUITY.md) for recovery choices and limitations.

### Find credits

On Android tap your initials and scroll to **Licenses and credits**. In the browser inbox open **Settings** → **Licenses and credits**. The app or your own relay supplies this text.

## Browser

Open the connected browser inbox from the private preview or the relay’s `/ui/` path. Create a test profile and use **Connect**. It has its own encryption keys. Keep a single inbox tab open. Clearing site data or closing a private browsing session can lose that identity and its history.

![The connected inbox with people, topics and a group](screens/connected.png){width=5.8in}

### Choose a handle in the browser

1. Open **Settings → My handle**. Enter a name such as **@hans**. Use 3–24 letters, numbers or underscores, starting with an English letter. Case does not matter. Your display name can still use your own language. Handles are optional and cannot currently be renamed, released or recovered after losing the keys.
2. Check the audience shown on screen. Most services have a private directory. In a shared network, the registered name and public keys are visible on public mirrors even with a closed inbox.
3. Choose **Closed** to reserve only, **Connection requests only** for introductions, or **Public inbox** to let any enrolled person in this directory send a short first message. You can close the inbox later.
4. To contact someone, use **Connect → Find by handle**. Check the spelling and verify the person independently. Two unrelated services can each have an @hans. If you cannot find them, ask for a direct invitation.
5. Check **Settings → Message requests**. Each request expires within 24 hours. You can reply once, dismiss it or block the sender. On the same service you can invite someone to a private chat, then compare codes and approve separately. On different services the request and its reply work without starting a full chat.

![A handle and public inbox choice in the browser](screens/handle.png){width=2.1in}

The Android and Apple clients still use invitation codes. The [directory guide](../protocol/DIRECTORY.md) explains who can see a registration and how independence works.

### Link one topic to your browser

1. Create a browser profile such as Laptop. Connect it to your Android profile on the same service. Compare the safety codes **on your own two screens** and approve both. Keep your other approved Android contact on that service too.
2. In the browser open the phone contact → **Details → Link to my Android phone**. On Android open the Laptop contact’s details and tap **Link a browser topic**.
3. Enter the new browser code within five minutes, select the person and topic, then grant access for 24 hours. Treat this as permission to speak as you. Never use a code someone else sends you.
4. New text from that topic appears under **Linked by phone**. Replies travel through the phone. The phone must sync. Files, earlier history, other topics and groups stay out of this link.
5. Revoke in the Android browser contact’s details using **Disconnect browser topic**. Hiding the linked topic or either contact also stops forwarding. When the browser processes a disconnect or checks an expired grant, it clears the linked view and unsent replies. The phone enforces expiry separately. A device that is offline may still display earlier messages. Copies already seen, saved or in transit can remain. Choose **Disconnect and erase this copy** to clear the browser view yourself.

Full simultaneous use of one profile across phones and computers is still planned. Keep the primary device active. Never clone your profile using a transfer file.

## Move to a replacement Android device

Choose **Transfer device** under your initials. Disconnect any browser link first. If you have a hidden PIN, use the primary one. Save the encrypted file, then store the one-time recovery key separately. The archive includes private keys and hidden history. Anyone holding both parts can recover the contents. Attachments remain subject to relay expiration.

On an empty profile choose **Restore a device**, enter the key and select the file. Verify the history and enable device lock again. Stop using the old installation. Restoring is a point-in-time move. Two active copies can compete for the same deliveries. A lost phone retains its keys until removed from service. Ask the operator to revoke a lost device and reconnect using a fresh identity if necessary.

## If something goes wrong

- **No delivery** — Open both clients, check the selected profile and service, and wait for sync. In a group, have the owner open the app too. A sent message has reached the relay. There are no read receipts.
- **Code rejected** — Check the delivery service, expiry and spelling. Cancel the invitation and create another if necessary. Decline an unexpected request.
- **An older test chat stopped working** — Older unbound test mailboxes cannot authenticate against the managed service. Keep any local history you need and make a fresh connection using a new test profile. Do not clear storage as a first troubleshooting step.
- **Apple** — The encrypted Swift client was tested on Linux. Native iOS and macOS apps require a Mac build and further testing. Use the private simulator or browser on an iPhone for now.

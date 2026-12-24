# Your first conversation

You and a friend can try Sprigs in a browser. You’ll each need a device or a separate browser profile. Two tabs in the same profile share an identity.

**Sprigs is in alpha.** Use invented names, messages and files while independent security review is pending. Ordinary direct chats lack forward secrecy. If a long-term key is compromised, earlier messages may be at risk.

## Join the same relay

A relay holds encrypted messages until the recipient comes online. It can see delivery details such as timing and size. In a browser you also trust the operator to deliver the app code.

1. Open the [Sprigs web app](https://relay.sprigs.net/ui/) on both devices, or use the inbox address supplied by your own operator. The Sprigs pilot currently connects people on the same relay.
2. On a phone, [add Sprigs to your Home Screen](../docs/WEB-PUSH.md#2-set-up-the-chat-app-on-your-phone) before joining if you want background alerts. Open it from the new icon. The installed app may have separate storage.
3. Choose a test display name such as *Fern*. On a relay with open registration, you can join without a phone number or email address. Other services may ask for an invitation or sign-in. If approval is required, [share your request code](../docs/APPROVAL.md) privately with the operator and return to the same browser.

Your device creates a key for your profile. You can use a private invitation code without listing yourself in a directory. To let people look you up, open **Settings → My handle** and [choose who can reach you](../docs/CONNECTED.md#handles-and-message-requests). A shared directory publishes your handle and public keys. Reusing a familiar handle can reveal who you are.

Keep your browser profile. Clearing site data or closing a private session can erase the keys and history stored there.

## Invite a friend

1. Open **Connect**, choose **Invite someone** and give your friend the invitation code privately. Only one person can use it, within 15 minutes.
2. On their device, your friend opens **Connect**, enters the code and chooses **Request connection**.
3. Compare **all eight groups of the safety code** in person or on a trusted call. Stop and decline if any group differs. If every group matches, both of you choose **Codes match · Accept**.

Joining a shared group does not give other members access to your private inbox.

## Start a topic

Send a hello in **Main**. Now open the chat header, choose **+ New topic**, enter *Weekend hike* and select **Create topic**. Ask “Which trail should we take?” Your friend can open the same topic from the chat header.

Each topic has its own messages, unread count and draft. Select a person’s name to resume your latest draft. If there’s no draft, Sprigs opens the newest unread message, then falls back to **Main** when you’re caught up.

## Try a group

Open **Connect** and choose **New group**. Select approved contacts and invite them. Each person chooses **Join group** to take part. Everyone in the group shares Main and the named topics.

Read the [group guide](../docs/FOUNDATION.md) before joining. The default option to chat while the owner is offline uses Messaging Layer Security (MLS). Creating or joining an MLS chat disables profile transfer in this build, even after you leave the group.

## Keep chats private on your phone

The native apps have controls beyond the Home Screen web app.

- **Android** · Tap your initials and enable **Lock when I leave**. To keep a conversation out of the regular inbox, tap its header and choose **Hide conversation**. Choose **Hide topic** to hide just one named topic. Open **Hidden chats** under your initials with your separate 6–12 digit PIN. There’s no reset if you forget it.
- **Alternate PINs on all three platforms** · Inside **Hidden chats**, choose **Set an alternate PIN**. Each decoy PIN shows an empty inbox. Your original PIN opens your hidden conversations. This controls the view on this device. Someone inspecting the device, a backup or another participant’s phone may still find evidence of activity. [Read about Android privacy](../docs/CONNECTED.md#privacy-on-android).
- **iPhone** · Under your profile choose **Turn on app lock**. Use Face ID, Touch ID or your device passcode when you return. Open the topic menu and choose **Hide conversation** or **Hide topic**. Under your profile, use **Hidden chats** and a separate 6–12 digit PIN. Choose **Done** to close the hidden inbox. The [iPhone app](../docs/CONNECTED.md#section-on-iphone-ipad-and-mac) still needs Xcode and device testing.
- **Web** · Choose **Details → Hide conversation** or **Hide topic**. Confirm a separate 6–12 digit PIN. Open [**Settings → Hidden chats**](../docs/CONNECTED.md#section-hidden-chats-in-the-browser) to read or restore messages. Choose **Done** or switch tabs to lock the inbox. Your browser profile has its own PIN and hidden list. Opening the website won’t bring over your phone’s chats. Android can [share new text from one visible topic](../docs/CONNECTED.md#section-link-one-topic-to-your-browser) for 24 hours. Hiding that topic or either contact stops forwarding. An offline browser may still show older messages. Use **Disconnect and erase this copy** in the linked browser to clear its view.

## Use two devices

Want to hide Nora on both screens? [Pair your own devices](../docs/CONNECTED.md#sync-hidden-chats-across-devices) with **Hidden chats → Sync hidden chats**. Compare the safety codes and use the five-minute device code. Turn on **Sync messages** on both devices before pairing to share history and reply through the original device. Both devices receive hidden chats too. Private keys and PINs stay local. The hide takes effect when the other device receives it. Restore the chat separately on each one.

## If you get stuck

- **An invitation expired.** Ask for a new one and check that both devices are using the same service.
- **Messages haven’t arrived.** Open both inboxes, check the connection and look in the right topic. “Sent” means the relay accepted a message. It doesn’t tell you whether your friend read it.
- **Using different relays?** Check [whether your services can exchange messages](../docs/CONNECTED.md#check-a-relay-before-joining). The pilot has no federation partners.

The [full user guide](../docs/CONNECTED.md) covers attachments, contact requests, notifications and moving to another device.

# Try Sprigs

For the **0.4 test build** use [the setup and troubleshooting guide](FOUNDATION.md). Start with an empty profile on a separate service. An MLS chat is a new conversation and keeps its history separate from your earlier chats.

**Ordinary chats** · See the [connected app guide](CONNECTED.md) for private services, invitations, file sharing, device transfer and linking an Android topic to the browser.

**Waiting to join?** [See how to share your request code and check approval](APPROVAL.md). Never send your PIN or sign-in code to an administrator.

**On a phone without the native app?** [Install Sprigs on your Home Screen and enable alerts](WEB-PUSH.md). Start from the icon before joining. The installed app may have separate keys and chats. Keep any existing browser profile. Tap a “New message” browser alert to open the highlighted unread message in the right chat and topic. Temporary muted alerts only bring the app forward.

## Android quick start

[Simulator controls](screens/phone-preview.png) · [A reply in Main](screens/android-reply.png)

Use invented names and messages. The two test phones must reach the same [local relay](ENGINEERING.md#android). The private simulator already has that connection. Each phone is a separate installation. The app saves your test chats on that phone. Uninstalling or clearing app data loses them.

**From an iPhone** use **Phone A** and **Phone B** to switch devices. Tap an Android field, type in the bar below the screen, then tap **Insert**. Allow a few seconds. **Copy code** copies within that Android phone. To use the other phone, make a note of the 12 characters first. Use sample PINs only.

### Check delivery

Open **Delivery services** to check push for this device and see which relays share contact requests. [Check a relay before joining](CONNECTED.md#check-a-relay-before-joining) explains how to reach a friend on another service. If the lookup says you can keep your own relays, ask to connect to **@petra**. Petra chooses **Invite to private chat**. Open the invitation within 15 minutes, compare the safety code and both approve. [Follow the illustrated steps](CONNECTED.md#chat-with-petra-on-another-relay). The code exercise below uses a single relay.

### Connect with someone

1. On each phone choose a display name and tap **Create profile**. People can share a name. A handle is optional. Phone numbers are never used for lookup.
2. On A choose **Invite someone**. Share the link privately or give the other person the code. Later, use **+** for another invitation. One other installation can claim it within 15 minutes. To invite several people with one code, see [reusable invitations](CONNECTED.md#invite-by-qr-code-or-link).
3. On B choose **Enter a code**, enter the code or link and tap **Request connection**. You can also scan the QR code or open the link. Check the service and your profile name in the review first. Both people can see the other's display name at this point.
4. Compare all eight groups of the longer security code directly with the other person. Stop and decline if any differ. Each person taps **Codes match · Accept**. The conversation opens when both accept.
5. Send a message in **Main**. Try **+ New topic**, enter *Drinks next week* and a first message. On B, go back to the inbox and tap the name. You should land on the new question.

Tap an unfinished conversation to continue typing. A person's name opens your most recently edited draft, then the newest unread message, then **Main**. Tap the unread number to skip drafts. The arrow shows all visible topics. Search the inbox for names or topics. Tap the chat header to search within the current topic.

### Manage conversations

- Tap a message to reply or delete it on this device. You can move your own messages between visible topics or request recall on other devices. Recall cannot undo reading, screenshots or saved copies. Replies show an excerpt only while the original is available in that topic.
- Use **+ → New group** and select existing contacts. The owner invites people. Each invitee chooses whether to join. Existing members do not vote. Sharing a group grants no private messaging access. Leave **Chat while the owner is offline** checked for people using updated apps on your relay. Once everyone joins, members can chat while the owner is offline. Creating or joining an MLS chat disables profile transfer, even after leaving. For older apps or other relays, turn off MLS before inviting anyone. The owner then needs to sync to forward messages. Existing chats keep their original settings. Open the group header to add or remove a member, leave or close a group.
- Tap a direct chat header for **Remove contact** or **Block contact**. Both end that connection and remove your local history, including its topics. Blocking also rejects the same profile when it tries to reconnect. The other person can keep their copy. Review blocked people under your avatar. Unblocking allows a fresh invitation. A new installation has its own identity.
- Tap your initials to edit your name or turn on **Lock when I leave**. Set up secure screen unlock in Android first. Depending on Android and the device, use biometrics or the device credential.

### Private conversations and alerts

Tap the header and choose **Hide topic** for a named topic or **Hide conversation** for everything under that name. Set a separate 6–12 digit PIN. Open your avatar → **Hidden chats** and enter that PIN to read or restore items. Leave the hidden inbox or switch away from the app to close it. There is no PIN recovery.

To hide matching contacts and topics on another device, use your primary PIN and choose **Sync hidden chats** on both devices. Compare the safety codes and use the five-minute device code. [Follow the pairing steps](CONNECTED.md#sync-hidden-chats-across-devices). Select **Sync messages** on both screens to share history, files and future messages, including hidden chats. Your other device can reply through this one when it is online. PINs and restores stay local.

Inside the hidden inbox you can set additional, different PINs. Each opens the same empty view. No list or status shows which ones exist. Your original PIN always opens your hidden conversations. This feature controls what appears on screen. Someone with access to the operating system, running process, another participant or relay metadata might discover activity. Do not rely on it for protection under coercion.

Hidden items produce no visible preview, search hit, draft hint, unread count or alert in the ordinary inbox. Muted topics still count as unread. The Android app checks for messages while open. It can show a brief alert for a different visible, unmuted topic while you chat. Enable **Background notifications** for periodic checks on the selected profile. Android schedules delivery. Generic alerts carry an unmuted count where the launcher supports it.

### If delivery pauses

Keep both apps open. A pending message is saved locally and retries when the relay is reachable. A sent message has reached the relay. There is no read receipt. If a link is intercepted or has expired, cancel and create a fresh invitation. On a development device, check the port forwarding in the [engineering guide](ENGINEERING.md#android). Use the **+** beside the message field for photos and files. While that field is empty, its button records a voice message. Before MLS enrollment, choose **Transfer device** under your initials to move a profile.

## Browser demo

The following sections describe the separate offline practice build. For real test exchanges, use the [connected inbox](CONNECTED.md#browser).

This is a practice inbox with fictional people. **Use invented messages only.** It runs in one browser tab. Switching people changes your view of the same sample conversations. Reload to restore the starting data. Nothing you type reaches a real person.

## Choose a person or group

The left sidebar has **Connection requests**, **People** and **Groups**. On a phone, tap the menu at the top left to open it. The arrow beside a name shows or hides topics without opening a conversation. Search by person, group or topic name. Press **⌘K** on a Mac or **Ctrl+K** on other desktops to jump to search.

The highlighted row and the title above the messages show which conversation you are reading. Your messages appear on the right in dark brown. Replies appear on the left on a light background.

Each person or group appears once. **Main** is for everyday conversation. A **topic** keeps its own messages, draft and unread count. With Petra you might use Main to say hello, Drinks next week to pick a time and Job hunting to share a lead.

In a group, the same members can see Main and every topic. To speak privately with one member, connect with that person separately.

### Pick up where you left off

- Tap the **name** in the sidebar or above the messages to continue your most recently edited draft with that person or group. A pencil marks each conversation with a draft. You can open any of them directly. A draft containing only spaces doesn’t count.
- If you have no draft, the name takes you to the **newest unread message** across Main and all visible topics. If everything is read, it opens **Main**.
- The **number beside the name** totals unread messages. Tap it to jump straight to the newest one while keeping all drafts. Opening a conversation clears its unread count in this demo. Other topics keep theirs.
- Select the **Main** row to go there directly, even if another topic has a draft or new messages.

## Try two topics with Petra

1. Start as Alex in **Drinks next week**. Type a sentence without sending it.
2. Select **Job hunting** and send “I got an interview!” On a phone, open the menu each time you switch topics. Tap **Petra Weber** to return to your draft. Then tap the unread number beside her name to catch up without sending the draft.
3. Open **More** (the three dots), choose **Demo settings**, then **Viewing as Alex**. Choose **Petra Weber**. Expand Alex in the sidebar, select Job hunting and reply.
4. Switch back to Alex and choose **Job hunting** to see the reply. Tap the bell to mute the topic. Muted messages still count beside the name. The demo sends no device notifications.

Choose **New topic** under a name in the sidebar or from **More**. Name it, write the first message and tap **Send**. The topic appears below Main for the same people.

## Invite Jo to Book club

1. As Alex, open **Connection requests** in the sidebar and accept Jo’s sample request.
2. Open **Book club → More → Invite member** and select Jo. Alex owns the group. Petra and Mina have no approval step.
3. Switch to Jo, open **Connection requests** and tap **Join**. You see the topic names and can send new messages. Earlier group messages stay private to existing members.
4. Switch to Petra. Read Jo’s group message. There is no private conversation with Jo. For a private chat, use **Connection requests** to request Jo separately, then switch to Jo and accept. The sample list stands in for exchanging a private invitation.
5. To start a group, tap **+** beside **Groups**. Name it, then invite an approved contact. Each guest decides whether to join. Existing members never vote.

## Message actions and privacy

- Tap a bubble. **Delete for me** removes it from the selected person’s view. **Recall for everyone** replaces your own message in the local simulation. A real recipient could keep a copy.
- To move a message you sent, tap it and choose **Move to**, then select Main or another topic with the same person or group. This option appears when another destination exists.
- From a private conversation, **More → Block contact** closes that conversation and freezes shared groups in the demo. Refresh to reset.
- **Demo settings** switches between Personal and Work. The work inbox contains a separate conversation with Petra. The globe changes the interface between English and German. Messages and names stay as written.

## Native demo

The isolated Android and Apple sample screens use Alex’s sample inbox. The connected app launches separately. Only the browser demo lets you switch people. Closing the app process resets all messages and drafts.

1. Choose **Personal** or **Work**. Expand a person or group with the arrow, or search for a topic such as **August picks**. A wide window can show the inbox and messages together.
2. Open **Drinks next week**. Type an unfinished reply. Select **New topic** on Android or the compose icon on Apple. Check the recipient, enter a topic name and a first message, then tap **Send**. The first message creates the topic. In a group, everyone in the group shares it.
3. Tap the bell to mute the conversation. Tap the person’s name to return to the previous draft. Tap the unread number to catch up without sending the draft.
4. Use **Chats** on an Android phone to return to the inbox. On Apple use the sidebar or the system Back control.

## Relay test

This older diagnostic is available to automated Android tests and in the Apple debug source. For the Android launcher follow [Android quick start](#android-quick-start).

Use invented text only. This experiment needs [a computer running the local relay and two connected test clients](ENGINEERING.md#two-device-relay-test). You can use two Android clients. The iOS Simulator build still needs a Mac test. The browser does not join this session.

1. In each debug app, open **Relay test**. Enter the first secret setup string on one device and the second on the other. Tap **Connect to relay** on both. Keep setup strings private.
2. Compare all eight groups of the new safety code in person or over an independent trusted call. **Stop if any group differs.** If the codes match, each person taps **Codes match · Approve**. Wait for **Encrypted test chat**.
3. Leave the topic blank, type “Free on Thursday?” and tap **Send**. On the other device enter “Drinks next week” as the topic and reply. Both messages appear in one timeline with their topic labels. The test allows up to 30 texts each way on a fresh pair.
4. Keep both screens open for automatic updates. **Sync** checks immediately or retries a failed upload. A sent bubble means the relay accepted it. It does not confirm the other person read it.
5. **Chats** returns to the sample inbox and keeps the session in memory. **End test** discards your local conversation and keys. Ask the other person to end their session too, then stop the relay. A new run needs fresh setup strings.

[Android test screen](screens/android-relay.png) · [What the test protects](../protocol/PAIR.md)

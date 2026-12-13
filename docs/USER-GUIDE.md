# Try Sprigs

This is a practice inbox with fictional people. **Use invented messages only.** It runs in one browser tab. Switching people changes your view of the same sample conversations. Reload to restore the starting data. Nothing you type reaches a real person.

## Choose a person or group

The left sidebar has **Connection requests**, **People** and **Groups**. On a phone, tap the menu at the top left to open it. The arrow beside a name shows or hides topics without opening a conversation. Search by person, group or topic name. Press **⌘K** on a Mac or **Ctrl+K** on other desktops to jump to search.

The highlighted row and the title above the messages show which conversation you are reading. Your messages appear on the right in dark brown. Replies appear on the left on a light background.

Each person or group appears once. **Main** is for everyday conversation. A **topic** keeps its own messages, draft and unread count. With Hans you might use Main to say hello, Drinks next week to pick a time and Job hunting to share a lead.

In a group, the same members can see Main and every topic. To speak privately with one member, connect with that person separately.

### Pick up where you left off

- Tap the **name** in the sidebar or above the messages to continue your most recently edited draft with that person or group. A pencil marks each conversation with a draft. You can open any of them directly. A draft containing only spaces doesn’t count.
- If you have no draft, the name takes you to the **newest unread message** across Main and all visible topics. If everything is read, it opens **Main**.
- The **number beside the name** totals unread messages. Tap it to jump straight to the newest one while keeping all drafts. Opening a conversation clears its unread count in this demo. Other topics keep theirs.
- Select the **Main** row to go there directly, even if another topic has a draft or new messages.

## Try two topics with Hans

1. Start as Alex in **Drinks next week**. Type a sentence without sending it.
2. Select **Job hunting** and send “I got an interview!” On a phone, open the menu each time you switch topics. Tap **Hans Weber** to return to your draft. Then tap the unread number beside his name to catch up without sending the draft.
3. Open **More** (the three dots), choose **Demo settings**, then **Viewing as Alex**. Choose **Hans Weber**. Expand Alex in the sidebar, select Job hunting and reply.
4. Switch back to Alex and choose **Job hunting** to see the reply. Tap the bell to mute the topic. Muted messages still count beside the name. The demo sends no device notifications.

Choose **New topic** under a name in the sidebar or from **More**. Name it, write the first message and tap **Send**. The topic appears below Main for the same people.

## Invite Jo to Book club

1. As Alex, open **Connection requests** in the sidebar and accept Jo’s sample request.
2. Open **Book club → More → Invite member** and select Jo. Alex owns the group. Hans and Mina have no approval step.
3. Switch to Jo, open **Connection requests** and tap **Join**. You see the topic names and can send new messages. Earlier group messages stay private to existing members.
4. Switch to Hans. Read Jo’s group message. There is no private conversation with Jo. For a private chat, use **Connection requests** to request Jo separately, then switch to Jo and accept. The sample list stands in for exchanging a private invitation.
5. To start a group, tap **+** beside **Groups**. Name it, then invite an approved contact. Each guest decides whether to join. Existing members never vote.

## Message actions and privacy

- Tap a bubble. **Delete for me** removes it from the selected person’s view. **Recall for everyone** replaces your own message in the local simulation. A real recipient could keep a copy.
- To move a message you sent, tap it and choose **Move to**, then select Main or another topic with the same person or group. This option appears when another destination exists.
- From a private conversation, **More → Block contact** closes that conversation and freezes shared groups in the demo. Refresh to reset.
- **Demo settings** switches between Personal and Work. The work inbox contains a separate conversation with Hans. The globe changes the interface between English and German. Messages and names stay as written.

## Native demo

The Android debug app and the Apple source use Alex’s sample inbox. Only the browser demo lets you switch people. Closing the app process resets all messages and drafts.

1. Choose **Personal** or **Work**. Expand a person or group with the arrow, or search for a topic such as **August picks**. A wide window can show the inbox and messages together.
2. Open **Drinks next week**. Type an unfinished reply. Select **New topic** on Android or the compose icon on Apple. Check the recipient, enter a topic name and a first message, then tap **Send**. The first message creates the topic. In a group, everyone in the group shares it.
3. Tap the bell to mute the conversation. Tap the person’s name to return to the previous draft. Tap the unread number to catch up without sending the draft.
4. Use **Chats** on an Android phone to return to the inbox. On Apple use the sidebar or the system Back control.

## Relay test

Use invented text only. This experiment needs [a computer running the local relay and two connected test clients](ENGINEERING.md#two-device-relay-test). You can use two Android clients. The iOS Simulator build still needs a Mac test. The browser does not join this session.

1. In each debug app, open **Relay test**. Enter the first secret setup string on one device and the second on the other. Tap **Connect to relay** on both. Keep setup strings private.
2. Compare all eight groups of the new safety code in person or over an independent trusted call. **Stop if any group differs.** If the codes match, each person taps **Codes match · Approve**. Wait for **Encrypted test chat**.
3. Leave the topic blank, type “Free on Thursday?” and tap **Send**. On the other device enter “Drinks next week” as the topic and reply. Both messages appear in one timeline with their topic labels. The test allows up to 30 texts each way on a fresh pair.
4. Keep both screens open for automatic updates. **Sync** checks immediately or retries a failed upload. A sent bubble means the relay accepted it. It does not confirm the other person read it.
5. **Chats** returns to the sample inbox and keeps the session in memory. **End test** discards your local conversation and keys. Ask the other person to end their session too, then stop the relay. A new run needs fresh setup strings.

[Android test screen](screens/android-relay.png) · [What the test protects](../protocol/PAIR.md)

## What to expect

The prototype has no biometric lock, hidden PINs, real notifications, camera, audio, file sharing, verified accounts or production security. Only the two-device test encrypts messages between clients. The separate design document describes those planned features. Do not treat this build as a private messenger. The mobile app source is an early starting point and has fewer screens than the browser.

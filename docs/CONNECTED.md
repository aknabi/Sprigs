# Sprigs 0.4.0-alpha.1 · Getting started

**Testing MLS with Hans?** Follow the [0.4 private test guide](FOUNDATION.md). Choose an MLS build on each side and a fresh profile on the same relay. Complete normal approval first. Creating or accepting an MLS chat disables device transfer. The ordinary conversations described below use the original pair protocol.

**16 December 2026 · Test build**

Use invented names, messages, PINs and files. Ordinary chats lack forward secrecy. All builds still need independent security review. A person controlling the relay can see delivery metadata. A compromised web host could change the code your browser runs.

## First use

On Android, create a local profile with a display name. Builds can include a delivery service address. The development APK uses the local test service by default. On a separate phone, select **Use a private service** or open **Delivery services** under your initials. On an invitation-only service, enter your invitation code before asking another person to connect. You can use an existing domain for your service. See the [hosting guide](APP-REVIEW.md) for build settings.

On two Android devices, use **Reconnect securely** in an existing contact’s details to renew an eligible connection on the selected service. Both people must enter through that control and compare fresh safety codes. The [continuity guide](CONTINUITY.md) explains how to change services when the old one is gone, including restrictions for active groups and pending messages.

## Check a relay before joining

Suppose a friend runs the Makers relay and Hans uses the service that came with Sprigs. Check two things separately. Can this phone receive push from Makers? Can you start a private chat with Hans and keep the Makers relay?

| Where | How to check |
| --- | --- |
| Android | Tap your initials → **Delivery services**. An active relay shows its status. For a new one choose **Add a service** and **Check service**. |
| iPhone, iPad and Mac | During setup, expand **Delivery service** and choose **Check service**. Later, choose **Delivery service** in the profile menu. |
| Browser | Expand **How does this service work?** at sign-up or open **Settings**. The browser uses the relay hosting that inbox. |

**Notifications.** Available means the relay offers a compatible option. Registered means the relay currently has a registration for this device. A provider can still delay a wake. Android can check periodically when background notifications are enabled. Without Web Push keep the inbox tab open. Without Apple push open the app to check for messages. A simulated provider can only exercise the test system.

**Finding Hans.** Choose **See other relays** to check whether the directory includes his service. Sprigs compares the list locally with the starter address in configured mobile builds. This check never sends his name to the listed services. **Find by handle** searches the selected directory only. Check the address shown with the result before sending anything. A relay reports its own membership and addresses. Confirm the person separately.

| What you see | What you can do |
| --- | --- |
| Same relay | Send what the recipient allows. If they invite you to chat, compare safety codes and both approve. |
| Another relay · you can keep your own relays | Ask to connect. Hans can invite you to a private chat. Neither person needs to register anywhere else. |
| Another relay · one reply | You can exchange an introduction and one reply. For continuing chat, choose a service you both use or ask your operators about federation. |
| Local requests only or a different directory | Use a relay you both trust. On Android add that service and make it the default for new chats. Existing chats keep their delivery service. |
| Could not check or temporarily unavailable | Check the address and retry later. An older relay may still deliver messages. A missing result can also mean the person has closed their inbox. |

## Chat with Hans on another relay

**Try it locally.** On a Mac or Linux computer, extract the relay package and run `bash start-relay.sh --federation-demo`. Open the two printed inbox addresses in separate tabs on that computer. Use Hans at port 8794 and Alex at 8792. They have separate browser storage. Registration is open to other users of that computer, so use invented details. Stop both with Ctrl+C. Restarting keeps the demo data.

1. Hans opens **My handle** on his own service, claims **@hans** and allows connection requests. You can leave your own handle blank.
2. On your relay choose **Find by handle**, enter **@hans** and check the service shown. Look for the message saying you can keep your own relays. Select **Ask to connect**. If Hans allows a public first message, send a short introduction.
3. Hans opens **Message requests** and chooses **Invite to private chat**. A plain reply uses up the one reply. If that happens, send a fresh request.
4. Within 15 minutes, open the invitation in **Message requests**. Choose **Use invitation** in the browser or **Review invitation** on mobile. Compare all eight groups of the safety code in person or on a trusted call. Stop if anything differs. Each of you must approve.
5. Open **Main** or start **Drinks next week** as a topic. Attachments, replies and recall work in the same conversation. Each device checks its own relay for messages and push support.

![Alex looks up Hans and checks the address before sending a request.](screens/federated-lookup.png){width=3.45in}

![Alex and Hans arrange a meeting through two different services.](screens/federation-chat.png){width=5.6in}

**If delivery pauses**, keep the original chat. Your relay holds accepted messages while the other relay is offline, up to its retention limit. Sent means your relay accepted the message. It does not confirm that Hans received or opened it. An invitation needs both relays reachable to set up the connection. For a sustained outage, check with your operator.

**If one relay is paused**, conversations with people elsewhere can still work. Messages to that home may wait on the device or relay, then arrive after service resumes. Expired messages may never arrive. Avoid creating a second profile or sharing an invitation code to work around a pause. Check with your own operator through a trusted channel. If lookup is unavailable, existing conversations can continue when both homes still trust each other.

**If you only have a code or link**, use it on the service where it was created. For another service, start from the handle as described above. No central Sprigs account is needed. Independent directories can have different people called @hans.

## Start with two people

A profile lives on a device. You can call yourself Hans even if someone else already uses that name. No public handle, phone number or central password account is required. Signing in to an organization gives that device permission to use its delivery service. It never gives coworkers permission to send you private messages.

1. Open the private simulator and choose **Phone A**. Tap **Your name**, type Alex in the bar below the phone and tap **Insert**. Allow a few seconds. Tap **Create profile**. Repeat on **Phone B** as Hans. Both phones already have a test delivery service.
2. On A choose **Invite someone**. Make a note of the 12 characters. The two simulated phones have separate clipboards. After the first connection you can invite people using **+**. A code is good for one person for 15 minutes.
3. On B choose **Enter a code**. Enter the code, then tap **Request connection**. On a real Android installation you can also open a shared invitation link. The code only works on the same delivery service.
4. Compare **all eight groups** of the longer safety code on both screens. With a friend, do this in person or on a trusted call. If anything differs, decline. Each person must select **Codes match · Accept**.
5. Send “Still on for Thursday?” in **Main**. Try **+ New topic** for “Jobs” and send a first message. Go back to the inbox on B and tap Alex to find the newest unread message.

![A real exchange between Android and the browser](screens/android-connected.png){width=1.95in}

On Android, the code disappears after 15 minutes. If the other person used it in time, reconnect to finish the safety check. A paused service has to be resumed first.

## Invite by QR code or link

Every invitation has a QR code, an HTTPS link and a code to type. The screen also shows which profile name the other person will see. All three lead to the same steps. Nobody is connected until both people have compared the safety code and accepted.

**Invite one person.** Choose **Invite someone**. The code works once within 15 minutes.

**Invite several people.** Choose **Reusable invitations → Create invitation**. Add a label for yourself, set how many people can use it and when it ends, from 15 minutes to 30 days. Each person becomes a separate request marked with your label. The label stays on your device. Open the list to see how often a code was used or to revoke it. Revoking stops new requests. Existing requests and chats stay.

Anyone who has a reusable code can use it or pass it on. Keep the number of uses low and share it privately.

**Accept an invitation.** Open the link, or choose **Scan QR code** or **Enter a code**. The review shows the service and your profile. Choose **Request connection**, use another profile or discard the invitation. Opening or scanning never uses it up.

- If you have no profile yet, set one up first. The invitation waits, even if the service still has to approve you. It isn’t a registration code.
- If the invitation belongs to a service you haven’t joined, Sprigs says so. It never joins or switches by itself.
- On Android, scanning opens the phone’s camera app to take a picture of the code. On iPhone it uses a live camera view. Every client can also read a code from a saved picture. Pictures are read on the device. If the Android inbox locks meanwhile, unlock it to see the review. Return with the camera’s own buttons. Opening Sprigs from its icon instead cancels the scan.

Links open the app when the operator has [set that up](../deploy/DEPLOY.md#open-invitations-in-the-app). Otherwise they open in the browser.

## Use more than one profile

Keep separate identities, for example for family and work. Each profile has its own name, keys, contacts, notes, services and alerts. Contacts can’t see that two profiles belong together. You can have up to eight on a device.

- **Browser** · Select your name below the inbox, then **Add profile** or another profile. Two tabs can show two profiles.
- **Android** · Tap your initials → **Profiles**. Existing personal and work profiles are listed there.
- **iPhone, iPad and Mac** · Open the profile menu → **Profiles**. Each profile belongs to one service.

**Tell them apart.** In **Profiles**, choose **Edit look** on a card. Set a private label, a colour, and a symbol or photo. Only this device keeps them. Contacts still see the profile’s name, and a transfer file leaves the look behind. On Android, a profile with a device lock shows none of this until it is open. The card also shows alerts, active invitations and the quiet time of that profile. For a profile that isn’t open the number of invitations is an upper limit, because a code may have been used since. After an update the browser may say that something is unknown until you open that profile once. An open chat always names the profile you write as.

**Show one code.** Choose **Show QR** on a card. Another profile opens first. Nothing is created until you choose a new or existing invitation. The screen then shows only the code, the name the other person will see, and its limits. It closes the code as soon as someone uses it or it expires.

A service can still notice that profiles connect from the same device or network. With Apple or Firebase push, profiles on a device also share one push address. Use the browser or UnifiedPush on Android for separate addresses.

**Remove a profile.** Open **Profiles → Remove this profile** and type its name. Sprigs first revokes its open invitations. If the service can’t confirm that, nothing is erased and you can try again. Removing erases the keys, chats and notes on this device. Contacts are not told. On iPhone, iPad and Mac, opening an alert of another profile meanwhile stops the removal. Invitations already revoked stay revoked.

**Leave a setup unfinished.** Choose another profile on the setup screen. An untouched setup is offered again the next time you add a profile. One that holds an invitation or a key stays until you open it and choose **Discard this setup**.

## Keep a private note

**See what waits.** Choose **Pending** at the top of the inbox. The number counts only what needs you: invitations to review, codes to compare, group invitations and message requests. The first names stand below it. Inside are also people you wait for, active invitations, and ones that ended. The inbox doesn’t repeat them. A search and the groups filter still find them. The list belongs to the open profile. A hidden inbox has none.

**An expired code** disappears once the service confirms that nobody used it. Someone may have used it in time while your app was closed. In the browser you remove it yourself, after the same check.

**Know who is who.** Open a contact’s details for how and when you were connected, when you accepted the safety code, and the code itself. Give them a nickname if two people share a name. Only this profile sees it. Your contact and your groups keep seeing the name they chose. Search finds people by nickname, their own name, your note, or the label of your invitation. An invitation can list who used it. In the details, what only you see comes first, then what you can do with the chat. Clearing, blocking and removing are last, in a part of their own.

Open a contact’s details and choose **Add private note**. Only this profile on this device can read it. It is never sent to your contact or the service. Removing the contact deletes the note. On Android, the note of a hidden contact is locked with your hidden chats PIN.

## Change your name or photo

Open **Your name and photo** in the settings of a profile. Saving tells nobody. Choose **Send to contacts** and pick each person who should get it. They see it as an offer in **Pending** and decide whether to use it. Sprigs doesn’t tell you what they decided. You only see whether it was sent.

- New contacts see your current name. So does someone you renew a connection with.
- Everyone else keeps the name they know, also in messages and existing groups. The line **as …** above a chat shows the name your messages carry there. When you make a group, Sprigs shows which name its members will see.
- You can’t take back what you sent. A contact with an older app keeps your earlier name.
- The shared photo is separate from the private picture on your profile card. **Privacy and storage** lists both. Without a shared photo contacts see your initials. Sprigs shrinks it to 128 pixels and drops its location and other details.

**When a contact changes theirs**, compare it with the old name first. Sprigs warns you if another contact goes by the same name. It can’t recognize letters that only look alike. The safety code stays the same. A name or photo never proves who someone is.

**History of names and photos** keeps the last 100 changes on this device until you clear it.

**On Android, a new name used to reach every contact as soon as you saved it.** Now you choose. Contacts who don’t get it keep the old one.

## Privacy and storage

This page lists what your contacts and the service can see, what stays on the device, and which chats take the most space. Choose a chat to delete its messages and drafts here. Other people keep their copies. If a message arrives while you decide, nothing is deleted. On Android, hidden chats aren’t counted or mentioned.

## Handles and message requests

You can exchange invitation codes without ever choosing a handle. Use invented names on a single service or two services in a shared directory.

| Task | Android | iPhone, iPad and Mac | Browser |
| --- | --- | --- | --- |
| Reserve a name or change who can write | Initials → My handle | Profile icon → My handle | Settings → My handle |
| Look up a person | + → Find by handle | + → Find by handle | Connect → Find by handle |
| Read introductions | Initials → Message requests | Profile icon → Message requests | Settings → Message requests |

The Apple interface still needs testing with Xcode. On Android the empty inbox also has **Find by handle**. On Apple choose **Connect with someone** in the empty inbox.

1. As Hans, open **My handle**. Check the service address. Android uses the current default delivery service. Changing services changes which names and pending requests you see. Switch back to see the original ones.
2. Enter **@hans**. Use 3–24 letters from A to Z, numbers or underscores, starting with a letter. Case does not matter. Your display name can use other languages. Choose carefully. The name cannot be renamed, released or reclaimed after losing the keys. Each device account can reserve one name per directory.
3. Check who can see it before tapping **Reserve handle**. A private directory belongs to one service. A shared directory copies the name and public keys to public mirrors even with a closed inbox.
4. **Nobody** reserves the name and keeps it out of lookup results. **Requests only** permits an introduction with the sender’s display name. **Anyone can send a first message** also allows short text from other members of that directory. The browser calls these choices **Closed**, **Connection requests only** and **Public inbox**. You can change this setting later. Closing stops new requests and keeps earlier ones until dismissal or expiry.
5. As Alex, open **Find by handle** and enter **@hans**. You need no handle of your own. Two independent directories can each have an @hans. Confirm the person through another trusted channel. If lookup fails, check the service and spelling, or ask Hans for a private invitation. If a key or directory changes unexpectedly, stop and check with the operator.
6. Send a request or a short message. Your display name goes with it. Check **Message requests** for the reply. The app keeps this count separate from ordinary unread messages. Introductions produce no phone notifications.

![Choosing Requests only on Android](screens/android-handles.png){width=2.2in}

If a handle changes its contact settings while you are writing, look it up again. Review what the person allows before sending. A connection request carries your display name without a message.

**Receiving a request.** A display name is supplied by the sender. Anyone can call themselves Hans. Each request expires within 24 hours. Reply once, dismiss it, or block further requests from this profile. A reply expires separately. Blocking requests has no undo control in this build. Manage existing conversations separately. Someone with another profile can contact you again.

**If a reply is interrupted.** Refresh or reopen **Message requests**. Choose **Retry saved reply** to try the same reply and invitation again. If you see **Finish removing request**, the reply was sent. That button only finishes the remaining steps. Do this before the request expires.

**Moving to a private chat.** When offered, choose **Invite to private chat** instead of replying. The other person opens the invitation within 15 minutes. Compare the full safety codes outside Sprigs. Both people must approve. If the button is missing, check the [relay options](#check-a-relay-before-joining).

See the [directory guide](../protocol/DIRECTORY.md) for what each operator can see and the [security review](SECURITY.md) for remaining risks.

## Find a conversation

Tap a name to continue the most recently edited draft. With no draft, the app goes to the newest unread message, then **Main** if everything is read. On Android and the web, tap the unread number to skip drafts. The number beside a name combines unread messages in all visible topics. Expand a person or group to pick a specific topic.

Use **All**, **Unread**, **Groups** and **Drafts** to filter the list. Search by person, group or topic. In the browser, select the chat header to change topics. When reading older messages, tap the down arrow to catch up.

![The Android inbox with a draft and an unread message](screens/android-chats.png){width=1.95in}

Tap a message to see available actions. On Android and the web, choose **Reply** to quote a message in that topic. You can delete your local copy, move your own message to another visible topic, or request a recall. Recall cannot erase screenshots, saved files or a copy someone already saw. Tap a chat header to search or manage it. **Block contact** rejects future requests using that same profile key. A newly created identity can make a new request.

In Android or browser chat details, **Rename for me** changes only your label. To archive a topic, read its messages and finish or discard its draft. Open the topic list to find it again. A new message restores it automatically. **Clear this topic for me** deletes local messages and the draft after confirmation. The topic and its privacy settings remain.

Use a short, unused topic name of up to 64 characters. Some emoji take two or more places. Main and Allgemein are reserved. You can correct an invalid name without losing the message.

### Make a group

Use **+ → New group** on Android or **Connect → New group** in the browser. Choose approved contacts connected through the service you use for the group. **Chat while the owner is offline** starts checked in the packaged clients for same-relay groups. Leave it on to let members chat while the owner is offline after setup. One invitee still leaves space for later additions unless you choose **Limit to two people**. Creating or joining an MLS chat disables profile transfer permanently in this build. Turn off MLS to invite people on other relays or older builds. Existing groups retain their original delivery mode.

The owner invites people and each invited person decides whether to join. Existing members do not vote. New members get future messages. No one gains a private conversation by joining.

If the owner removes you and invites you back, accept the new invitation to rejoin. History kept on your device stays available. You receive new group messages after acceptance and skip messages sent while away. Both you and the owner need the updated app. Choosing **Delete for me** as owner still lets the original author move or recall the message for other members.

In a compatibility group the owner’s device forwards group messages. It needs to sync before other people will see them. The owner is a trusted participant. Blocking someone directly does not exclude them from groups owned by somebody else.

### On iPhone, iPad and Mac

These controls are in the SwiftUI source and still require an Xcode build and device checks. Choose your delivery address and create a profile. If your service offers multiple registration options, select one. Use an invitation code or an offered sign-in method. Return from sign-in with the verification code. For manual enrollment, [share your request code](APPROVAL.md) privately with the person managing the service and choose **Check approval** once approved. Under your profile choose **Turn on app lock**. Authenticate with Face ID, Touch ID or your system credential. When the app returns from the background, choose **Unlock your inbox**. App lock covers this installation. App lock and the hidden inbox have separate controls.

**Hide a conversation or topic.** Open a chat and tap the current topic name. Choose **Hide conversation** to hide the person or group, or **Hide topic** to hide just that named topic. Main stays visible unless you hide the entire chat. On first use, enter and confirm a separate 6–12 digit PIN. Keep it safe. There is no PIN reset.

**Read or restore.** Open the profile menu → **Hidden chats** and enter the primary PIN. Use the topic menu → **Show in inbox** to restore a conversation or **Unhide topic** for a single topic. Restoring a conversation keeps separately hidden topics private. Choose **Done** or switch away from the app to close the hidden inbox.

**Decoy PINs.** In Hidden chats choose **Set an alternate PIN**. Use a different PIN each time. Each alternate opens an empty hidden inbox and ends temporary alerts. The primary PIN still opens your hidden conversations. After five failed attempts, wait 30 seconds. Hiding stays local unless you link your devices for privacy sync. Other participants keep their copies. A PIN cannot guarantee safety under pressure or conceal all evidence on a device.

Use **+ → New group** to choose existing contacts. Each invited person chooses **Join group** for themselves. Open **Members** to invite or remove someone as owner. You can leave a group without adding any of its members as direct contacts. The owner needs to sync to deliver messages.

Use the topic menu to switch topics, rename a topic locally or archive it. Open a message’s context menu to reply, delete your local copy, move your own message or request recall. Use the trash menu to block a direct contact and the profile menu to unblock. Unblocking requires a new invitation to resume chatting. Deleting a local copy hides that message in your inbox. The encrypted event log may still retain the original.

Use **+** beside the message field for photos and files. On iPhone, camera capture is available when supported. Review the attachment before sending and tap a received file to save a copy. Saved files leave the encrypted app.

### Send photos and files

When Sprigs is open and unlocked on iPhone or Android, supported photos download automatically and appear in the conversation. Sprigs fetches up to four unread photos in advance and loads others as you scroll. This uses mobile data when you’re away from Wi-Fi and counts toward the service’s download limit. Android keeps downloads manual in hidden chats.

If a download fails, reconnect and tap **Retry** on iPhone or **Retry photo** on Android. Recent photos may still appear offline until Sprigs frees the memory or the app closes. To keep a copy, tap the filename on iPhone or open the message actions on Android and choose **Save a copy**. Sprigs never adds photos to your gallery automatically.

On Android tap **+** beside the message field. Select a photo or video, choose an audio file or document, or take a quick camera picture. Camera capture requests a full JPEG. Choose a smaller image if it exceeds 8 MiB. Photos may include location metadata.

Files must be between 1 byte and 8 MiB. Downloads expire with the service’s retention period, normally seven days. In a browser, choose **+** and select a photo or file, or use the camera on supported phones. If the service reaches its monthly download limit, text still works. Ask your operator about availability before a file expires. Only download files you trust. Saving a copy places it outside the app’s privacy controls.

### Voice messages

While the message field is empty, its button is a microphone. Tap it once and speak. You don’t have to hold it. Tap **Stop**, listen, then send or discard. A recording ends after two minutes. If you leave the chat, the microphone stops and what you said waits there for review. A locked app or another profile discards it.

**Send** stores a text on this device first. From then on it goes out once, also if the service was away or you closed the app meanwhile. If your device refuses to store it, nothing was sent. The text stays in the field and you can try again.

**Photos, files and recordings need the service at that moment.** Their contents are uploaded first, and only then is the message stored. Without a connection nothing is sent and nothing waits in the background. Sprigs says so. A recording stays open for another try. It isn’t stored, so it is gone when you close the app. Choose a photo or file again if it is no longer shown.

| Without a connection | Browser | Android | iPhone, iPad, Mac |
| --- | --- | --- | --- |
| Texts in a private chat | All wait | All wait | All wait |
| Texts in a group | All wait | All wait | All wait |
| Photos, files, recordings | Don’t wait | Don’t wait | Don’t wait |
| Waiting texts go out | While the tab is open | By themselves, once Android allows it | While the app is open |

The browser page itself can’t be opened while its service is away.

Someone else’s message shows its bars and length once you have played it. After that you can drag along the bars. Only the message that is loaded can be moved in. Tap **1×** for one and a half or double speed.

**Write out on this device** turns speech into text without sending it anywhere. It appears only if the system can do that offline in one of your languages: on most recent Apple devices, and in some versions of Chrome, where it takes as long as the message. Apple asks for speech access first. Android doesn’t offer it, because its speech recognizers may listen to the microphone instead. The text can be wrong. Only you see it, and the search finds it.

**Keep on this device** in a message’s menu stores it here, so that it still plays when the service has deleted its file, normally after seven days.

**Remove voice messages from this device** under **Privacy and storage** is off. Turn it on to remove read ones after 7, 30 or 90 days. It first tells you how many go at once. Kept and unread messages stay. This can’t be undone.

Some browsers record in a format that iPhone, iPad and Mac can’t play. Save the file there and open it in another app.

## Notifications and temporary alerts

Moving an unread message between topics can change a badge when one topic is muted. The move itself stays quiet. A genuinely new message can still alert you if another message was recalled at the same time.

**To end all temporary alerts now**, hold the Android app icon and choose **End temporary alerts** (some launchers shorten this to **End timers**). You can also tap your initials and choose **End temporary alerts**, or use that button on the app lock screen. No PIN, confirmation, network or list of active timers is required. The action always looks the same. It leaves regular notifications enabled. Other devices keep their own settings.

### Quiet time

Choose **Quiet time** in the settings of a profile. Start it for 1, 4 or 12 hours or until you turn it off, or add up to eight weekly times. It belongs to that profile only.

While it lasts, nothing in that profile alerts you. It wins over chats and topics you haven’t muted, and over temporary alerts. Messages still arrive and count as unread. If something is still unread afterwards, you get one alert. Ending a weekly time early skips the rest of it once.

Times follow the clock of the device. When clocks change, quiet time ends at the first minute outside your chosen time.

| Where | The alert afterwards |
| --- | --- |
| Android | A system job. Android can delay it while the device sleeps. |
| Apple | Scheduled when a message arrives during quiet time. Opening the profile removes it. |
| Browser, tab open | At once. |
| Browser, tab closed | With the next message, or when you open the tab. |
| Safari, tab closed | None. Safari must show something for each message, so you see one notification without sound instead. |

### Android

1. Tap your initials and enable **Background notifications**. Grant notification permission. The selected profile checks periodically, usually every 15 minutes or later. When available, choose **Delivery** to select a UnifiedPush distributor, Firebase in a configured build, or periodic checks only. The phone shares its push endpoint with enrolled, active services when push is enabled. Choose periodic checks if you prefer to avoid that link.
2. For a hidden chat, open **Hidden chats** with the real PIN, select the chat, then open its details. Choose **Temporary alerts for this topic** for a narrow exception, or **Temporary alerts for this chat** for all topics of a hidden contact or group. A chat timer replaces narrower timers there. For an ordinary muted topic use the same topic action in details.
3. Choose **1, 4, 12 or 24 hours**. Check the end time in details. Use **Turn off** there to end one permission. **End temporary alerts** ends all of them across all profiles on this installation. A successful alternate PIN entry does the same. An Android reboot cancels all remaining timers. Switching apps seals hidden history without ending the timer.
4. While Sprigs is in the background, an eligible temporary alert displays only the app name and a generic message. It adds no badge count. Tap to open Sprigs normally. The alert never opens a hidden topic or bypasses the PIN. Use Android notification channel settings for sound and vibration. Launcher behavior can vary.

An exception applies when a new message reaches the device during the window. An earlier offline message could arrive during that time. A delayed wake after expiry cannot trigger a temporary alert. Normal delivery and unread history continue. Cancellation attempts to remove the current temporary notification. A notification log, accessory or another person may already have seen it. Leave timers off when any indication of activity would be unsafe.

### Apple

In the profile menu choose **Turn on notifications** and grant permission. In a muted topic menu, **Temporary alerts** offers the four durations. **End temporary alerts** is in the profile menu and on the app lock screen. On iPhone the app icon also has a quick action after activation. Apple timers end if the process exits. Signed Apple builds and real provider delivery still require testing. Hidden chats stay silent by default and do not add to the app badge. To allow a temporary generic alert, unlock Hidden chats with the primary PIN and choose **Temporary alerts** in that topic’s menu. Background delivery can be deferred while the phone is locked or the application has been force-closed.

### Browser

In **Settings** choose **Turn on alerts and badges**. Ordinary unmuted messages count toward the tab title and supported app badges. Mute a topic or pin a chat in its details. Muted topics still show unread counts in the inbox. With desktop notification permission, choose **Temporary alerts** on a muted topic to allow a generic alert while this tab stays open. Use **Settings → End temporary alerts** to stop every timer. Closing or reloading ends them.

**When you tap a web notification**, Sprigs opens the person or group, selects the topic and highlights the unread message. Your other drafts stay in place. If several messages arrive together, the newest eligible one gets the alert. If someone moved the message, Sprigs follows it to its current topic if it is still unread and unmuted. A stale alert and a temporary alert for a muted topic can bring the inbox forward without selecting a conversation.

For background delivery, use **Settings → Get alerts with this tab closed** and allow notifications. This also turns on alerts and badges. Check Settings again for registration. **Only alert me with this tab open** withdraws the browser subscription. Reopen at least weekly to renew. Some browsers show a general activity notice even without a chat alert. Linked phone topics and connection requests stay out of app notification counts. Hidden chats stay silent unless you set **Temporary alerts** in a hidden topic’s details. This exception lasts only in the open tab and never adds a badge. See the [phone guide](WEB-PUSH.md) and [provider limitations](PUSH.md).

## Sync hidden chats across devices

Suppose you chat with Nora from both your iPhone and your laptop. Each has a separate Sprigs profile. You can link the profiles so that hiding Nora on either device hides her on the other one when the change arrives. Each device keeps its own private keys, PINs and drafts. The default link only syncs hides. You can also authorize message history and replies.

1. Use updated test builds on both devices. Connect the two profiles with a normal Sprigs invitation. Approve only after comparing all eight groups of the safety code on your own two screens. An ordinary connection alone never enables privacy sync.
2. Open **Hidden chats** under your profile on Android or iPhone, or in **Settings** on the web. Set up a PIN on each if needed. Open the hidden inbox with each device’s primary PIN.
3. Choose **Sync hidden chats** on both devices. On the iPhone choose your laptop. On the laptop choose your iPhone. Check the safety codes again. Stop if anything differs.
4. For a full message link, turn on **Sync messages** on both devices. This shares existing and future messages, files and hidden conversations in both directions. Each device can send as you through the other. Only grant this to a device you control. Leave it off on both screens for hides alone. To change modes, stop the old link and pair again.
5. Choose **Show device code** on one screen. On the other screen choose **Scan device QR code** or enter the 12 characters within five minutes. Choose **Enter device code**. If your browser cannot scan, display the QR code there and scan with the phone. Confirm the connection yourself. Never send anyone the code or scan a code someone else sends you.
6. Keep both apps connected. Reopen the device entry and check the active mode on both screens. Open each primary hidden inbox again if earlier protected history has not appeared. If the code was incorrect, stop the pending link and try a fresh code. Link each pair separately.

**How do I reply from the laptop?** Open **Nora · Phone** to see messages from your phone’s conversation with Nora. Choose Main or a named topic. Your reply waits for the phone to come online and send it as you. If you also know Nora directly on the laptop, that conversation stays separate. Groups work the same way. Keep both devices online during the initial copy. Files can expire or be unavailable on another relay. Local deletions, drafts and read status stay on that device.

**What matches?** Sprigs checks the contact’s verified public key. Two contacts named Nora with different keys remain separate. A direct topic matches by its topic ID or the exact original title under the same contact. Two independently created “Travel” topics can both be hidden. A local rename has no effect. Groups must have the same owner key and group ID. Group topics require a shared topic ID.

**What changes?** Pairing sends existing hides and future hide actions in both directions. The receiving device can apply a hide while its hidden inbox is locked. A rule can wait for a matching contact or topic to arrive later. Restoring a chat or topic requires the primary PIN on each device. A linked device cannot remotely reveal your chats. Decoy PINs cannot authorize links.

**Offline devices.** A disconnected device can still display a conversation or an earlier notification until it processes the change. Relay retention limits also apply. Check each screen before relying on a hide. Choose **Stop sync** in the device entry to stop locally and notify the peer. Check both screens if a device was offline. Existing hides stay in place. Stopping removes the linked views on each device when it processes the stop. It cannot erase saved files or copies someone has already kept. The separate Android browser-topic feature below can forward new text.

## Privacy on Android

- **Lock when I leave** uses Android biometrics or the device screen lock. Turn it on under your initials. It gates the screen. The running app can still use its keys.
- **Hide topic** hides a named topic. **Hide conversation** hides the entire person or group. Open **Hidden chats** under your initials to see hidden items with your separate 6–12 digit PIN. Leaving the hidden inbox or switching apps closes it.
- An additional PIN opens an empty hidden inbox. You can add further PINs without seeing a list or setup indicator. There is no forgotten-PIN reset. On Android, the real PIN also unlocks the encrypted hidden history. After upgrading an older profile, enter it once to enable that protection. Use a long, unique PIN. It cannot guarantee concealment during an inspection of the device, a backup or another participant’s screen.
- Hidden chats stay silent by default. They never contribute a visible search result, ordinary unread count or notification badge. Only an explicit temporary exception permits a generic alert.

## Personal and work delivery

Tap your initials → **Delivery services**. The preconfigured service in the simulator is for testing. A separately installed APK needs a reachable service or development port forwarding. To keep identities separate, [create a second profile](#use-more-than-one-profile) before adding an employer’s service.

1. Choose **Add a service**, enter the exact HTTPS address your operator gave you, and choose **Check service**. Verify the address before entering an invitation or signing in.
2. Use a method offered by that service. For an invitation, enter your invitation code. For manual review, tap **Copy request code** and [follow the approval steps](APPROVAL.md), then tap **Check approval**. For email use the code from your mailbox. For Google, Apple or company sign-in, return to the original app and enter the browser code. Never send that code to anyone.
3. Select **Make default** for new connections. Existing chats keep their original delivery service. A connection code and an invitation code do different jobs. Both people must approve a chat even when they use the same service.
4. If the private service permits sponsorship, open an approved person’s details → **Invite to a relay** and choose the service. They receive an invitation in Main tied to their existing profile key. They must redeem it from that profile. A forwarded copy does not work with another key.

### If you lose trust in a service

Take Android offline. Tap your initials → **Delivery services** → **Pause delivery**. Repeat on each affected profile and device. You can still read your history. Pending messages wait on the device. Existing conversations on other services can continue when you reconnect.

Choose a trusted service as the default for new chats. Changing this setting cannot move an existing conversation. Keep the old profile and history. Removing a contact deletes its local chat. Before using **Resume delivery**, confirm with the original operator through a separate channel that they still control the address. Resuming can send waiting messages.

Avoid opening a website after its domain changes hands. A new operator can change the code your browser runs. See the [continuity guide](CONTINUITY.md) for recovery choices and limitations.

### Find credits

On Android tap your initials and scroll to **Licenses and credits**. In the browser inbox open **Settings** → **Licenses and credits**. The app or your own relay supplies this text.

## Browser

**Phone setup.** Install before joining when possible. On iPhone or iPad, use Safari → Share → Add to Home Screen and select Open as Web App if offered. Launch from the icon for Web Push on iOS or iPadOS 16.4 and later. On Android use Install app or Add to Home screen in a supported browser. The installed app can have separate storage and require new approval. Keep the original browser data. The web app needs connectivity to load. Use your device’s screen lock to protect the whole browser.

Open the connected browser inbox from the private preview or the relay’s `/ui/` path. Create a test profile and use **Connect**. It has its own encryption keys. Keep a single tab open for each profile. Clearing site data or closing a private browsing session can lose that identity and its history.

![The connected inbox with people, topics and a group](screens/connected.png){width=5.8in}

### Hidden chats in the browser

1. Open a person or group and choose **Details → Hide conversation**. To keep Main and the other topics visible, select a named topic and choose **Details → Hide topic**. The first time, choose and confirm a separate 6–12 digit PIN. Use a long, unique PIN. There is no reset.
2. Open **Settings → Hidden chats**. Enter the primary PIN to read and reply. Hidden chats and topics stay out of ordinary previews, search, unread counts and badges. Choose **Done** or switch tabs to lock the hidden inbox. On a narrow screen, go back to the list to find **Done**.
3. Choose **Set an alternate PIN** inside Hidden chats. Each alternate PIN opens an empty hidden inbox and stops temporary alerts. You can set more than one. After five failed attempts, wait 30 seconds before trying again.
4. To restore a chat, open it with your primary PIN and choose **Details → Show in inbox**. Separately hidden topics stay hidden. To restore one of those, choose **Details → Unhide topic**.

Each browser profile has its own keys and privacy settings. To hide matching chats automatically, [link your devices](#sync-hidden-chats-across-devices). Other people keep their messages. Shared groups can still show a person’s name. Hiding the Android contact that supplies a linked view disconnects and erases that view in this browser.

The browser trusts the site to deliver safe code. A PIN cannot hide every trace of activity from someone inspecting the device, a backup or downloaded files. Use test data and a trusted site.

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

### Move your browser profile

Use **Settings → Protect against automatic cleanup** to request persistent storage. The browser may refuse this request. Clearing site data still deletes the profile.

1. Complete outstanding sends and disconnect phone links. Open **Settings → Export browser profile** and download the encrypted file. Store the recovery code separately. Anyone with both can use your identity.
2. Close the original browser profile. Use only one active copy. Restoring an old file can lose newer messages or repeat previous actions.
3. In an empty browser profile, open the exact same trusted site. Select **Restore browser profile**, choose the file and enter the recovery code. The service must still approve the device. Check your contacts and send a test message before removing the old copy.

The export includes the browser identity, contacts, conversations, drafts and saved file keys. Hidden history stays encrypted under your original hidden chats PIN. Keep it when moving profiles. Earlier exports may contain copies from before you hid a chat. It does not extend file retention or recover a revoked device. It cannot move your identity to a different website.

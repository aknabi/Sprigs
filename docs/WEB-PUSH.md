# Sprigs on your Home Screen

## 1 · Let people choose browser notifications

**For the relay owner.** Use a relay with a working secure address. On an existing server, back up your data and install the r8 update with the same Docker project and volume. Keep the existing setup. The update leaves notifications off unless a provider was already configured.

1. Reload the dashboard and sign in as an owner. In **Overview**, select **Manage alerts**. You can also open **System → Browser notifications**.
2. Select **Enable browser notifications**. Enter a contact email for the service and confirm. Browser providers receive this address for delivery issues. Sprigs keeps its signing key in the private relay volume. You need no Apple or Firebase developer account.
3. Choose **Send test notification**. Allow notifications if asked. Confirm with your passkey and check the result below the button. Keep this page open for up to a minute. Click the alert to return to **System** and see confirmation. Sign in if locked. On iPhone, install the dashboard separately from the chat app.

![Browser notifications card with a separate test for the owner](screens/web-alerts.png)

**What counts as success?** A provider can accept a request while a phone is offline. Wait for the dashboard to confirm this browser received the test. The test only checks your dashboard browser. On Mac, choose the dashboard site in **System Settings → Notifications** for banners and sound. Check Focus too. If a test fails, share only the short error below the button. The four counts above it exclude tests.

**To pause delivery**, use **Change settings → Turn off for everyone**. Chat still works. If the dashboard says the server manages notifications, keep using the existing provider configuration.

## 2 · Set up the chat app on your phone

**For anyone using the relay.** Open your relay’s secure chat address ending in **/ui/**. Install before joining if possible. An installed app may have separate storage and ask for approval as a new device. If you already have chats in a browser, keep that profile. Clearing site data can erase your keys and history.

- **iPhone or iPad** · On iOS or iPadOS 16.4 or later, open the chat in Safari, tap **Share → Add to Home Screen**, then **Open as Web App** if offered. Launch Sprigs from the new icon. A bookmark that opens a regular tab cannot receive iPhone Web Push.
- **Android** · In a supported browser such as Chrome, open the menu, select **Install app** or **Add to Home screen**, and launch Sprigs from the icon.

Join the service or open your inbox. Choose **Settings → Get alerts with this tab closed** and allow notifications. Open Settings again to check the registration. Use **Only alert me with this tab open** to stop background alerts.

![Settings on a phone showing the closed-tab alert option](screens/phone-inbox.png)

**Try it with a friend.** Close the chat window. Have an approved contact send a message in an unmuted topic. Look for a generic “New message” alert. Tap it to open the right chat and topic at the highlighted unread message. A draft can wait. If the message is no longer available or unread, Sprigs won’t jump to another message. Badges depend on browser and phone support.

**If nothing appears**

- Open the inbox to check for mail. Reopen it at least weekly to renew the seven-day registration. Check permissions, Focus, battery restrictions and muted topics. Force-stopping a browser can prevent alerts.
- If Settings says to keep the tab open, check the relay and browser support. Try switching closed-tab alerts off and on. Leave site data intact.
- Some browsers show a general activity notice when they wake. For a hidden inbox with separate PINs, use the Android app. Temporary alerts for muted web topics end when you close or reload the tab.

This is a pilot build. Use sample messages and identities while testing.

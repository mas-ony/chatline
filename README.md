# Chatline

WhatsApp Web as an Android app. It runs WhatsApp's own page, <https://web.whatsapp.com>, fits it to a phone
and links to your account like any other linked device. The app has no server of its own: your chats go
between WhatsApp and your phone, nowhere else. It is written in Kotlin and runs on Android 10 and later.

Chatline is an independent app. It is not made, approved or supported by WhatsApp or Meta, and none
of their code, icons or pictures are in this folder. The page comes from WhatsApp each time it is loaded.

## Install and link

You need JDK 17 and the Android SDK (platform 37.1). On this computer both are in `~/development`:

```bash
export JAVA_HOME=~/development/jdk-17 ANDROID_HOME=~/development/android-sdk
./gradlew :app:assembleRelease                 # app/build/outputs/apk/release/app-release.apk
$ANDROID_HOME/platform-tools/adb install -r app/build/outputs/apk/release/app-release.apk
```

1. Open the app and allow notifications and running in the background. Both are needed for new messages.
2. Link it to your account:
   - **WhatsApp is on another phone:** there, open Settings → Linked devices → Link a device, and scan the
     QR code that Chatline shows.
   - **WhatsApp is on the same phone:** choose **Log in with phone number** under the QR code, and type the
     code you get into WhatsApp.

   A QR code is valid for a minute at most, and WhatsApp then shows the next one. The app gets a new one each
   time you come back to it. If the page says "Select to reload QR code", tap that. Always scan the app itself:
   a picture of the code is too old by the time you use it.
3. To end it, log the device out in WhatsApp under Linked devices, or choose Log out in the app.

The release APK is signed with this computer's debug key. That is fine for your own phones; a store needs
its own key.

## What the app adds to the page

- **Phone layout.** The chat covers the list instead of needing a wide window. On a tablet, or with the
  phone turned sideways, WhatsApp shows both.
- **Back** closes one thing at a time: keyboard, menu, dialog, panel, chat, and then the app. The keyboard
  only comes when you tap a text field, Reply, Edit or Search.
- **Notifications** with name, text and picture, one for each chat. A tap opens the chat.
- **Photos, files, camera and voice messages** through Android's own windows and questions.
- **Saved files** go to Downloads.
- **Links** open in your browser, and dark mode follows the phone.
- **It stays connected** when it is closed, after a restart of the phone, and when the network comes back.

## Limits

- **It can do what WhatsApp Web can do**, and no more. Calls are greyed out: WhatsApp's page says that this
  browser does not support them.
- **It needs a permanent notification.** WhatsApp sends push messages only to its own app, so the page has to
  stay loaded, which takes memory and battery like an open browser tab. "Reload the page" in that
  notification helps when something hangs.
- **Messages can be some minutes late** while the phone sleeps. It wakes up every 5 to 9 minutes to check the
  connection. Some phones also stop apps in the background on their own: allow it in the phone's settings.
- **Part of a message cannot be selected.** A long press opens WhatsApp's menu, which can copy all of it.
- **The risk for your number is low, but not zero.** WhatsApp's own code does all the talking, and the app
  changes only how the page looks and behaves on the phone. Still, WhatsApp
  [does not support unofficial apps](https://faq.whatsapp.com/1217634902127718) and could end the link or
  block an account.
- WhatsApp allows four linked devices, and logs them out when the main phone is not used for 14 days. The app then
  sends a notification.
- **After a reload of the page**, a tap on an older notification opens the app, but not the chat.

## How it works

| File in `app/src/main` | What it does |
| --- | --- |
| `assets/page.js` | Runs before WhatsApp's scripts: notifications, QR code, saving files, layout, keyboard, Back |
| `kotlin/…/Page.kt` | The page itself, loaded once for the whole app, and the messages from `page.js` |
| `kotlin/…/MainActivity.kt` | Shows the page; asks Android for files, microphone and camera |
| `kotlin/…/ConnectionService.kt` | Keeps the page running while the app is closed, and starts it with the phone |
| `kotlin/…/Notifier.kt`, `Downloads.kt` | Android notifications; files into Downloads, piece by piece |

**When WhatsApp changes its page**, only `page.js` has to follow. It finds things by WhatsApp's own marks,
such as `#side` (the list), `#main` (the chat) and `data-testid="drawer-middle"`. If one is renamed, that part
falls back to WhatsApp's wide layout, and the chats keep working. To look at the page inside the app, install
the debug build and open `chrome://inspect` in Chrome on the computer.

## Tests

```bash
./gradlew :app:connectedDebugAndroidTest       # needs a phone or an emulator, but no account
```

They use an empty page under WhatsApp's address and do what WhatsApp's page does: announce a message, save a
file, answer Back, show a QR code, lose the link, go to the background and crash. One test opens WhatsApp's real
login page on a narrow screen, so it needs the internet. The debug build is a second app beside the release build,
so the tests never touch a linked account.

## License

MIT ([LICENSE](LICENSE)). It covers the code in this folder, not WhatsApp's page, which stays WhatsApp's own.

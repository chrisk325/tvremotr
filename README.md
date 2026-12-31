# TV Remotr

A sleek Android remote for any Android TV, Google TV or Android TV box, over your home network. **Most TVs
need nothing installed.** Boxes without Google's remote service get a small companion app, the receiver.

<p>
  <img src="docs/screenshots/remote-light.png" width="24%" alt="Remote, light theme">
  <img src="docs/screenshots/remote-dark.png" width="24%" alt="Remote, dark theme">
  <img src="docs/screenshots/numbers.png" width="24%" alt="Number pad">
  <img src="docs/screenshots/more.png" width="24%" alt="More buttons">
</p>

## What it does

- **Finds TVs by itself**, or connects by IP address. Pair once with the code shown on the TV.
- **D-pad, swipe touchpad and number pad.** Holding a button is a real long press on the TV;
  arrows, volume and channel repeat.
- **Keyboard** that types on the TV as you type on the phone. It opens by itself when a text field is
  selected on the TV, and starts from the text that's already there.
- **Voice**: talks to the TV's own voice search where there is one. Everywhere else the phone turns speech into
  text and types it on the TV.
- Power, back, home, menu, volume, mute, channels and media controls, plus input, HDMI 1–4, guide, info,
  captions, audio track, recording, color buttons, sleep and more behind the **⋯** button.
- **App shortcuts** picked from the apps on the TV. The full list needs the receiver app; Google's built-in
  service doesn't share it, so other TVs offer the apps they were seen using.
- The phone's **volume buttons** control the TV while the remote is open.
- **Now playing**: title, artwork and progress of what's on the TV, with seeking. Needs the receiver app.
- **Cast your phone** to the TV, screen and sound. Needs the receiver app; for other TVs the button opens
  Android's own casting.
- **Screenshots and recordings of the TV**, saved to the phone's gallery. Needs the receiver app. Recordings
  are 720p at 60 fps, and straightened if a projector's keystone correction bends them. Sound needs Android 10 or newer on the TV and an app that allows it, and protected video such as Netflix comes out black.
- A **quick settings tile** that opens the remote.
- Several TVs, automatic reconnect, and a TV that changes address is found again.
- Material 3 Expressive design: wallpaper colors, light and dark, shape-morphing buttons, and layouts
  for small phones, landscape and tablets.

## Install

You need a phone with Android 8.0 or newer. Build the APK (below), copy it to the phone and open it.

1. Put the phone on the same network as the TV. The TV can be on Wi-Fi or Ethernet.
2. Turn the TV on, open TV Remotr and tap your TV.
3. Type the 6-character code that appears on the TV.

### If the TV isn't found: the receiver

Certified Android TVs have a remote service built in. Many cheap boxes, and phones or tablets used as a TV,
don't. For those, install **TV Remotr Receiver** on the TV (for example from a USB stick) and open it:

1. **Allow button presses:** turn on TV Remotr Receiver under Accessibility.
2. **Use the phone's keyboard:** enable TV Remotr keyboard, then select it.

The TV then appears in the phone app by itself, and pairs with a code like any other. It starts with the TV.
The receiver works on Android 5.0 and newer. It can't do voice search, and which extra keys work depends on
the app in front. On a TV that has Google's
service, the receiver runs beside it and is listed as "(Receiver)". Pick that entry for screenshots, screen
recordings and the full app list.

### If something doesn't work

| Problem | Try |
| --- | --- |
| The TV isn't listed | Use **Enter IP address**. Guest networks and "AP isolation" on the router block devices from seeing each other. |
| Pairing fails | On the TV: Settings → Apps → See all apps → Show system apps → **Android TV Remote Service** → clear storage, then pair again. |
| The power button turns the TV off but not on | The TV leaves the network in standby. Look for a "network standby", "quick start" or "wake on network" setting on the TV. |
| Typing does nothing in one app | Settings → Send typing as → **Key presses**. |
| A button does nothing | TVs ignore keys they don't have, such as channels on a streaming stick. |

It doesn't work with TVs that don't run Android TV or Google TV (Samsung Tizen, LG webOS, Roku, Fire TV).

## Build

Needs JDK 17+ and the Android SDK, or just open the project in Android Studio.

```sh
./gradlew assembleRelease   # app/build/outputs/apk/release and receiver/build/outputs/apk/release
./gradlew testDebugUnitTest :protocol:test # unit, protocol and UI tests; screenshots go to app/build/screenshots
./gradlew connectedDebugAndroidTest # discovery test, on a device or emulator
```

The release build is signed with your machine's debug key so that it installs right away. Set up your own
signing key before distributing it.

## How it works

Every Android TV ships with Google's *Android TV Remote Service*, which is what the Google TV app talks to.
TV Remotr speaks the same protocol (version 2):

| Step | Port | |
| --- | --- | --- |
| Discovery | mDNS | Browses for `_androidtvremote2._tcp`. |
| Pairing | 6467 | Mutual TLS. Both sides prove they know the on-screen code, which is tied to both certificates. |
| Control | 6466 | Mutual TLS carrying small protobuf messages: keys, text, app links, voice, volume. |

The phone's key never leaves the phone, and the app remembers the TV's key, so another device can't pose as
the TV later. The app talks only to the TV; there are no servers, accounts or analytics. Voice typing
uses the phone's own speech service, which may go online.

The receiver implements the TV's side of the same protocol, so the phone app can't tell the difference. It
presses keys through Android's accessibility and keyboard services, the only ways an ordinary app may.

```
protocol/     wire format, TLS, pairing, and both ends of the connection
media/        capturing and encoding sound, shared by both apps
receiver/     the companion app for TVs without a remote service
app/src/main/kotlin/dev/tvremotr/app/
  remote/     keeps the connection alive; typing and voice
  net/        discovery and Wi-Fi/Ethernet routing
  data/       paired TVs, shortcuts, settings
  ui/         theme, buttons, screens
```

## Credits

The protocol isn't officially documented. The message definitions come from the work behind
[androidtvremote2](https://github.com/tronikos/androidtvremote2). The typeface is
[Google Sans Flex](https://fonts.google.com/specimen/Google+Sans+Flex), a Latin subset under the
[SIL Open Font License](licenses/GoogleSansFlex-OFL.txt), and the icons are Google's Material Symbols
(Apache 2.0). Not affiliated with Google.

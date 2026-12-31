# PhoneShine

Play your Android phone's games on a PS Vita. The phone runs the game and streams it over Wi-Fi; the Vita shows it and
sends back its buttons, sticks and touchscreen. Like Sunshine and Moonlight, but the phone is the host and no PC is
involved, not even to install it.

| | |
|---|---|
| `PhoneShine.apk` | the phone app (Android 10 or newer). It carries the Vita app inside it. |
| `PhoneShine.vpk` | the Vita app (needs HENkaku or Ensō, and VitaShell) |

## Install, with only the phone

1. Open `PhoneShine.apk` on the phone and install it. Android asks you to allow installs from the app you opened it with.
2. Put the Vita on the same Wi-Fi as the phone, or on the phone's own hotspot.
3. In PhoneShine on the phone, tap **Install on Vita**. A QR code appears.
4. On the Vita, open VitaShell. In the list of drives, press ○ to open its QR scanner, and point the back camera at the code.
   Confirm the download and the install. Use VitaShell's scanner, not a camera app or a web browser.

   Got a `.zip` instead? A browser downloaded it. It is the same file: rename it to `PhoneShine.vpk`, without unpacking it.

   No luck with the scanner? In VitaShell press Select to start its FTP server, then copy `PhoneShine.vpk` to `ux0:/download`
   with any FTP app on the phone, and open it there.
5. Open PhoneShine on the Vita. Type the 12-character code it shows into the phone app, under **Pair**. You do this once.

## Controls

Pick one, on the phone:

* **Touch controls** work on every phone. The Vita's sticks and buttons press the game's on-screen controls. Turn on
  "PhoneShine controls" in Android's accessibility settings. If Android 13 or newer says the setting is restricted, open the
  phone's App info page for PhoneShine, tap ⋮, choose **Allow restricted settings**, and try again.
* **Controller mode** makes the Vita a real gamepad, for games that support one. Touch is also faster this way. It needs
  the free [Shizuku](https://shizuku.rikka.app/) app, which on Android 11 or newer starts without a PC through
  Wireless debugging. Start Shizuku again after each reboot of the phone.

The layout for touch controls fits Roblox's standard buttons: left stick walks, right stick looks around, ✕ jumps, R taps the
middle of the screen. **Edit button positions** lets you drag every control to where another game has it, on top of a screenshot.

### Only a hotspot, no Wi-Fi

Picture, sound and **touch controls** need no Wi-Fi network: join the Vita to the phone's hotspot and play.

**Controller mode** needs one only to start Shizuku. Android refuses wireless debugging unless the phone has joined a Wi-Fi
network, and its own hotspot does not count. So, once after each reboot:

1. Join any Wi-Fi you trust: a friend's, or the hotspot of a second phone. The Vita does not need to be on it.
2. In Developer options turn on USB debugging and Wireless debugging, start Shizuku, and allow controller mode in PhoneShine.
3. Leave the Wi-Fi and turn on your hotspot. Shizuku should keep running until the phone restarts. Leave USB debugging on, and turn
   on "Disable adb authorization timeout" if you have it.

With no other network ever in reach, the only other ways to start Shizuku are a computer with a USB cable, or a rooted phone.

## Play

1. Phone: open PhoneShine, tap **Start**, and allow sharing the whole screen.
2. Phone: open the game. Leave the screen on and unlocked; turn the brightness down to save battery.
3. Vita: open PhoneShine and choose the phone.

Hold **Start + Select** on the Vita for the menu: phone Back, Home, recent apps, touch or controller, connection info, disconnect.

L and R are L2 and R2 by default, and the rear touchpad is L1 and R1. Both can be changed in the Vita app.

### If something is off

* **The phone does not show up**: use the phone's hotspot (2.4 GHz; the Vita has no 5 GHz) with the Vita joined to it, or type the
  address the phone app shows. Guest and school Wi-Fi often stop devices from talking to each other.
* **A VPN is on**: some VPNs also capture the traffic to your hotspot. Turn it off, or leave PhoneShine out of it in its settings.
* **It stutters**: lower Picture quality to 3 or 4 Mbit/s, or Smoothness to 30 fps.
* **The picture is black or has wrong colours**: change Picture mode on the Vita from A to B. Some apps, such as banking and films,
  forbid capture and always show black.
* **No sound**: Android lets each app refuse sound capture. If a game does, only the phone can play its sound.
* **The Vita app fails**: look at `ux0:data/PhoneShine/log.txt`.

## Safety

Everything between the two is encrypted with a key made from the pairing code, so others on the same Wi-Fi cannot watch or press
buttons. See [docs/PROTOCOL.md](docs/PROTOCOL.md). Some online games forbid input tools or automation; PhoneShine only passes on what
you press, but a game's rules are the game's to judge.

## Build

    scripts/build-vpk.sh    # Docker, or VITASDK set
    scripts/build-apk.sh    # apt install aapt zipalign apksigner android-framework-res openjdk-21-jdk; no Android SDK needed
    tests/run.sh            # phone code against Vita code, with packet loss

`host/core` is the phone's logic without Android, `host/app` the Android app, `vita/core` the Vita's protocol code, `vita/src` the Vita app.
Set `KEYSTORE` and `KEYPASS` to sign the APK with your own key; Android only updates an app when the key stays the same.

The Vita3K emulator can run the Vita app if Picture mode is B.

Libraries: libsodium, vita2d, Shizuku API, ZXing. Font: Inter (`vita/res/FONT-LICENSE.txt`).

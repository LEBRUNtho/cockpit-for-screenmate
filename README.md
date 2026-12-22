# Cockpit + Companion for Screenmate

Two apps for a Tesla fitted with a Screenmate box:

- **Cockpit** (Android, runs on the box): a home screen designed to feel like stock Tesla UI. It sits where the map normally is, opens apps inside that area, and gets out of the way for reverse and Tesla popups.
- **Companion** (iPhone): plays the box's audio through the iPhone, which stays connected to the car over Bluetooth. You keep normal calls, track info and steering wheel controls.

<p align="center"><img src="docs/images/cockpit-home.png" width="800" alt="Cockpit home screen in a real Tesla, with the holiday theme on the left"></p>

> [!CAUTION]
> **Untested release. Use at your own risk.**
>
> - **This public version has never been run in a car or on an iPhone.** It builds, passes its unit tests, and Cockpit was briefly tried on an Android emulator. It is adapted from a private version used daily in one car (Model Y 2022, Screenmate 1.1.0h), with a new package name, a pairing code and safer defaults.
> - Cockpit **runs as root**, covers part of the car's screen and changes system settings. It may fail, or break after any Tesla or Screenmate update. Know [how to undo its changes](docs/SYSTEM-CHANGES.md) before installing.
> - **First try: parked only.** Check that the 4-finger swipe brings back the native Tesla screen and that the reversing camera shows correctly before you drive.
> - Never watch video or handle the apps while driving. You are responsible for following local law.
> - Provided as is, **without any warranty**, and with no promise of support. The author is not liable for damage, injury, or loss of warranty or service.
> - Not affiliated with or endorsed by Tesla, Screenmate, Apple or Google.

Both apps are in English, or in French if the device is set to French. Code comments, logs and the debug overlay are in French.

## Preview

**Cockpit**

| App open in the map area | Settings |
|---|---|
| <img src="docs/images/cockpit-app.png" alt="YouTube open inside Cockpit in a real Tesla"> | <img src="docs/images/cockpit-settings.png" alt="Cockpit advanced settings"> |

**Companion**

<p>
<img src="docs/images/companion-player.png" width="250" alt="Player with remote control">
<img src="docs/images/companion-playing.png" width="250" alt="Playing on the car">
<img src="docs/images/companion-setup.png" width="250" alt="Automatic start guide">
</p>

*The home screen and the open app were captured in a real car, parked, with the author's private French version, which has the same design (some content blurred). The settings screen comes from this public version on an Android emulator, with a drawn placeholder for the Tesla part. Companion is shown on an iPhone simulator with demo content.*

## Requirements

| | |
|---|---|
| Cockpit | Screenmate box, 1920×1200 screen, rooted ADB enabled (Developer options > "Allow rooted debugging") |
| Companion | iPhone on iOS 17 or later, and your own Apple ID to sign the app |
| Build | JDK 21 and Android SDK 35 for Cockpit; a Mac with Xcode and `xcodegen` for Companion |

## Cockpit

```sh
cd cockpit
./gradlew :app:testReleaseUnitTest :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Without a `cockpit/keystore.properties` file the APK is signed with your debug key. To use your own key, create that file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

1. Open Cockpit **while parked** and read the first-run notice. Nothing runs as root and no network service starts until you accept it.
2. Android asks to allow debugging: tick "Always allow". Cockpit uses its own key to start its helper through the box's local ADB.
3. The 4-finger swipe switches between Cockpit and the native Tesla screen.

Off by default, under ⚙ > Advanced: touch passthrough to the Tesla UI, the automatic "map on the right" swipe when parked, and the system tweaks. See [docs/SYSTEM-CHANGES.md](docs/SYSTEM-CHANGES.md) for everything Cockpit changes and how to undo it.

## Companion

```sh
cd companion
./build.sh        # unsigned IPA in build/, for your usual sideloading tool
./build.sh test   # logic tests, on the Mac
```

1. Install Companion and connect the iPhone to the car over Bluetooth.
2. Join the box's Wi-Fi hotspot (a wireless CarPlay session does this). Audio works right away.
3. For remote control and track info, enter the code shown in Cockpit under ⚙ > Advanced > Companion code.
4. Optional: follow the in-app guide to start it automatically when the car connects.

You can add the box's Tailscale address as a fallback. Audio then uses about 700 MB per hour of mobile data.

## Security

- Cockpit writes nothing to the CAN bus. It reads vehicle signals and uses the vendor's own services for the video source and touch.
- The helper only accepts a fixed list of commands, over an authenticated local channel.
- The media service (port 8889) needs the pairing code and never answers over the SIM. It is plain HTTP, so it relies on Wi-Fi or Tailscale encryption. Details: [docs/PROTOCOL.md](docs/PROTOCOL.md).
- The audio stream itself (port 8888) is the vendor's "Web Audio" server. It has **no** authentication, and Cockpit cannot change that.

## Licence

[GPL-3.0](LICENSE). The Inter font is under the [SIL Open Font License](cockpit/INTER-LICENSE.txt). Cockpit uses [dadb](https://github.com/mobile-dev-inc/dadb) (Apache-2.0).

Tesla, Screenmate, CarPlay and YouTube are trademarks of their respective owners.

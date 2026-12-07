# Pixel Tune

Speeds up a Google Pixel from another Android phone. Install it on **your** phone, connect his
Pixel with a USB-C cable (or over Wi-Fi), and it checks the Pixel's health and applies speed fixes,
each one undoable.

Under the hood it is an ADB client: the same thing a computer uses for USB or wireless debugging,
running on a phone instead.

## What it does

- **Health check:** storage, temperature, battery health and cycles, time since last restart,
  memory, and how recent the system update is.
- **Faster animations:** Normal, Fast (0.5×) or Off.
- **Always max refresh rate:** stops the screen dropping to 60 Hz.
- **Clear app caches.**
- **Optimize apps:** runs Android's overnight app compilation now. It runs **on his Pixel by
  itself** (a detached script in `/data/local/tmp/pixeltune`), so you can unplug once it has
  started. "Finish when it's done" has the Pixel turn debugging off, or restart, when it finishes.
- **Restart** and **Put everything back** (original settings are saved before the first change).
- **Finish:** turns off USB and Wireless debugging on his phone.

Every step shows how long it usually takes and whether you need to stay connected.

## Connecting

**USB (recommended):** on his Pixel turn on Developer options and **USB debugging**, connect the
phones with a USB-C cable, tap OK on your phone, then "Always allow" and Allow on his. Your phone
must be the USB host: if nothing appears, set "USB controlled by: This device" in your phone's USB
notification.

**Wi-Fi:** turn on **Wireless debugging** on his Pixel, tap "Pair device with pairing code", and
enter the code in Pixel Tune. Both phones must be on the same network.

## Code

- `adb/AdbWire.kt`, `adb/AdbClient.kt`: a small ADB host (protocol, RSA auth, shell streams) used
  over USB. `adb/UsbAdb.kt` runs it over Android's USB host API.
- `adb/RemoteAdb.kt`, `adb/Discovery.kt`: Wi-Fi pairing and connection with
  [libadb-android](https://github.com/MuntashirAkon/libadb-android) (used under Apache-2.0), and
  mDNS discovery of the other phone.
- `tune/`: the shell commands for each fix, the health probe and its parser, time estimates, and
  the saved original settings.
- `ui/`: Jetpack Compose screens in the Midnight theme.

## Building and testing

```sh
./gradlew :app:testDebugUnitTest                 # unit tests
./gradlew :app:testDebugUnitTest -Pscreenshots   # also renders screens to app/build/outputs/screenshots
./gradlew :app:assembleRelease                   # needs keystore.properties, see below
```

The tests run the ADB client against a stand-in phone, check its wire format against
libadb-android, and run the Pixel-side optimize script in a real shell with stubbed commands.
Nothing here has a real phone attached, so connection problems on real hardware show up only there.

## Releasing

Pushing a version tag builds, tests, signs and publishes a GitHub release with the APK attached
(`.github/workflows/release.yml`).

One-time setup: in the repository's **Settings → Secrets and variables → Actions**, add these
repository secrets from your signing key:

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | the keystore file in base64: `base64 -w0 pixeltune.jks` (macOS: `base64 -i pixeltune.jks`) |
| `KEYSTORE_PASSWORD` | `storePassword` from `keystore.properties` |
| `KEY_ALIAS` | `keyAlias` from `keystore.properties` (`pixeltune`) |
| `KEY_PASSWORD` | `keyPassword` from `keystore.properties` |

To release: raise `versionCode` and `versionName` in `app/build.gradle.kts`, commit, then tag with
the same version:

```sh
git tag v1.2.0
git push origin v1.2.0
```

The workflow stops if the tag doesn't match `versionName` or a secret is missing.

Fonts (Inter Black and JetBrains Mono) are under the SIL Open Font License, see `app/src/main/assets/licenses/fonts-OFL.txt`.

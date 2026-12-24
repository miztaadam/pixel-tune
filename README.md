# aTuneup

Speeds up an Android phone or tablet: someone else's, from yours, or your own. To tune another one,
connect it with a USB cable (or over Wi-Fi on Android 11+). To tune your own, aTuneup connects to
the device's own Wireless debugging. Either way it checks the device's health and applies speed
fixes, each one checked on the device. (It used to be called Pixel Tune.)

Under the hood it is an ADB client: the same thing a computer uses for USB or wireless debugging,
running on a phone or tablet instead.

## Install

aTuneup isn't on the Play Store. Download the latest `aTuneup-x.y.z.apk` from
[Releases](https://github.com/miztaadam/pixel-tune/releases/latest) on your phone or tablet, open it, and
allow installing from that app when asked. The one running aTuneup needs Android 11 or newer;
the one being tuned can be much older (see the table below).

Each release lists the APK's SHA-256 and its signing certificate, so you can check you have the
real one. Updates install over 1.6.1 and later. If you have 1.6.0 or older, uninstall it first:
1.6.1 is signed with a new key.

## What it does

Three screens: **connect**, **choose**, **run**.

1. **Connect.** Pick *Another device* (USB cable or Wi-Fi) or *This phone* / *This tablet*. Instructions for each
   brand are on screen.
2. **Choose.** A health check (space, battery and memory rings, temperature, battery wear where
   the phone shares it, last restart, how recent the system update is), a short "how it works", then one switch per change. The
   recommended ones start on; anything already set is marked "Already done".
3. **Start.** Each change runs in turn and is read back from the phone before the next one
   starts, so a tick means it really took effect:
   - **Faster animations** (0.5×): all three animation scales are read back.
   - **Always max refresh rate**: the peak and minimum rates are read back. The top rate is
     detected per phone from its display modes (`fps=`, `refreshRate=`, `vsync=` or
     `supportedRefreshRates=[…]` in `dumpsys display`; on this phone, from Android's display API),
     and the switch and health check show it.
   - **Clear app caches**: free space is measured before and after.
   - **Optimize apps**: Android's overnight app compilation, run now. It runs **on the other
     phone by itself** (a detached script in `/data/local/tmp/pixeltune`), with what to do
     afterwards already set, so you can unplug any time once it has started.
   - **Time the speed-up**: up to three common apps (Chrome, YouTube, Gmail…) are closed and
     opened twice with `am start -W` before the changes and again after, keeping the faster
     time. The summary shows the difference per app; differences under 5% count as the same.
   - **Restart** and/or **turn off debugging** at the end: confirmed by the phone letting go of
     the connection.

A summary follows: only steps that actually changed something count as changes, and anything
only the phone's own menus can do has a button to open that settings screen. Errors have a
*Copy details* button with the steps and log, for reporting a problem. Original settings are
saved before the first change, so animations and refresh rate can be put back.

Each tune-up is remembered (*Past tune-ups* on the start screen), and how long optimizing took
becomes the next estimate for that phone.

## Tuning the phone or tablet it's on

Android only lets the shell user change these settings, so aTuneup connects to the phone's own
Wireless debugging at 127.0.0.1, the way a computer would. The first time:

1. Turn on Developer options, connect to any Wi-Fi, and turn on Wireless debugging.
2. Tap **Pair**: aTuneup starts a small background helper and opens Developer options. Tap
   *Pair device with pairing code* and type the code into aTuneup's notification, without leaving
   the pairing screen. (Without notifications, use split screen and type it into the app.)
3. Come back: it connects by itself.

After that, just turn on Wireless debugging and open aTuneup. At the end it turns off only
**wireless** debugging, leaving USB debugging as it was.

Shortcuts: a **Tune up** Quick Settings tile opens aTuneup ready to tune this phone, and an
optional **monthly reminder** (a daily WorkManager check) sends a notification once a month has
passed since the last tune-up.

## Tablets

Tablets get the same tune-up as phones, and aTuneup can run on one too, to tune itself or something
else. It spots a tablet by itself (`ro.build.characteristics`, or a screen at least 600dp across;
folding phones, which have a hinge, count as phones) and then says "tablet", with that maker's
tablet menus in the steps (such as *About tablet*, or *Device Options → About Fire Tablet*). On a
wide screen the app shows two columns.

## Android versions and brands

| | Connect | Animations | Refresh rate | Optimize apps | Caches, restart, finish |
| --- | --- | --- | --- | --- | --- |
| Android 11+ | USB or Wi-Fi | ✓ | ✓ (10+) | ✓ | ✓ |
| Android 7–10 | USB | ✓ | Android 10: ✓ | ✓ | ✓ |
| Android 5–6 | USB | ✓ | – | not needed: apps are fully compiled at install | ✓ |
| Android 4.2–4.4 | USB | ✓ | – | not available | ✓ |
| Android 4.1 and older | USB (no "Allow" prompt) | not available | – | not available | ✓ |

The health check uses only commands every version has (no grep or sed on the phone), and parses
both toybox and old toolbox output.

Brands:

- **Samsung, Xiaomi/Redmi/POCO, OnePlus/Oppo/Realme** keep their own refresh-rate setting, so the
  app says where it is in the phone's Settings instead of changing it.
- **Xiaomi** needs *USB debugging (Security settings)* on, and **Oppo/Realme/OnePlus** may need
  *Disable permission monitoring*, before settings can be changed. The app spots a refused change
  and says which switch to turn on.
- **Amazon Fire** tablets unlock Developer options with 7 taps on *Serial Number*, and are timed with
  Silk and Amazon's Appstore where Google's apps aren't there.
- The setup steps follow the brand: picked automatically from the USB device, or by hand.

## Connecting

**USB (recommended, any Android version):** on the other device turn on Developer options and **USB
debugging**, connect the two with a USB-C (or USB-C to micro-USB) cable, tap OK on yours,
then "Always allow" and Allow on the other. Yours must be the USB host: if nothing appears, set
"USB controlled by: This device" in its USB notification.

**Wi-Fi (Android 11+):** turn on **Wireless debugging** on the other device, tap "Pair device with pairing code", and
enter the code in aTuneup. Both must be on the same network.

## Code

- `adb/AdbWire.kt`, `adb/AdbClient.kt`: a small ADB host (protocol, RSA auth, STLS, shell
  streams). `adb/UsbAdb.kt` runs it over Android's USB host API, `adb/TlsSocketTransport.kt`
  over wireless debugging's TLS 1.3.
- `adb/RemoteAdb.kt`, `adb/Discovery.kt`: Wi-Fi connection, pairing with
  [libadb-android](https://github.com/MuntashirAkon/libadb-android) (used under Apache-2.0), and
  mDNS discovery of the other phone.
- `remind/`: the monthly reminder and the Quick Settings tile.
- `tune/`: what's offered and in what order (`Plan.kt`), the shell commands for each change, the
  health probe and its parser, time estimates, and the saved original settings.
- `ui/`: Jetpack Compose screens in the Midnight theme (shared with Apods, another AppsbyAdam app), with its motion: staggered entrances,
  springy presses with haptics, filling ring gauges and self-drawing ticks. With the phone's
  animations off, everything snaps into place instead.

## Building and testing

```sh
./gradlew :app:testDebugUnitTest                 # unit tests
./gradlew :app:testDebugUnitTest -Pscreenshots   # also renders screens to app/build/outputs/screenshots
./gradlew :app:assembleDebug                     # an installable build, no signing key needed
./gradlew :app:assembleRelease                   # needs keystore.properties, see below
```

A build you make yourself is signed with a different key from the official releases, so Android
won't install it over them (or them over it).

The tests run the ADB client against a stand-in phone, check its wire format against
libadb-android, and run the phone-side optimize script in a real shell with stubbed commands.
Nothing here has a real phone attached, so connection problems on real hardware show up only there.
A plain JVM also doesn't enforce Android's rule against network use on the main thread (that's how
1.6.0 shipped a self tune-up that couldn't connect), so `TlsConnectionTest` checks it with a
stand-in "main" thread.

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

To try a signed build before releasing it, run the same workflow by hand (**Actions → Release → Run
workflow**, or `gh workflow run release.yml`). It tests, builds and signs the app but releases nothing;
the APK is kept with the run for a day.

**Keep `pixeltune.jks` and its passwords backed up** somewhere other than the machine that made it,
such as a password manager. Android only installs an update signed with the same key. The original
key was lost after 1.6.0, so 1.6.1 is signed with a new one (certificate SHA-256 starting
`841238f1`), and everyone had to uninstall 1.6.0 first, losing aTuneup's pairing. Losing this key
would mean doing that again.

## Licence

aTuneup is under the [MIT License](LICENSE). It includes open-source libraries and fonts under
their own licences (Apache-2.0, the Bouncy Castle Licence and the SIL Open Font License): see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

# Third-party notices

aTuneup's own code is under the MIT License (see `LICENSE`). The app also includes the
open-source software below. Their licence texts ship inside the app, in
`app/src/main/assets/licenses/`.

| Component | Used for | Licence |
| --- | --- | --- |
| [libadb-android](https://github.com/MuntashirAkon/libadb-android) | Wi-Fi pairing and connection | Apache-2.0 |
| [Conscrypt](https://github.com/google/conscrypt) (includes [BoringSSL](https://boringssl.googlesource.com/boringssl/)) | TLS for wireless debugging | Apache-2.0 (BoringSSL: OpenSSL and ISC licences) |
| [Bouncy Castle](https://www.bouncycastle.org) (`bcprov`, `bcpkix`) | The app's ADB key and certificate | Bouncy Castle Licence (MIT-style) |
| [AndroidX](https://developer.android.com/jetpack/androidx) (Core, Activity, Lifecycle, Jetpack Compose, Material 3, Material Icons, WorkManager) | The app itself | Apache-2.0 |
| [Kotlin](https://kotlinlang.org) standard library and [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) | The app itself | Apache-2.0 |
| [Inter](https://rsms.me/inter/) and [JetBrains Mono](https://www.jetbrains.com/lp/mono/) fonts | Headings and the status line | SIL Open Font License 1.1 |

Licence texts:

- Apache-2.0: `app/src/main/assets/licenses/Apache-2.0.txt`
- Bouncy Castle: `app/src/main/assets/licenses/BouncyCastle.txt`
- SIL Open Font License: `app/src/main/assets/licenses/fonts-OFL.txt`
- BoringSSL's OpenSSL and ISC licences: [boringssl/LICENSE](https://boringssl.googlesource.com/boringssl/+/HEAD/LICENSE)

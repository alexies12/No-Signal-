<div align="center">

<img src="app/src/main/res/drawable/nosignal_app_icon.png" width="96" height="96" alt="No Signal app icon" />

# No Signal

**Life beyond connectivity**

*100% offline, end-to-end encrypted family safety and phone-to-phone messaging for Android — no internet, no SIM card, no servers, no accounts, and no ads.*

![Platform](https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-2E6B40?style=flat-square&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-C84B28?style=flat-square&logo=kotlin&logoColor=white)
![Offline](https://img.shields.io/badge/Connectivity-100%25%20Offline%20Wi--Fi%20Direct-2E6B40?style=flat-square)
![Encryption](https://img.shields.io/badge/Security-End--to--End%20Encrypted-C84B28?style=flat-square)
![License](https://img.shields.io/badge/License-PolyForm%20Noncommercial%201.0.0-4F5D57?style=flat-square)

</div>

---

> **Emergency-Use Disclaimer:** No Signal is a non-commercial, best-effort project and has not undergone a formal independent security audit. It is provided **as-is**, without warranty or liability. Never rely on it as your sole means of communication during life-threatening emergencies; always use official emergency services whenever available.

## What No Signal Does

When cell towers go down, power fails, or you are far off the grid, **No Signal** lets nearby Android phones connect directly to each other over **Wi-Fi Direct** to keep families and small groups informed.

- **Multi-phone offline groups:** One phone taps **Host group** and nearby phones tap **Scan nearby → Join** (star-topology hub). The host automatically forwards encrypted packets among everyone connected without being able to read private messages or other families' chats.
- **End-to-end encryption everywhere:** Direct messages, family invites, family group chat, and synced family updates are encrypted and authenticated before leaving the device. Nothing is sent unencrypted if a contact's key has not been exchanged yet.
- **Family circle & safety notes:** Maintain a family roster, encrypted group chat with automatic recent catch-up on reconnect, and an offline **Safety & SOS** card for emergency contacts and notes.
- **Private direct messages:** Separate 1-to-1 encrypted inbox and outbox with quick recipient chips and one-tap **Reply**.
- **Community relay (carry-and-forward):** **On by default** so moving phones can help carry already-encrypted packets between people who are out of direct range—relayers cannot read the contents, and the recipient's phone opens them automatically. Users can switch relay **off anytime** from the **Relay** card on the Home screen.
- **Real offline QR codes & scanner:** Share and scan contact cards or family invites face-to-face using built-in offline QR generation and CameraX scanning (no internet download required).
- **Identity verification:** Handshakes verify key ownership, warn if an already-paired contact's key unexpectedly changes, and generate matching **24-digit safety numbers** to compare in person.
- **Recovery & portable backups:** Restore your identity from your **12-word recovery phrase**, or export/import a **password-protected `.nsbak` backup** via Android's system file picker.
- **Zero tracking:** No cloud database, no backend server, no phone number or email signup, no analytics, and no ads.

---

## How to Connect Multiple Phones

1. Turn **Wi-Fi on** on every phone (no internet connection or router is required) and grant the nearby-devices prompt on first launch.
2. On **one** phone, open **Radar** and tap **Host group**.
3. On **every other** phone, open **Radar**, tap **Scan nearby**, and tap **Join** next to the host phone.
4. Tap **Invite** beside each person—or open **Family → Add → Show QR / Scan QR** face-to-face—to bring them into your encrypted family circle.

---

## Encryption & Privacy Overview

- **Identity keys:** Deterministically derived NIST P-256 (`secp256r1`) key pairs from a 12-word recovery phrase using PBKDF2-HMAC-SHA256 (120,000 iterations). Public keys are validated to be on-curve before use.
- **1-to-1 messages & invites:** Hybrid ECDH (`static-static || ephemeral-static` on P-256) + HKDF-SHA256 + AES-256-GCM with associated data (AAD) binding context and keys.
- **Family group chat & sync:** 256-bit group key with AES-256-GCM + ECDSA (`SHA256withECDSA`) sender signatures.
- **Local storage:** Private keys, recovery phrases, and group keys are encrypted at rest via Android KeyStore inside a local Room database (with explicit schema migrations and `android:allowBackup="false"`).
- **Portable `.nsbak` backups:** Encrypted with PBKDF2-HMAC-SHA256 (120,000 iterations, minimum 8-character password) + AES-256-GCM. Passwords and integrity are verified before replacing any local data.
- **Transport safety:** Incoming local Wi-Fi Direct TCP packets are size-capped (256 KB), read-timed-out, and limited to bounded concurrent connections; stored relay packets are capped (100).

For reporting vulnerabilities responsibly, see [SECURITY.md](./SECURITY.md).

---

## Permissions Explained

No Signal requests only the permissions required for offline local networking and optional QR scanning:

| Permission | Why it is needed | When requested |
| :--- | :--- | :--- |
| `NEARBY_WIFI_DEVICES` (`neverForLocation`) | Discover and connect to nearby phones over Wi-Fi Direct on Android 13+ | Runtime (Android 13+) |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | Required by Android 7–12 for Wi-Fi Direct peer discovery only (`maxSdkVersion="32"`) | Runtime (Android 12 and below) |
| `CAMERA` | Scan contact and family invite QR codes offline (hardware optional) | Only when tapping **Scan QR** |
| `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE` | Manage local Wi-Fi Direct groups and detect Wi-Fi state | Install-time (normal) |
| `INTERNET` | Required by Android to open local `192.168.49.x` Wi-Fi Direct TCP sockets; **no external servers are contacted** | Install-time (normal) |

No broad storage or media permissions are requested; backup export/import uses Android's built-in file picker.

---

## Honest Limitations

- **Group size:** Depending on Android hardware and manufacturer drivers, a single Wi-Fi Direct group typically supports roughly **4–8 phones** at once.
- **Foreground usage:** Keep No Signal **open on screen** while sending and receiving. Always-on background delivery while the screen is locked is not yet implemented.
- **Physical range:** Phones must be within Wi-Fi Direct range (or rely on a moving device carrying encrypted packets with **Relay** enabled).
- **No cloud push notifications:** Because there are no servers, messages are delivered only when phones meet directly or via a relay hop.

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material Design 3
- **Local Persistence:** Room (explicit migrations, no destructive fallback) & Jetpack DataStore
- **Offline Networking:** Android `WifiP2pManager` (Wi-Fi Direct) + local TCP sockets
- **QR Codes:** ZXing Core & AndroidX CameraX
- **Target:** `minSdk 24` · `compileSdk 37` · `targetSdk 37`

---

## Building from Source

### Prerequisites
- Android Studio (latest stable) with JDK 11+ and the Android SDK installed.

### 1. Create a local debug keystore (first time only)
Signing keys are intentionally excluded from this repository via `.gitignore`. To build a debug APK locally, generate a standard local debug keystore in the project root:

```bash
keytool -genkey -v -keystore debug.keystore -storepass android \
  -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 \
  -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
```

*(Never commit `debug.keystore`, `debug.keystore.base64`, or any `.jks` release keystore to a public repository.)*

### 2. Build & run unit tests

```bash
# Build debug APK
./gradlew assembleDebug

# Run pure-JVM cryptography unit tests
./gradlew :app:testDebugUnitTest --tests "com.example.E2eeCryptoTest"
```

For signed release builds, supply your own private upload keystore via environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`).

---

## Contributing & Community

Contributions, real-device testing feedback, bug reports, and ideas are welcome!

- Read [CONTRIBUTING.md](./CONTRIBUTING.md) before opening a Pull Request.
- Please follow our [Code of Conduct](./CODE_OF_CONDUCT.md).
- Report security issues privately via [SECURITY.md](./SECURITY.md).

---

## License

No Signal is **source-available for non-commercial use** under the **[PolyForm Noncommercial License 1.0.0](./LICENSE)** (`SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0`).

- You **may** view, copy, modify, and use it for personal, family, hobby, educational, research, charitable, and other non-commercial purposes.
- You **may not** sell it or use it for commercial purposes without separate permission from the maintainer.

See [LICENSE](./LICENSE) and [NOTICE](./NOTICE) for details.

```text
Required Notice: Copyright 2026 alexyemi12 (https://github.com/alexyemi12)
```

# ROHAM Connect

**From the developer**

سلام! روی هر دو دستگاه تست کنید و نتیجه را بگویید تا مرحله بعد دقیق‌ترش کنم.

---

## What it is

ROHAM Connect is a two-device, server-free Bluetooth bridge:

- An Android tablet (Huawei MatePad T8, `KOB2-L09`, Android 10, EMUI 10.1) keeps the SIM.
- An iPhone 16 Pro (iOS 27.3, sideloaded) shows its own native CallKit call screen, plus messages, recents, contacts and device status.
- Calls, SMS, contacts and call history are carried over a direct Bluetooth LE link. There is no account, no Wi-Fi requirement, no internet, and no server.

The connection uses BLE GATT for control and data, and BLE L2CAP CoC (iOS `openL2CAPChannel`, Android `listenUsingInsecureL2capChannel`) for high-quality voice. If the phone or tablet cannot open L2CAP, the bridge falls back to GATT audio. Application payloads are encrypted end to end with P-256 ECDH + HKDF-SHA256 + AES-256-GCM. The pairing PIN is only used during the one-time pairing; afterwards both devices store a random 32-byte secret.

## Install files

The GitHub release provides:

- `ROHAM-Connect-iOS.ipa` — unsigned IPA, ready for Sideloadly, AltStore or another sideload tool. You sign it with your own Apple ID on your computer.
- `ROHAM-Connect-Android.apk` — release-signed APK for Android 10+ (signed with a build key; reinstall if the signature ever changes).
- `ROHAM-Connect-Full-Source.zip` — the complete source tree.

The IPA is intentionally unsigned because Apple requires the user's own signing identity.

## iPhone setup

1. Install the IPA with Sideloadly/AltStore and trust the developer certificate in **Settings > General > VPN & Device Management**.
2. Open ROHAM Connect and allow **Bluetooth**, **Microphone** and **Notifications** when asked.
3. Keep Bluetooth on.
4. Tap **Find my tablet**, choose `ROHAM-XXXX`, and enter the 6-digit PIN shown on the tablet.

CallKit provides the native incoming/outgoing call screen, Dynamic Island/Live Activities presentation where iOS uses it, keypad tones, mute, hold and end. The audio session uses the iPhone's microphone and speaker/earpiece (or the current Bluetooth audio route).

## Android setup (one time)

1. Install `ROHAM-Connect-Android.apk`.
2. Open ROHAM Connect and grant the permissions in the card. The important ones are:
   - Phone / call log
   - SMS / receive SMS / send SMS
   - Contacts
   - Microphone
3. Set **ROHAM Connect as the default SMS app**. This is required to receive new SMS messages and write them to Android's SMS database.
4. Optionally set **ROHAM Connect as the default dialer**. This gives full call control through Android's `InCallService` (answer, reject, end, hold, DTMF, call log).
   - Without the dialer role the app falls back to `TelecomManager.acceptRingingCall()` / `endCall()` and `PhoneStateListener`-style broadcasts. Answering and hanging up still work, but hold and in-call keypad are limited.
5. Allow background running:
   - **Allow background running** opens the battery-optimisation exemption.
   - **Huawei auto-start settings** opens the EMUI startup manager. Enable ROHAM Connect there too. EMUI can otherwise kill the foreground service when the screen is off.
6. Keep Bluetooth on.

### Full call audio on Android 10 (Shizuku or root)

On Android 10 / MediaTek MT8768, Android does not give a normal app the privileged call-audio path. ROHAM Connect therefore has two audio engines:

- **Shizuku engine (full)** — starts a shell-UID `app_process` engine. It captures the cellular downlink with `AudioRecord` (`VOICE_DOWNLINK` / `VOICE_CALL` / hidden `CAPTURE_*` sources), opens MediaTek's background-sound route with a fake wired headset, and injects the iPhone's voice with `AudioTrack` (`USAGE_CALL_ASSISTANT` / `USAGE_VOICE_COMMUNICATION`). This is the same class of audio path used by similar bridge apps.
- **Built-in engine (limited)** — runs in the app process. It can still capture the phone microphone and play to a call-audio usage, but the cellular uplink cannot be replaced as reliably without privileged access. The app shows **Limited call audio** and the reason.

To use the full engine on this tablet:

1. Install **Shizuku** (`moe.shizuku.privileged.api`) on the tablet.
2. Android 10 has no on-device wireless-debugging pairing, so start Shizuku once from a computer with ADB:
   ```
   adb devices
   adb shell sh /storage/emulated/0/Android/data/moe.shizuku.privileged.api/start.sh
   ```
   On Android 11+ Shizuku's built-in wireless-debugging flow can be used instead.
3. Open ROHAM Connect, tap **Grant Shizuku access**, and approve the request in Shizuku.
4. Keep Shizuku running while using the bridge.

Shizuku needs to be restarted after each tablet reboot. If you do not want to use Shizuku, calls and SMS still work; the **Call audio** card will report the limited mode. The app never pretends that the full path is active: the status is reported from the audio engine itself.

## Pairing and reconnect

- Android advertises as `ROHAM-XXXX` and displays a fresh 6-digit PIN.
- iPhone scans, connects and sends an ECDH public key. Both sides derive the session keys from the one-time PIN (or the stored secret on later connections).
- After pairing, both devices store the random pairing secret. The iPhone keeps it in the Keychain; Android keeps it in private app storage.
- If Bluetooth drops, Android restarts advertising and iOS reconnects automatically. If the iPhone is suspended, open ROHAM Connect once. Low Power Mode can pause BLE background work; the app explains this in Device settings.
- **Forget this Android phone** removes the stored secret and local synced copies from the iPhone. The tablet keeps its own SMS/call-log data.

## Security

- Ephemeral P-256 ECDH key exchange on every connection.
- HKDF-SHA256 derives separate keys for control, data and audio.
- AES-256-GCM with unique nonces per channel; every control message, contact/call/SMS sync payload and audio packet is encrypted.
- BLE L2CAP audio is also covered by the same application-layer encryption.
- No server, account, analytics or ads. The app has no network permission on Android and does not use the internet on iOS.

## What is in the box

| Part | Path |
| --- | --- |
| iPhone app | `ROHAM Connect/` (SwiftUI, CoreBluetooth, CallKit, CryptoKit, AVAudioEngine, UserNotifications) |
| Android app | `android/` (Java, Android SDK, BLE GATT/L2CAP, Telecom, SmsManager, AudioRecord/AudioTrack, Shizuku) |
| Build | `.github/workflows/build.yml` |
| This document | `README.md` |

## Notes and known limits

- This build carries **SMS**, not MMS. MMS is received by the Android default-SMS receiver so the tablet stays eligible as the default SMS app, but MMS content is not forwarded to the iPhone in this version.
- Android 10 does not expose a public API that can inject audio into a cellular uplink. That is why the full engine uses the privileged MediaTek background-sound path through Shizuku/root; results still depend on the tablet's EMUI audio HAL.
- Calls, contacts, call history and SMS need the Android permissions listed above. Without READ_CONTACTS the contact list is empty; without the SMS role new incoming SMS are not delivered to ROHAM Connect.
- The iPhone app is intentionally iPhone-first. It uses the system CallKit UI; no custom in-call screen is drawn by the app.
- Use two devices on the same Bluetooth link only; pairing is one iPhone to one tablet in this version.
- No internet, Wi-Fi, account registration or external server is required.

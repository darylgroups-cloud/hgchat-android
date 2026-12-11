# HG CHAT — Android Native Client (Kotlin & Jetpack Compose)

Native Android client for HG CHAT featuring Jetpack Compose UI (Material 3), Zero-Knowledge End-to-End Encryption (`v3` Forward Secrecy), SQLCipher encrypted local storage, RAM tab state caching (`HgUiCache`), hardware-accelerated WebRTC calling, and Android 12–15 lockscreen incoming call notifications via `Notification.CallStyle` and Firebase Cloud Messaging (FCM HTTP v1).

## Architecture

- **UI & State (`ui/`):** Jetpack Compose (Material 3) screens (`ChatListScreen`, `ChatRoomScreen`, `ContactsScreen`, `LoginScreen`, `SettingsSecurityScreen`, `AppLockScreen`) with in-memory tab caching (`HgUiCache`).
- **Zero-Knowledge E2EE (`crypto/HgZeroKnowledgeE2ee.kt`):**
  - Device identity keys using **ECDH P-256 (`secp256r1`)** stored in `EncryptedSharedPreferences`.
  - **Forward Secrecy Ratchet (`hg_e2ee:v3:`):** Per-sender/device key derivation via `HKDF-SHA256`, per-message key rotation via `HMAC-SHA256`, and atomic state commit after `AES/GCM/NoPadding` decryption.
  - **Argon2id Recovery Backup:** Encrypted private key backup (`HGK1-...`) using Argon2id (64 MiB, 3 iterations, 1 thread).
  - **TOFU Key Pinning:** Per-device public key pinning and 60-digit SHA-256 safety fingerprint compatible with the Web client.
- **Networking & Realtime (`data/`):** OkHttp REST client (`HgApiClient.kt`) and binary WebSocket (`HgProtoSocket.kt`, `HgRealtimeBus.kt`) communicating with the Cloudflare Rust Worker & Durable Objects.
- **Security & Vault (`security/`):** Biometric / PIN app lock, TOTP 2FA, root/Magisk detection, screenshot blocking, and SQLCipher local database encryption.
- **Calls & Push (`call/`, `fcm/`, `bridge/`):** `HgCallForegroundService`, `CallRingActivity` (full-screen lockscreen call UI), `HgFcmService`, `HgCallNotifier`, and `HgWebBridge` (`@JavascriptInterface`).

## Quick Start

1. **Open in Android Studio** or clone the repository.
2. **Copy configuration templates** and add your Firebase & signing credentials:
   ```bash
   cp app/google-services.example.json app/google-services.json
   cp keystore.properties.example keystore.properties
   ```
3. **Point to your own backend (optional for self-hosting):**
   Update `BASE_URL` in `app/build.gradle.kts`, the deep-link `android:host` in `app/src/main/AndroidManifest.xml`, and `API_BASE` in `HgSecurityVault.kt` to match your Cloudflare Worker URL.
4. **Verify & Build:**
   ```bash
   ./gradlew compileReleaseKotlin
   ./gradlew assembleDebug
   ```

## License

MIT — see `LICENSE`.

# HG CHAT — Android Native Client (Kotlin & Jetpack Compose)

Native Android client for HG CHAT featuring Jetpack Compose UI (Material 3), Zero-Knowledge End-to-End Encryption (`v3` Forward Secrecy + `HGK1-` Cloud Key Vault), SQLCipher FTS5 encrypted local search, RAM tab state caching (`HgUiCache`), hardware-accelerated WebRTC calling, and Android 12–15 lockscreen incoming call notifications via `Notification.CallStyle` and Firebase Cloud Messaging (FCM HTTP v1).

## Architecture
- **UI & State (`ui/`):** Jetpack Compose (Material 3) screens (`ChatListScreen`, `ChatRoomScreen` with local search bar, `ContactsScreen`, `LoginScreen`, `SettingsSecurityScreen`, `AppLockScreen`).
- **Zero-Knowledge E2EE & Cloud Key Vault (`crypto/HgZeroKnowledgeE2ee.kt`):** ECDH P-256 identity keys in `EncryptedSharedPreferences`, `v3` Forward Secrecy Ratchet (`HKDF-SHA256` + `HMAC-SHA256`, historical backfill up to 10,000 messages), TOFU 60-digit safety fingerprint, and cross-platform **Cloud Key Vault (`HGK1-`)** (`PBKDF2-HMAC-SHA256` 600,000 iterations + `AES-GCM-256`, AAD `hg_vault:v3`) via `/api/e2ee/backup`.
- **Encrypted Local Search (`data/local/HgLocalSearchStore.kt`):** SQLCipher + SQLite FTS5 local index supporting accent-insensitive Vietnamese search across the current room or all cached rooms.
- **Networking, Security & Calls (`data/`, `security/`, `call/`, `fcm/`, `bridge/`):** Modular OkHttp REST client, binary WebSocket (`HgProtoSocket`), biometric/PIN lock, TOTP 2FA, root/Magisk detection, and native `CallStyle` incoming calls.
- **Automated Tests (`app/src/test/`):** JUnit tests verifying shared cross-platform E2EE v3 & `HGK1-` vault vectors and Vietnamese FTS5 search normalization.

## Quick Start
1. `cp app/google-services.example.json app/google-services.json && cp keystore.properties.example keystore.properties`
2. Optionally update `apiHost` in `app/build.gradle.kts` (auto-populates `BuildConfig.BASE_URL` and `AndroidManifest.xml`).
3. Verify & build:
   ```bash
   ./gradlew testDebugUnitTest compileReleaseKotlin
   ./gradlew assembleRelease
   ```

## License
MIT — see `LICENSE`.

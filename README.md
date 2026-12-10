# HG CHAT - Android Native Client (Kotlin & Jetpack Compose)

Native Android client for HG CHAT featuring Jetpack Compose UI, RAM tab state caching (`HgUiCache`), hardware-accelerated WebRTC call view, and Android 12-15 lockscreen incoming call notifications via `Notification.CallStyle` and Firebase Cloud Messaging (FCM HTTP v1).

## Project Structure
- `MainActivity.kt`: Main Activity, runtime permissions flow, WebView host, and deep-link handler.
- `bridge/HgWebBridge.kt`: `@JavascriptInterface` bridge between WebRTC/Web layer and native Android audio/call services.
- `fcm/`: `HgFcmService.kt`, `HgCallNotifier.kt` (`CallStyle` + `callId` deduplication), and `CallActionReceiver.kt`.
- `call/`: `CallRingActivity.kt` (lockscreen full-screen incoming call UI) and `HgCallForegroundService.kt`.
- `ui/`: Native Jetpack Compose screens (`ChatListScreen`, `ChatRoomScreen`, `ContactsScreen`, `LoginScreen`, `SettingsSecurityScreen`).

## Quick Start
1. Open this repository in Android Studio.
2. Copy configuration templates and add your Firebase/signing credentials: `cp app/google-services.example.json app/google-services.json && cp keystore.properties.example keystore.properties`
3. Build via Android Studio or run `./gradlew assembleDebug`

---

<!-- HGCHAT_AND_ARCH_START -->
## Kiến trúc ứng dụng & Bản đồ mã nguồn (Android Native — Kotlin & Jetpack Compose)

### 1. Tổng quan công nghệ & Liên kết đa nền tảng
- **Repository Android:** `https://github.com/darylgroups-cloud/hgchat-android` (`~/Desktop/hgchat-android`)
- **Repository Web & Rust Backend:** `https://github.com/darylgroups-cloud/hgchat-web` (`~/Desktop/rustgram`)
- **Package Name:** `com.darylgroups.hgchat`
- **Tech Stack:** Kotlin, Jetpack Compose (Material 3), Coroutines/Flow, OkHttp, WebRTC, Firebase Cloud Messaging (FCM), Android Keystore / EncryptedSharedPreferences.

### 2. Bản đồ các module chính (`app/src/main/java/com/darylgroups/hgchat/`)
- `crypto/HgZeroKnowledgeE2ee.kt`: Lõi mật mã Zero-Knowledge tương thích 100% với bản Web:
  - Khóa định danh thiết bị **ECDH P-256 (`secp256r1`)** lưu an toàn trong `EncryptedSharedPreferences`.
  - **Forward Secrecy Ratchet (`hg_e2ee:v3:`):** Dẫn xuất khóa chuỗi theo `(chatId, ver, senderUid, senderDev)` qua `HKDF-SHA256`, xoay khóa từng tin nhắn qua `HMAC-SHA256`, chỉ ghi `SharedPreferences.Editor.apply()` **sau khi** `AES/GCM/NoPadding` giải mã thành công (tránh ghi đè khóa rác khi lệch phiên).
  - **Sao lưu khóa khôi phục Argon2id:** Hỗ trợ mã hóa khóa riêng tư bằng passphrase hoặc mã khôi phục `HGK1-...` với thông số `Argon2id (64 MiB, 3 vòng lặp, 1 luồng)`.
  - **TOFU Key Pinning & Safety Fingerprint:** Ghim khóa công khai từng thiết bị đối phương và tính mã xác minh 60 chữ số SHA-256 khớp tuyệt đối với trình duyệt Web.
- `data/api/HgApiClient.kt`: Giao tiếp REST API với Cloudflare Worker:
  - `ensureChatE2eeReady`: Đồng bộ khóa công khai thiết bị, tải và giải mã phong bì khóa phòng (`/api/chats/:id/e2ee-key`), kiểm tra cờ `has_existing_room_key` để ngăn tự tạo khóa đè khi thiết bị khác đã khởi tạo khóa phòng, xử lý `forceResync = true` bằng cách xóa cache cũ (`evictRoomKey`) trước khi tải lại.
  - `computeChatSafetyFingerprint`: Tính mã vân tay bảo mật đa thiết bị từ danh sách khóa công khai thực tế trên server.
- `data/ws/HgProtoSocket.kt` & `data/ws/HgRealtimeBus.kt`: Kết nối WebSocket nhị phân (`hg-proto`) với Durable Objects và phát luồng sự kiện thời gian thực tới UI.
- `call/HgCallForegroundService.kt`, `call/CallRingActivity.kt`, `call/CallHangupReceiver.kt`, `fcm/HgCallNotifier.kt`, `fcm/HgFcmService.kt`: Hệ thống nhận cuộc gọi WebRTC nền, đổ chuông toàn màn hình khi khóa máy, nhận/từ chối cuộc gọi từ thanh thông báo.
- `security/EncryptedTokenStore.kt`, `security/HgSecurityVault.kt`, `ui/security/AppLockScreen.kt`, `ui/settings/SettingsSecurityScreen.kt`: Khóa ứng dụng bằng sinh trắc học (vân tay/khuôn mặt), mã PIN 4–6 số, TOTP 2FA, sao lưu/đồng bộ E2EE và cấu hình tự hủy tin nhắn (`1`, `7`, `29` ngày).
- `ui/chat/ChatRoomScreen.kt`, `ui/inbox/ChatListScreen.kt`, `media/HgMediaUploader.kt`: Giao diện danh sách hội thoại và phòng chat Material 3, hỗ trợ sửa tin nhắn với mã hóa bắt buộc (`encryptTextStrict`), tải lên tệp lớn chia mảnh 6MB mã hóa đầu cuối.

### 3. Quy tắc bất biến & Lệnh Build
1. **Không tự sinh khóa phòng đè:** Khi `GET /api/chats/:id/e2ee-key` trả về `has_existing_room_key == true` hoặc `POST /e2ee-key` trả về khóa chính thức từ thiết bị khác, phải dùng khóa đó và gọi `evictRoomKey` nếu khóa nháp bị từ chối.
2. **Lệnh kiểm tra & xuất APK Release (macOS Zsh):**
   - Kiểm tra biên dịch Kotlin: `cd ~/Desktop/hgchat-android && ./gradlew compileReleaseKotlin`
   - Xuất file cài đặt ra Desktop: `cd ~/Desktop/hgchat-android && ./gradlew assembleRelease && cp -f app/build/outputs/apk/release/app-release.apk ~/Desktop/HG-CHAT.apk`
<!-- HGCHAT_AND_ARCH_END -->

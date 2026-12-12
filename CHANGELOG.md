# Nhật ký cập nhật HG CHAT (Android APK)

<!-- HGCHAT_AND_CHANGELOG_20261210_START -->
## [2026-12-12 (Đợt 2)] — Cloud Key Vault HGK1-, Tìm kiếm SQLCipher FTS5 & Bộ Test Vector chéo nền tảng

### Tính năng mới (Added)
- **Cloud Key Vault Zero-Knowledge `HGK1-`** (`HgZeroKnowledgeE2ee.kt`, `HgApiClientE2ee.kt`, `SettingsSecurityScreen.kt`): Mã hóa & gộp toàn bộ khóa phòng theo chuẩn `v3:pbkdf2:` (PBKDF2-HMAC-SHA256 600.000 vòng + AES-GCM-256, AAD `"hg_vault:v3"`), đồng bộ chéo Web ↔ Android qua `/api/e2ee/backup`; thêm UI tạo mã, sao chép, sao lưu và khôi phục tin cũ.
- **Tìm kiếm tin nhắn cục bộ không dấu trên SQLCipher FTS5** (`HgLocalSearchStore.kt`, `ChatRoomScreen.kt`): Kho chỉ mục mã hóa SQLCipher + FTS5 (passphrase 256-bit lưu `EncryptedSharedPreferences`), nút kính lúp trên phòng chat lọc *Phòng này* / *Tất cả phòng* và cuộn thẳng tới tin nhắn.
- **Kiểm thử JUnit chéo nền tảng** (`app/src/test/`): `HgZeroKnowledgeE2eeTest.kt` (`e2ee_v3_vectors.json`, `vault_v3_vectors.json`) và `HgLocalSearchStoreTest.kt`.

### Sửa lỗi & Tối ưu (Fixed & Improved)
- **Mở khóa lịch sử Ratchet v3** (`HgZeroKnowledgeE2ee.kt`): Hỗ trợ `isHistoricalBackfill` (tối đa 10.000 tin, cache 64 khóa gần nhất) không làm lệch `chain_v3` hiện tại.

### Lịch sử commit đợt này
- `04db52b` (2026-12-12) — feat(search): add SQLCipher FTS5 local message search and ChatRoom search bar
- `90c1733` (2026-12-12) — feat(e2ee): add HGK1- Cloud Key Vault UI, historical ratchet backfill, and vault test vectors
- `6f6e141` (2026-12-12) — test(e2ee): add JUnit cross-platform E2EE v3 test vectors

## [2026-12-12 (Đợt 1)] — Tái cấu trúc mô-đun Android & Gom cấu hình Backend về một mối
### Tái cấu trúc & Tối ưu (Refactored)
- **Gom cấu hình backend (`app/build.gradle.kts`, `AndroidManifest.xml`, `HgSecurityVault.kt`):** Khai báo duy nhất `apiHost` trong `app/build.gradle.kts`, tự động đồng bộ vào `BuildConfig.BASE_URL` (dùng chung trong `HgSecurityVault.kt`) và `manifestPlaceholders["apiHost"]` cho deep-link trong `AndroidManifest.xml`.
- **Tách tầng API (`data/api/`):** Chia `HgApiClient.kt` (1.697 → 463 dòng) thành `HgApiClientE2ee.kt`, `HgApiClientMessaging.kt` và `HgApiClientSocial.kt`.
- **Tách giao diện phòng chat (`ui/chat/`):** Chia `ChatRoomScreen.kt` (2.952 → 1.804 dòng) sang `ChatMessageBubble.kt` và `ChatRoomSheets.kt`.

### Lịch sử commit gần nhất
- `a185c4b` (2026-12-12) — Centralize backend API host in Gradle BuildConfig and manifestPlaceholders
- `e0a7ec2` (2026-12-12) — refactor: modularize ChatRoomScreen and HgApiClient (<2k lines)

## [2026-12-10] — Chống ghi đè khóa phòng E2EE & Giải mã nguyên tử Ratchet v3

### Sửa lỗi & Nâng cấp bảo mật (Fixed & Security)
- **Ngăn xung đột khởi tạo khóa phòng (`HgApiClient.kt`):**
  - Bổ sung kiểm tra cờ `has_existing_room_key` trong `ensureChatE2eeReady` để Android chờ đồng bộ phong bì khóa từ Web/thiết bị khác thay vì tự sinh khóa phòng mới gây lệch khóa hai chiều.
  - Đọc và xác thực phản hồi JSON từ `POST /api/chats/:id/e2ee-key`; tự động nạp khóa chuẩn nếu server trả về khóa đã tồn tại hoặc gọi `evictRoomKey` nếu bị từ chối.
  - Khi `forceResync = true`, xóa sạch cache khóa phòng cũ trước khi tải lại từ server.
- **Giải mã nguyên tử & Dọn sạch Ratchet v3 (`HgZeroKnowledgeE2ee.kt`):**
  - Hoãn lưu trạng thái `chain_v3:` và `mk_v3:` vào `EncryptedSharedPreferences` cho đến khi `AES/GCM/NoPadding` giải mã thành công; tự xóa khóa tạm bị lỗi nếu giải mã thất bại.
  - Mở rộng `evictRoomKey` để xóa toàn bộ khóa Ratchet `chain_v3:<chatId>:*` và `mk_v3:<chatId>:*` khi đặt lại phòng chat.
- **Xác minh vân tay an toàn & Sửa tin nhắn (`HgApiClient.kt`, `ChatRoomScreen.kt`):**
  - Thay thế logic sinh vân tay giả trong `computeChatSafetyFingerprint` bằng thuật toán SHA-256 trên danh sách khóa công khai đa thiết bị khớp 100% với Web.
  - Truyền đầy đủ `myUid` và `myDevId` vào `encryptTextStrict` khi chỉnh sửa tin nhắn đã gửi.

### Lịch sử commit gần nhất
- `c3baa0d` (2026-12-10) — fix(e2ee): prevent room key overwrite and make v3 ratchet decrypt atomic
- `126a071` (2026-12-05) — security: add root and Magisk detection in HgSecurityVault
- `089db7a` (2026-12-05) — security: add HgSecurityVault 2026 overlay, direct HTTP call decline, and ProGuard JS rules
- `3e40208` (2026-12-05) — Community release: add example configs, MIT license & clean docs
<!-- HGCHAT_AND_CHANGELOG_20261210_END -->

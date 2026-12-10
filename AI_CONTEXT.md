<!-- HGCHAT_AND_AI_CTX_START -->
# AI_CONTEXT — HG CHAT (Android Native Kotlin & Jetpack Compose)

## 1. Định vị dự án
- **Thư mục cục bộ:** `~/Desktop/hgchat-android`
- **GitHub Remote:** `https://github.com/darylgroups-cloud/hgchat-android.git` (nhánh `main`)
- **Repo đồng hành (Web & Rust Worker):** `~/Desktop/rustgram` (`https://github.com/darylgroups-cloud/hgchat-web.git`)
- **Package:** `com.darylgroups.hgchat`

## 2. Luồng E2EE v3 & Tương thích Web
- Định dạng bản mã `v3`: `hg_e2ee:v3:<ver>:<uid_b64u>:<dev_b64u>:<idx>:<iv_b64>:<cipher_b64>` với AAD là chuỗi header.
- Cặp khóa định danh ECDH P-256 (`secp256r1`) lưu trong `EncryptedSharedPreferences` (`HgZeroKnowledgeE2ee.kt`), hỗ trợ sao lưu mã hóa Argon2id (`HGK1-...`).
- Trong `HgApiClient.ensureChatE2eeReady`, không được bỏ qua `has_existing_room_key` hoặc bỏ qua response của `POST /e2ee-key`.
- Trong `HgZeroKnowledgeE2ee.decryptText`, chỉ gọi `pendingEd?.apply()` sau `cipher.doFinal(cipherBytes)`.

## 3. Quy ước thao tác dành cho AI
1. Luôn đọc hàm mục tiêu bằng Python + `pbcopy` trước khi sửa; mọi bản vá phải tự backup vào `/tmp/`.
2. Lệnh Terminal chạy trên macOS Zsh không được có comment `#` ở cấp shell.
3. Luôn kiểm tra `./gradlew compileReleaseKotlin` trước khi build `assembleRelease` ra `~/Desktop/HG-CHAT.apk`.
4. Sau mỗi đợt nâng cấp được xác nhận, cập nhật đồng thời `CHANGELOG.md`, `README.md` và `AI_CONTEXT.md`.
<!-- HGCHAT_AND_AI_CTX_END -->

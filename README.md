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

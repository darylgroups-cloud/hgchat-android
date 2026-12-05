-repackageclasses 'o'
-allowaccessmodification
-optimizationpasses 5

-keepattributes JavascriptInterface
-keepclassmembers class com.darylgroups.hgchat.bridge.HgWebBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# BouncyCastle & OkHttp for hg-proto v1
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

-keep class net.zetetic.** { *; }

# === HG CHAT RELEASE PROTECTION ===
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.darylgroups.hgchat.bridge.** { *; }
-keep class com.darylgroups.hgchat.data.model.** { *; }
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**

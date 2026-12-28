# PulseVPN ProGuard / R8 Rules
# Preserve Psiphon Go JNI bridge, HostService callbacks, and app entry points.

-keep class ca.psiphon.** { *; }
-keep interface ca.psiphon.** { *; }
-keep class go.** { *; }
-keep interface go.** { *; }
-keep class psi.** { *; }
-keep interface psi.** { *; }

# Keep native callback implementations in PulseVpnService and Quick Settings tile
-keep class com.example.vpn.PulseVpnService { *; }
-keep class com.example.vpn.PulseVpnService$* { *; }
-keep class com.example.vpn.PulseVpnTileService { *; }
-keep class com.example.vpn.VpnConsentActivity { *; }

# Keep Home Screen Widget receiver and Data models
-keep class com.example.widget.PulseVpnWidgetProvider { *; }
-keep class com.example.data.** { *; }

# Suppress optional warning noise from OkHttp / Okio / Conscrypt
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn ca.psiphon.**
-dontwarn go.**
-dontwarn psi.**

# Keep stack trace line numbers lightly for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

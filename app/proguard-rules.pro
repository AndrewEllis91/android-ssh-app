# Preserve all app classes, models, ViewModels, and services from R8 stripping
-keep class com.minimal.pissh.** { *; }
-keepclassmembers class com.minimal.pissh.** { *; }

# Keep ViewModel constructors for reflection by ViewModelProvider
-keep class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# Fix for androidx.lifecycle:lifecycle-runtime-compose:2.8.2 consumer ProGuard typo (b/349889660)
-keep public class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
    public static androidx.compose.runtime.ProvidableCompositionLocal getLocalLifecycleOwner();
}

# Preserve JSch crypto algorithms, key exchange, and reflection classes
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**

# BouncyCastle and optional providers (targeted packages used by JSch)
-keep class org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.math.** { *; }
-keep class org.bouncycastle.util.** { *; }
-keep class org.bouncycastle.pqc.crypto.ntruprime.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn com.sun.jna.**
-dontwarn org.newsclub.net.unix.**
-dontwarn javax.security.auth.**

# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Gson rules
-keep class com.google.gson.** { *; }
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses
-keepattributes EnclosingMethod

# Ensure @Keep annotations are always honored
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Shizuku rules
-keep class rikka.shizuku.** { *; }
-keep class dev.rikka.shizuku.** { *; }

# Kotlin Reflect
-keep class kotlin.reflect.** { *; }
-keep class com.aislingheart.komorebi.domain.model.** { *; }

# Prevent over-minification of settings and registry classes
-keep class com.aislingheart.komorebi.data.repository.** { *; }
-keep class com.aislingheart.komorebi.domain.registry.** { *; }

# Data models for Gson
-keep class com.aislingheart.komorebi.data.model.** { *; }
-keepclassmembers class com.aislingheart.komorebi.data.model.** { *; }

# Keep ViewModel constructors for reflection-based instantiation
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}

# Ensure anonymous TypeToken subclasses (used for GSON generic lists) are kept
-keepclassmembers class * extends com.google.gson.reflect.TypeToken {
    protected <init>(...);
}

# SLF4J logging rules (prevent R8 missing class warnings)
-dontwarn org.slf4j.**
-keep class org.slf4j.** { *; }

# Keep R.string class and fields for runtime translation key reflection lookup
-keep class com.aislingheart.komorebi.R$string { *; }
-keepclassmembers class com.aislingheart.komorebi.R$string {
    public static <fields>;
}
-keep class androidx.appfunctions.** { *; }

# Komorebi Raycast / Vicinae runtime & store DTOs (Gson + QuickJS JNI)
-keep class com.aislingheart.komorebi.raycast.** { *; }
-keepclassmembers class com.aislingheart.komorebi.raycast.** { *; }
-keep class com.aislingheart.komorebi.launcher.** { *; }
-keepclassmembers class com.aislingheart.komorebi.launcher.** { *; }
-keep class com.dokar.quickjs.** { *; }
-keepclassmembers class com.dokar.quickjs.** { *; }

# Semantic photo search & Room models
-keep class com.aislingheart.komorebi.search.** { *; }
-keepclassmembers class com.aislingheart.komorebi.search.** { *; }

# Assistant repositories & Gson-serialized data models (memories, routines, tasks, tool specs)
-keep class com.aislingheart.komorebi.assistant.** { *; }
-keepclassmembers class com.aislingheart.komorebi.assistant.** { *; }

# Optional compression/optional runtime codecs referenced by commons-compress / quickjs / litert / mlkit
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn javax.naming.**
-dontwarn java.lang.instrument.**


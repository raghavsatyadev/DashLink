# Desktop release: ProGuard shrinks only (no optimization or obfuscation, see build.gradle.kts), on
# top of Compose's default rules. Unlike R8 it does not read the libraries' own rules, so libraries
# that load classes by name, through ServiceLoader or from native code are kept whole.

# --- Our code: kotlinx.serialization and Navigation saved state reach parts of it by name. ---
-keep class io.github.raghavsatyadev.dashlink.** { *; }
# AppKit (diagnostics, settings, desktop window/tray): JNA Win32 structures and callbacks by reflection.
-keep class io.github.raghavsatyadev.appkit.** { *; }
-keep class io.github.vinceglb.filekit.** { *; }

# --- Native code calls back into these. JNA maps interfaces to DLL functions by reflection. ---
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.jetbrains.skiko.** { *; }
-keep class org.jetbrains.skia.** { *; }

# --- Shrinking drops interfaces that default methods call through (VerifyError in JobSupport). ---
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.datetime.** { *; }
-keep class kotlinx.collections.immutable.** { *; }

# --- What finds ViewModels, navigation entries and settings by reflection. ---
-keep class androidx.lifecycle.** { *; }
-keep class androidx.navigation.** { *; }
-keep class androidx.navigationevent.** { *; }
-keep class androidx.savedstate.** { *; }
-keep class com.russhwolf.settings.** { *; }

# --- kotlinx.serialization: serializers are found through the companion's serializer(). ---
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, RuntimeVisibleAnnotations
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    static ** Companion;
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class **$$serializer { *; }
-keep class kotlinx.serialization.** { *; }

# --- ServiceLoader / reflection libraries (Ktor CIO, JDK crypto provider, Nucleus native media). ---
-keep class io.ktor.** { *; }
-keep class dev.whyoleg.cryptography.** { *; }
-keep class dev.nucleusframework.** { *; }

# --- OpenCV ("Hide faces"): the downloaded DLL finds native methods and CvException by name. ---
-keepclasseswithmembernames,includedescriptorclasses class org.opencv.** { native <methods>; }
-keep class org.opencv.core.CvException { *; }
-dontwarn org.opencv.**

# --- Optional parts of libraries the app never reaches. ---
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
-dontwarn org.graalvm.**
-dontwarn com.oracle.svm.**
-dontwarn com.sun.jna.**
-dontwarn java.lang.management.**
-dontwarn java.lang.invoke.**
-dontwarn org.bouncycastle.**
-dontwarn dev.nucleusframework.**
-dontwarn io.github.vinceglb.filekit.**
-dontwarn org.jetbrains.compose.devtools.**
-dontwarn org.jetbrains.compose.reload.**
-dontwarn androidx.compose.ui.**
-dontwarn io.ktor.**

# DashLink Android release rules (on top of proguard-android-optimize.txt and library consumer rules).

# Ktor server/client (CIO): optional JVM-only parts that never run on Android.
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
-dontwarn javax.naming.**
-dontwarn io.netty.**
-dontwarn reactor.blockhound.**

# cryptography-kotlin finds the JDK provider through ServiceLoader.
-keep class dev.whyoleg.cryptography.providers.jdk.** { *; }

# cryptography-kotlin's optional BouncyCastle bridge (only used when BC is on the classpath).
-dontwarn org.bouncycastle.**

# OpenCV ("Hide faces"): the library downloaded later finds native methods and CvException by name.
-keepclasseswithmembernames,includedescriptorclasses class org.opencv.** { native <methods>; }
-keep class org.opencv.core.CvException { *; }

-renamesourcefileattribute SourceFile

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

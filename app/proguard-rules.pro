# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Keep line numbers for readable release stack traces.
-keepattributes SourceFile,LineNumberTable

# LibVLC calls back into its Java classes from native code (JNI);
# R8 cannot see those references, so keep the whole namespace.
-keep class org.videolan.libvlc.** { *; }

# Strip verbose/debug logging from release builds so no diagnostic
# output (URLs, network state) ships to users via logcat.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Tink (via androidx.security:security-crypto) references javax.annotation
# compile-only annotations that don't exist on Android. Annotation-only —
# safe to ignore.
-dontwarn javax.annotation.**

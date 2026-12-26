# Keep standard Android components
-keepattributes *Annotation*

# Keep Shizuku UserService and AIDL interfaces for R8 release builds
-keep class com.assistant.opener.shizuku.** { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

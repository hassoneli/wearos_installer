# Keep Conscrypt native & reflection hooks
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**

# Keep Spake2 native JNI hooks used by libadb-android
-keep class io.github.muntashirakon.adb.** { *; }
-keep class io.github.muntashirakon.crypto.** { *; }
-dontwarn io.github.muntashirakon.**

# Keep sun-security-android X.509 certificate generator classes
-keep class android.sun.security.** { *; }
-dontwarn android.sun.security.**
-dontwarn sun.misc.**
-dontwarn java.lang.invoke.**

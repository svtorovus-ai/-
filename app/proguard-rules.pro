# JNI: імена native-методів і колбек onProgress викликаються з C++ за іменем
-keep class ua.callnotes.whisper.WhisperNative { *; }
-keep interface ua.callnotes.whisper.ProgressListener { *; }
-keep class * implements ua.callnotes.whisper.ProgressListener { void onProgress(int); }

# ADB-клієнт: conscrypt має JNI, sun.security і libadb ходять рефлексією
-keep class org.conscrypt.** { *; }
-keep class android.sun.security.** { *; }
-keep class io.github.muntashirakon.** { *; }
-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl
-dontwarn android.sun.**
-dontwarn sun.**
-dontwarn org.conscrypt.**

# Помічник запускається через app_process за іменем класу
-keep class ua.callnotes.shell.ShellServer { public static void main(java.lang.String[]); }

# JNI: імена native-методів і колбек onProgress викликаються з C++ за іменем
-keep class ua.callnotes.whisper.WhisperNative { *; }
-keep interface ua.callnotes.whisper.ProgressListener { *; }
-keep class * implements ua.callnotes.whisper.ProgressListener { void onProgress(int); }

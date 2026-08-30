# kotlinx.serialization keeps its generated serializers on the companion; R8 must not drop them.
-keepclassmembers class ** {
    *** Companion;
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.hakai.music.**$$serializer { *; }
-keepclassmembers class com.hakai.music.** {
    *** Companion;
}

# Room generates implementations by reflection over the abstract database class.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }

# The JavaScript bridge object is called by name from injected script.
-keepclassmembers class com.hakai.music.playback.bridge.** {
    @android.webkit.JavascriptInterface <methods>;
}

# WorkManager instantiates workers reflectively.
-keep class * extends androidx.work.ListenableWorker { <init>(...); }

# Media3 session components are resolved through the manifest.
-keep class com.hakai.music.playback.service.PlaybackService { *; }

# OkHttp ships references to optional platform classes.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

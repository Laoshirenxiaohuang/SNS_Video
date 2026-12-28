# Keep kotlinx.serialization generated serializers and models
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.snsvideo.app.**$$serializer { *; }
-keepclassmembers class com.snsvideo.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.snsvideo.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.snsvideo.app.model.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.snsvideo.app.model.** { *; }
-keepclassmembers enum com.snsvideo.app.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep Android entry points
-keep class com.snsvideo.app.SnsVideoApplication { *; }
-keep class com.snsvideo.app.MainActivity { *; }
-keep class com.snsvideo.app.QuickDownloadActivity { *; }
-keep class com.snsvideo.app.data.DownloadForegroundService { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Coil
-dontwarn coil.**

# Media3 & OkHttpDataSource
-dontwarn androidx.media3.**
-keep class androidx.media3.datasource.okhttp.** { *; }

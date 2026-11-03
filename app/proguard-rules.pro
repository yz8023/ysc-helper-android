# Kotlinx Serialization (cover all @Serializable classes across model & repository)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ysc.helper.**$$serializer { *; }
-keepclassmembers class com.ysc.helper.** {
    *** Companion;
}
-keepclasseswithmembers class com.ysc.helper.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp, Jsoup & Media3
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-dontwarn androidx.media3.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

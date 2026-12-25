-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.phonedeck.app.data.**$$serializer { *; }
-keepclassmembers class com.phonedeck.app.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.phonedeck.app.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.phonedeck.app.** { *; }

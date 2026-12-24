-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.phonedeck.app.data.protocol.**$$serializer { *; }
-keepclassmembers class com.phonedeck.app.data.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class com.phonedeck.app.data.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}

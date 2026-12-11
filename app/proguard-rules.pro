# Keep Kotlinx Serialization serializers and companions
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class moe.okay.hermes_master.**$$serializer { *; }
-keepclassmembers class moe.okay.hermes_master.** {
    *** Companion;
}
-keepclasseswithmembers class moe.okay.hermes_master.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Navigation 3 NavKey implementations
-keep class * implements androidx.navigation3.runtime.NavKey { *; }

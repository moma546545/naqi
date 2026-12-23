# Keep kotlinx.serialization metadata
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep,includedescriptorclasses class com.naqistudio.app.**$$serializer { *; }
-keepclassmembers class com.naqistudio.app.** {
    *** Companion;
}

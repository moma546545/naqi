# Keep kotlinx.serialization metadata & generic signatures for R8 Release builds
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep,includedescriptorclasses class com.naqistudio.app.**$$serializer { *; }
-keepclassmembers class com.naqistudio.app.** {
    *** Companion;
}
-keep @kotlinx.serialization.Serializable class com.naqistudio.app.** { *; }
-keepclassmembers enum com.naqistudio.app.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep WorkManager worker constructors for background JobWatchWorker
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep ML Kit QR scanner & Media3 optional references quiet in R8
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn androidx.media3.**


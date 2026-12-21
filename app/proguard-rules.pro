# Keep kotlinx.serialization metadata
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep,includedescriptorclasses class com.naqistudio.app.ml.model.**$$serializer { *; }
-keepclassmembers class com.naqistudio.app.ml.model.** {
    *** Companion;
}

# ONNX Runtime JNI classes
-keep class ai.onnxruntime.** { *; }

# Keep KissFFT JNI bridge methods for release builds
-keepclasseswithmembernames class com.naqistudio.app.core.dsp.KissFftBridge {
    native <methods>;
}

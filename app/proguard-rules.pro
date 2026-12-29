# Keep JNI bridge methods
-keepclasseswithmembernames class com.voxglass.app.engine.NativeBridge {
    native <methods>;
}

# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.voxglass.app.data.**$$serializer { *; }
-keepclassmembers class com.voxglass.app.data.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.voxglass.app.engine.**$$serializer { *; }
-keepclassmembers class com.voxglass.app.engine.** {
    *** Companion;
}

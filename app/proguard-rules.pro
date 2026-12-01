# Keep ReachCall Firestore models, annotations, and BuildConfig metadata for R8 release builds
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

-keep class com.example.data.model.** { *; }
-keepclassmembers class com.example.data.model.** { *; }
-keep class com.example.BuildConfig { *; }

# Keep JNI native callbacks (MapLibre GL)
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-dontwarn org.maplibre.**
-keep class org.maplibre.** { *; }

# Keep Credential Manager & Google Sign-In reflection classes
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn com.google.android.libraries.identity.googleid.**

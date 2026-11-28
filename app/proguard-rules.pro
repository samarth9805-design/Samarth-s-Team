# Keep ReachCall Firestore models and copyright BuildConfig metadata if R8 minification is enabled
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class com.example.data.model.** { *; }
-keepclassmembers class com.example.data.model.** { *; }
-keep class com.example.BuildConfig { *; }
-dontwarn org.osmdroid.**
-keep class org.osmdroid.** { *; }

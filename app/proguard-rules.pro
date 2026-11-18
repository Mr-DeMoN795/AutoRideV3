# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.

# Preserve line numbers for stack traces
-keepattributes SourceFile,LineNumberTable

# Preserve Annotations, Signatures, and Enclosing Methods
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Firebase Auth & Cloud Firestore Keep Rules
-keep class com.google.firebase.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**

# Keep Firestore Models & Serialization
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
}

# Keep All Application Classes, Services, Automation, and UI
-keep class com.example.** { *; }
-keepclassmembers class com.example.** { *; }

# Keep Coroutines & Lifecycle
-keepclassmembers class kotlinx.coroutines.** { *; }
-keepclassmembers class androidx.lifecycle.** { *; }

# Keep Enum values and name mapping
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

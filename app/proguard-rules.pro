# Keep line numbers for readable crash traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Strip verbose/debug logging from release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# ---- Phase 2 libraries ----
# PDFBox-Android: optional JPEG-2000 codec that is not bundled (JPX images in PDFs are simply not decoded).
-dontwarn com.gemalto.jp2.**
# PDFBox loads fonts, glyph lists and filters by name / from resources, and uses Bouncy Castle for
# PDF encryption through the JCA provider mechanism: keep both intact rather than risk broken PDFs in release only.
-keep class com.tom_roush.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**

# ML Kit text recognition: its components are discovered and instantiated by reflection
# (ComponentRegistrar classes with a no-arg constructor). Without these rules R8 strips the constructors
# and recognition silently returns nothing in release builds (defect P2-01).
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class com.google.firebase.components.** { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-keep class com.google.android.libraries.** { *; }
-dontwarn com.google.mlkit.**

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

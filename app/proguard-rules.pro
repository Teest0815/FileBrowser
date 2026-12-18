# Compose, Coil and Media3 ship their own consumer rules.
-dontwarn org.slf4j.**
# archive libraries use optional codecs and some reflection
-keep class org.apache.commons.compress.** { *; }
-keep class org.tukaani.xz.** { *; }
-keep class com.github.junrar.** { *; }
-keep class net.lingala.zip4j.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn javax.annotation.**
-dontwarn org.osgi.**
-dontwarn aQute.**

# PDFBox (text search + annotation rendering)
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
-dontwarn org.apache.pdfbox.**
-dontwarn javax.xml.**

# smaller dex
-allowaccessmodification
-repackageclasses ''
-optimizationpasses 5

# LAME (JNI)
-keep class com.naman14.androidlame.** { *; }
-dontwarn com.naman14.androidlame.**

# plugin API is implemented by dynamically loaded plugins
-keep class com.teest.filebrowser.pluginapi.** { *; }

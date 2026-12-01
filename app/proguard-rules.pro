# Compose, Coil and Media3 ship their own consumer rules.
-dontwarn org.slf4j.**
# archive libraries use optional codecs and some reflection
-keep class org.apache.commons.compress.** { *; }
-keep class org.tukaani.xz.** { *; }
-keep class com.github.junrar.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn javax.annotation.**
-dontwarn org.osgi.**
-dontwarn aQute.**

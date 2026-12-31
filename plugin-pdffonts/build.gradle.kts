// Data package, no code: a full copy of PDFBox's resource files including the Chinese/Japanese/Korean character tables
// that the app itself leaves out. The app reads them from here when this plugin is installed (see PdfFonts.kt).
plugins {
    id("com.android.application")
}

android {
    namespace = "com.teest.filebrowser.pdffonts"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.teest.filebrowser.pdffonts"
        minSdk = 26
        targetSdk = 34
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = run
        versionName = "1.$run"
    }

    // same signing key as the main app (see app/build.gradle.kts)
    val envKeystore = System.getenv("KEYSTORE_FILE")?.takeIf { file(it).exists() }
    signingConfigs {
        if (envKeystore != null) {
            create("fixed") {
                storeFile = file(envKeystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    val appSigning = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")

    buildTypes {
        release { signingConfig = appSigning }
        debug { signingConfig = appSigning }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

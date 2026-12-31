plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.teest.filebrowser"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.teest.filebrowser"
        minSdk = 26
        targetSdk = 34
        // CI sets GITHUB_RUN_NUMBER, so every build is newer than the last and installs as an update
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = run
        versionName = "1.$run"
        // only German and English strings of the libraries are kept
        resourceConfigurations += listOf("de", "en")
        // modern phones are all 64-bit ARM; the old 32-bit / x86 native libraries only add size
        ndk { abiFilters += "arm64-v8a" }
    }

    // One fixed key for every official build -> new versions install over old ones without uninstalling.
    // CI passes it through repository secrets (KEYSTORE_FILE / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD).
    // Without a key (own builds, pull requests) the debug key signs the build.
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
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = appSigning
        }
        debug {
            signingConfig = appSigning
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1,LICENSE*,NOTICE*,DEPENDENCIES}", "/META-INF/*.version", "/META-INF/*.kotlin_module",
                "/META-INF/versions/**", "/kotlin/**", "/DebugProbesKt.bin", "/kotlin-tooling-metadata.json",
                "/org/bouncycastle/**", "/**/*.kotlin_builtins",
            )
        }
    }
    buildFeatures { compose = true }
}

// The Chinese/Japanese/Korean character tables of PDFBox (1.2 MB packed) are not shipped in the app: they come with the plugin
// "PDF-Schriften" when someone needs them (PdfFonts.kt). Take them out of the merged assets before they are packaged.
tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets") && !name.contains("Test", ignoreCase = true)) {
        doLast { outputs.files.forEach { d -> File(d, "com/tom_roush/fontbox/resources/cmap").deleteRecursively() } }
    }
}

dependencies {
    implementation(project(":plugin-api"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.profileinstaller:profileinstaller:1.3.1") // compiles the baseline profile on install
    // archives: tar, gz, bz2, Z, 7z (+xz for LZMA) and rar
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.9")
    implementation("net.lingala.zip4j:zip4j:2.11.5") // password-protected ZIP (ZipCrypto and AES)
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1") // document scanner (edge detection, crop, clean-up) from the Play services
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1") // OCR, model comes from the Play services
    implementation("com.github.NorthernCaptain:TAndroidLame:1.1") { // LAME MP3 encoder
        exclude(group = "com.android.support")
    }
    // the bundled BouncyCastle (post-quantum tables, several MB) is only needed for public-key PDF encryption
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") { exclude(group = "org.bouncycastle") }
    implementation("com.github.junrar:junrar:7.5.5")
}

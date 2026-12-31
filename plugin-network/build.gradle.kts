plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.teest.filebrowser.network"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.teest.filebrowser.network"
        minSdk = 26
        targetSdk = 34
        // same numbering as the main app, so the plugin store can compare versions
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = run
        versionName = "1.$run"
        resourceConfigurations += listOf("de", "en")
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
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = appSigning
        }
        debug { signingConfig = appSigning }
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
                "/META-INF/versions/**", "/kotlin/**", "/DebugProbesKt.bin", "/kotlin-tooling-metadata.json", "/**/*.kotlin_builtins",
            )
        }
    }
    buildFeatures { compose = true }
    packaging {
        resources {
            excludes += listOf("META-INF/versions/**", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/MANIFEST.MF",
                // BouncyCastle ships 1.2 MB of data for post-quantum keys and cert-path texts that nothing here uses (the app drops them too)
                "org/bouncycastle/pqc/**", "org/bouncycastle/x509/**", "org/bouncycastle/**/*.properties")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation(project(":plugin-kit"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mwiede:jsch:0.2.20")      // SFTP
    implementation("com.hierynomus:smbj:0.13.0")          // SMB
    compileOnly(project(":plugin-api"))
}

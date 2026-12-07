plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Example of a custom plugin (see PLUGINS.md). It is built with the app and released as Plugin-Beispiel.apk.
android {
    namespace = "com.teest.filebrowser.hello"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.teest.filebrowser.hello"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // the interfaces live in the app; they must not be packed into the plugin
    compileOnly(project(":plugin-api"))
}

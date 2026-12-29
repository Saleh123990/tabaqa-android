plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val keyFile = File(System.getProperty("user.home"), ".android/tabaa.keystore") // keep it: updates install only with the same key
android {
    namespace = "app.tabaqa"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "io.github.saleh123990.tabaqa" // for good: Google Play never lets it change
        minSdk = 29
        targetSdk = 36
        versionCode = 8
        versionName = "0.6.0-beta"
        ndk { abiFilters += if (project.hasProperty("emu")) listOf("x86_64") else listOf("arm64-v8a") } // -Pemu: for the emulator
    }
    signingConfigs {
        if (keyFile.exists()) create("own") {
            storeFile = keyFile
            storePassword = File(keyFile.path + ".pass").readText().trim()
            keyAlias = "app"
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "rules.pro")
            signingConfig = signingConfigs.findByName("own")
        }
        debug { signingConfig = signingConfigs.findByName("own") }
    }
    androidResources { noCompress += "zip" }
    packaging { jniLibs { useLegacyPackaging = true } } // smaller APK file
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mwiede:jsch:2.28.10") // SSH, to put Tabaqa Screen on a printer
}

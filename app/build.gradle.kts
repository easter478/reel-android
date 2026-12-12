plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing uses signing/reel.keystore, which is not in the repository. Its passwords come from the
// REEL_STORE_PASSWORD / REEL_KEY_PASSWORD environment variables, or from a password helper command set as
// reel.passwordCommand in ~/.gradle/gradle.properties (the account name, storePassword or keyPassword, is added
// at the end). Without the keystore, builds are signed with the standard debug key, so anyone can build.
fun signingPassword(account: String): String? {
    System.getenv(if (account == "storePassword") "REEL_STORE_PASSWORD" else "REEL_KEY_PASSWORD")?.let { return it }
    val cmd = providers.gradleProperty("reel.passwordCommand").orNull ?: return null
    val run = providers.exec { commandLine(cmd.trim().split(Regex("\\s+")) + account); isIgnoreExitValue = true }
    return if (run.result.get().exitValue == 0) run.standardOutput.asText.get().trim() else null
}
val reelKeystore = rootProject.file("signing/reel.keystore")
val reelStorePassword = if (reelKeystore.exists()) signingPassword("storePassword") else null
val reelKeyPassword = if (reelKeystore.exists()) signingPassword("keyPassword") else null
val reelSigning = reelStorePassword != null && reelKeyPassword != null

android {
    namespace = "com.reel.player"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.reel.player"
        minSdk = 28
        targetSdk = 37
        versionCode = 22
        versionName = "1.7.7"
    }

    signingConfigs {
        if (reelSigning) create("reel") {
            storeFile = reelKeystore
            storePassword = reelStorePassword
            keyAlias = "reel"
            keyPassword = reelKeyPassword
        }
    }
    val signing = signingConfigs.getByName(if (reelSigning) "reel" else "debug")

    buildTypes {
        debug {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") } // x86_64 for the emulator
            signingConfig = signing
        }
        release {
            // Phones (arm64) and TVs / Fire TV sticks, many of which run 32-bit Android (armeabi-v7a).
            // The x86_64 libs stay in debug builds for the emulator.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signing
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging {
        jniLibs { useLegacyPackaging = true } // compress libVLC in the APK (~half the download)
        resources { excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-video:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    // Frosted glass
    implementation("dev.chrisbanes.haze:haze:2.1.0")
    implementation("dev.chrisbanes.haze:haze-blur:2.1.0")
    // Engine: libVLC (FFmpeg inside) — every codec, plus smb:// nfs:// upnp:// http(s) access
    implementation("org.videolan.android:libvlc-all:3.7.8")
    // WebDAV (PROPFIND) browsing
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // QR code for the phone remote
    implementation("com.google.zxing:core:3.5.3")
    // Media session / notification for background play
    implementation("androidx.media:media:1.8.0")
    // libVLC pulls the old legacy-support fragment; lift it so ActivityResult APIs are safe
    implementation("androidx.fragment:fragment:1.9.1")
}

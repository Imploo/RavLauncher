import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing: launcher/keystore.properties (never in git) points to the key in ~/.android/ravlauncher.
// CI writes the same file from repository secrets. Without it, builds fall back to the debug key.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// versionCode = commit count, so every commit on main gives a higher number (local and CI builds match).
// versionName comes from CI (-PravVersion=2026.11.0); local builds are "dev-r<count>".
val commitCount: Int = try {
    val p = ProcessBuilder("git", "rev-list", "--count", "HEAD").directory(rootDir).start()
    p.inputStream.bufferedReader().readText().trim().toInt().also { p.waitFor() }
} catch (e: Exception) { 1 }

android {
    namespace = "nl.tv.home"
    compileSdk = 35
    defaultConfig {
        applicationId = "nl.tv.home"
        minSdk = 26
        targetSdk = 30
        versionCode = commitCount
        versionName = (findProperty("ravVersion") as String?) ?: "dev-r$commitCount"
    }
    signingConfigs {
        if (!keystoreProps.isEmpty) create("release") {
            storeFile = file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        val signing = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        release {
            isMinifyEnabled = false
            signingConfig = signing
        }
        // same key for debug, so a debug build can update a release install and vice versa
        debug { signingConfig = signing }
    }
    lint { disable += "ExpiredTargetSdkVersion" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        FileInputStream(keystorePropsFile).use { load(it) }
    }
}
val releaseStorePath = keystoreProps.getProperty("storeFile")?.trim().orEmpty()
    .ifEmpty { System.getenv("YR_KEYSTORE_PATH").orEmpty() }
val releaseStorePass = keystoreProps.getProperty("storePassword")?.trim().orEmpty()
    .ifEmpty { System.getenv("YR_KEYSTORE_PASS").orEmpty() }
val releaseKeyAlias = keystoreProps.getProperty("keyAlias")?.trim().orEmpty()
    .ifEmpty { System.getenv("YR_KEY_ALIAS").orEmpty() }
val releaseKeyPass = keystoreProps.getProperty("keyPassword")?.trim().orEmpty()
    .ifEmpty { System.getenv("YR_KEY_PASS").orEmpty() }
val hasReleaseSigning = releaseStorePath.isNotEmpty() &&
    releaseStorePass.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPass.isNotEmpty() &&
    file(releaseStorePath).exists()

android {
    namespace = "com.youtuberust.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.youtuberust.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "1.1.0"
        setProperty("archivesBaseName", "YoutubeRust-v$versionName")

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStorePath)
                storePassword = releaseStorePass
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media:media:1.7.0")
}

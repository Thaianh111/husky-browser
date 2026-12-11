plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vName = (project.findProperty("huskyVersionName") as String?) ?: "1.0"
val vCode = ((project.findProperty("huskyVersionCode") as String?) ?: "1").toInt()

android {
    namespace = "vn.vta.huskybrowser"
    compileSdk = 37

    defaultConfig {
        applicationId = "vn.vta.huskybrowser"
        minSdk = 26
        targetSdk = 35
        versionCode = vCode
        versionName = vName
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        create("husky") {
            storeFile = file("husky.jks")
            storePassword = "huskyvta"
            keyAlias = "husky"
            keyPassword = "huskyvta"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("husky")
        }
        debug {
            signingConfig = signingConfigs.getByName("husky")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        jniLibs { useLegacyPackaging = true }
    }
}

dependencies {
    implementation("org.mozilla.geckoview:geckoview:162.0.20261204170453")
}

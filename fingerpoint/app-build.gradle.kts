plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "dev.fingerpoint.probe"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "dev.fingerpoint.probe"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "0.3"
    }
    signingConfigs {
        create("fp") {
            storeFile = file("../fp.keystore")
            storePassword = "android"
            keyAlias = "fp"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fp")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
    packaging { resources.excludes += setOf("META-INF/*.kotlin_module") }
    defaultConfig {
        ndk { abiFilters += listOf("arm64-v8a") }
    }
}
dependencies {
    implementation("com.cactuscompute:cactus-android:1.4.3-beta")
    // Cactus declares coroutines as runtime scope, so it never reaches the compile classpath.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
}

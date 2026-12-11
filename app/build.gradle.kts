plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.librehost.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.librehost.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "2.0-etapa1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    // libproot.so / libproot-loader.so se ejecutan desde nativeLibraryDir:
    // deben extraerse al disco (useLegacyPackaging) y no ser modificadas.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.apache.commons:commons-compress:1.21")
}

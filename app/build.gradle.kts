import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing config lives in the untracked keystore.properties; CI passes the
// same values through environment variables instead.
val ksProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun sign(key: String): String? = ksProps.getProperty(key) ?: System.getenv(key)

android {
    namespace = "com.saliokenya.salioxpress"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.saliokenya.salioxpress"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            if (sign("KEYSTORE_FILE") != null) {
                storeFile = rootProject.file(sign("KEYSTORE_FILE")!!)
                storePassword = sign("KEYSTORE_PASSWORD")
                keyAlias = sign("KEY_ALIAS")
                keyPassword = sign("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (sign("KEYSTORE_FILE") != null) signingConfig = signingConfigs.getByName("release")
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
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}

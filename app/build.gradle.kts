import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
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
        versionCode = 3
        versionName = "1.0.2"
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
        // A debug build installs beside the released app rather than replacing
        // it. The two are signed with different keys, so Android refuses the
        // swap anyway — and on a phone that is actually forwarding somebody's
        // payments, uninstalling to make room is not an acceptable way to test.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (sign("KEYSTORE_FILE") != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Compose. No icon pack: the audience is on metered data and 2–4GB
    // handsets, so every megabyte of APK is worth avoiding.
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

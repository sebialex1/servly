import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.sebialex.servly"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sebialex.servly"
        minSdk = 26
        // 28 on purpose: Android 10+ forbids exec() of files in the app's data dir for
        // targetSdk >= 29 (W^X). Servly runs its own Linux userland from there, like Termux.
        targetSdk = 28
        versionCode = (findProperty("VERSION_CODE") as String? ?: System.getenv("VERSION_CODE"))?.toIntOrNull() ?: 1
        versionName = (findProperty("VERSION_NAME") as String? ?: System.getenv("VERSION_NAME")) ?: "0.1.0"
    }

    fun signingValue(name: String): String? =
        (findProperty(name) as String? ?: System.getenv(name))?.takeIf { it.isNotBlank() }

    val keystorePath = signingValue("KEYSTORE_PATH")
    val releaseSigning = if (keystorePath != null && file(keystorePath).isFile) {
        signingConfigs.create("release") {
            storeFile = file(keystorePath)
            storePassword = signingValue("KEYSTORE_PASSWORD")
            keyAlias = signingValue("KEY_ALIAS")
            keyPassword = signingValue("KEY_PASSWORD") ?: signingValue("KEYSTORE_PASSWORD")
        }
    } else null

    buildTypes {
        release {
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}

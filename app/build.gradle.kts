import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val launcherIconSource = layout.projectDirectory.file("src/main/icon/launcher.png.enc")
val launcherResDir = layout.buildDirectory.dir("generated/launcher-res")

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
    sourceSets {
        getByName("main") {
            res.srcDir("build/generated/launcher-res")
        }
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

// Decodes the stored launcher picture and produces the mipmap set at build time.
val generateLauncherIcon = tasks.register("generateLauncherIcon") {
    inputs.file(launcherIconSource)
    outputs.dir(launcherResDir)
    doLast {
        val key = "s3rvly-icon".toByteArray()
        val raw = Base64.getDecoder().decode(
            launcherIconSource.asFile.readText().filterNot { it.isWhitespace() },
        )
        val png = ByteArray(raw.size) { i -> (raw[i].toInt() xor key[i % key.size].toInt()).toByte() }
        val source = ImageIO.read(png.inputStream())
        val out = launcherResDir.get().asFile

        fun scaled(size: Int): BufferedImage {
            val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(source, 0, 0, size, size, null)
            g.dispose()
            return image
        }

        mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)
            .forEach { (density, size) ->
                val dir = File(out, "mipmap-$density").apply { mkdirs() }
                ImageIO.write(scaled(size), "png", File(dir, "ic_launcher.png"))
            }

        val canvas = 432
        val foreground = BufferedImage(canvas, canvas, BufferedImage.TYPE_INT_ARGB)
        val g = foreground.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        val inner = (canvas * 0.62).toInt()
        g.drawImage(source, (canvas - inner) / 2, (canvas - inner) / 2, inner, inner, null)
        g.dispose()
        File(out, "mipmap-xxxhdpi").mkdirs()
        ImageIO.write(foreground, "png", File(out, "mipmap-xxxhdpi/ic_launcher_foreground.png"))
    }
}

tasks.named("preBuild") {
    dependsOn(generateLauncherIcon)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.security.crypto)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}

import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val scrcpyVersion = "5.1"
val scrcpyServerUrl = "https://github.com/Genymobile/scrcpy/releases/download/v$scrcpyVersion/scrcpy-server-v$scrcpyVersion"
val scrcpyServerSha256 = "7adb82c9634e015df3b34d7eef44a2a0fde4cd2a5d302a886e438e47f15c1739"
val scrcpyAssetFile = layout.projectDirectory.file("src/main/assets/scrcpy-server.jar").asFile

val downloadScrcpyServer by tasks.registering {
    description = "Downloads and SHA-256 verifies official scrcpy-server v$scrcpyVersion into assets"
    outputs.file(scrcpyAssetFile)

    doLast {
        fun sha256Hex(file: java.io.File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        if (scrcpyAssetFile.exists() && sha256Hex(scrcpyAssetFile) == scrcpyServerSha256) {
            logger.lifecycle("scrcpy-server v$scrcpyVersion already verified in assets.")
            return@doLast
        }

        scrcpyAssetFile.parentFile.mkdirs()
        logger.lifecycle("Downloading $scrcpyServerUrl ...")
        URI(scrcpyServerUrl).toURL().openStream().use { input ->
            scrcpyAssetFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        val actual = sha256Hex(scrcpyAssetFile)
        if (actual != scrcpyServerSha256) {
            scrcpyAssetFile.delete()
            throw GradleException(
                "scrcpy-server v$scrcpyVersion SHA-256 mismatch! Expected=$scrcpyServerSha256 Actual=$actual"
            )
        }
        logger.lifecycle("Verified scrcpy-server v$scrcpyVersion SHA-256=$actual")
    }
}

android {
    namespace = "com.pocketlink.host"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.pocketlink.host"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
        resValue("string", "launcher_label", "PocketLink")

        buildConfigField("String", "SCRCPY_VERSION", "\"$scrcpyVersion\"")
        buildConfigField("String", "SCRCPY_SERVER_SHA256", "\"$scrcpyServerSha256\"")
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
            } else {
                // Personal self-use fallback: sign release APK with debug key so it installs directly
                initWith(getByName("debug"))
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // A separate, non-debuggable install keeps the existing device and pairing intact.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            resValue("string", "launcher_label", "PocketLink 体验版")
            matchingFallbacks += listOf("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn(downloadScrcpyServer)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.stream.webrtc)
    implementation(libs.libadb.android)
    implementation(libs.conscrypt.android)
    implementation(libs.bcpkix)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.zxing.core)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}

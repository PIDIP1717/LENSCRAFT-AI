import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lenscraft.ai"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lenscraft.ai"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Phones use arm64. The CI emulator passes -Pabi=x86, which MediaPipe 0.10.14 ships.
        ndk { abiFilters += (project.findProperty("abi") as String?) ?: "arm64-v8a" }
    }

    // Release signing is configured only when CI provides the secrets.
    val keystorePath = System.getenv("KEYSTORE_PATH")
    if (keystorePath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
    }
    buildFeatures { compose = true }
    androidResources { noCompress += "tflite" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    implementation("com.google.ai.edge.litert:litert:1.0.1")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
}

// Models are fetched at build time rather than committed. Sources and licences: docs/MODELS.md.
val models = listOf(
    Triple(
        "selfie_multiclass_256x256.tflite",
        "https://storage.googleapis.com/mediapipe-models/image_segmenter/selfie_multiclass_256x256/float32/latest/selfie_multiclass_256x256.tflite",
        "c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0",
    ),
    Triple(
        "midas_v21_small_256.tflite",
        "https://github.com/isl-org/MiDaS/releases/download/v2_1/model_opt.tflite",
        "93d871071edff1218973ce25ee27ce95ccd20450c70a55e1b89efa3f5a772cdd",
    ),
)

val downloadModels by tasks.registering {
    val assets = file("src/main/assets")
    doLast {
        assets.mkdirs()
        for ((name, url, expected) in models) {
            val target = File(assets, name)
            if (!target.exists()) {
                val partial = File(assets, "$name.part")
                uri(url).toURL().openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
                check(partial.renameTo(target)) { "Could not store $name" }
            }
            val actual = MessageDigest.getInstance("SHA-256")
                .digest(target.readBytes()).joinToString("") { "%02x".format(it) }
            logger.lifecycle("MODEL $name $actual")
            check(expected.isEmpty() || expected == actual) { "Checksum mismatch for $name: $actual" }
        }
    }
}
tasks.named("preBuild") { dependsOn(downloadModels) }

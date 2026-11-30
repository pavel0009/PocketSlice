import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val bambuSource = (findProperty("pocketslice.bambuSource") as String?).orEmpty()
val depsPrefix = (findProperty("pocketslice.depsPrefix") as String?).orEmpty()

// native/build-engine.sh drops a prebuilt libpocketslice.so (with Bambu's engine) here.
// When it exists, Gradle just packages it instead of building the UI-only native stub.
val prebuiltEngine = file("src/main/jniLibs/arm64-v8a/libpocketslice.so").exists()

// Release signing: keystore.properties in the project root (never committed, see .gitignore):
//   storeFile=/Users/you/keys/pocketslice-upload.jks
//   storePassword=...
//   keyAlias=upload
//   keyPassword=...
val signingProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.pavel.pocketslice"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.pavel.pocketslice"
        minSdk = 26
        targetSdk = 36   // Google Play: new apps must target Android 16 (API 36)
        versionCode = 2
        versionName = "1.0.1"

        ndk {
            // Bambu's engine is heavy; ship arm64 only (every modern phone).
            abiFilters += listOf("arm64-v8a")
        }
        if (!prebuiltEngine) externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-fexceptions", "-frtti")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DBAMBU_SOURCE_DIR=$bambuSource",
                    "-DPOCKETSLICE_DEPS_PREFIX=$depsPrefix",
                )
            }
        }
    }

    if (!prebuiltEngine) externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        if (signingProps.getProperty("storeFile") != null) create("release") {
            storeFile = file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        buildConfig = true
    }
    packaging {
        jniLibs {
            // keep the engine uncompressed-friendly and don't strip it again
            keepDebugSymbols += listOf("**/libpocketslice.so")
        }
    }
    androidResources {
        // keep profile JSONs uncompressed-friendly and readable by name
        noCompress += listOf("json")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // MQTT client for printer control (pure Java, works on Android with a custom SSLSocketFactory)
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    // Google Play Billing: one-time "PocketSlice Pro" unlock (v8 is accepted by Play until Aug 2027)
    implementation("com.android.billingclient:billing-ktx:8.3.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

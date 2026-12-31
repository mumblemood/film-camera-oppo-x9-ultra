import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // AGP 9.0+ has built-in Kotlin support: do NOT apply org.jetbrains.kotlin.android
    // (CI-verified error). Compose compiler plugin still required/applied.
    alias(libs.plugins.kotlin.compose)
    // KSP/Room deferred to M6 (no entities yet).
}

// Release signing: keystore.properties at repo root (NEVER committed â€” see .gitignore).
// CI (.github/workflows/release.yml) writes it from GitHub Actions secrets.
// Local dev without the file builds unsigned debug/release normally.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) keystorePropertiesFile.inputStream().use { load(it) }
}
val hasReleaseSigning = keystorePropertiesFile.exists()

android {
    namespace = "com.filmcamera"
    // compileSdk 37.1 required by Compose BOM 2026.11.01 / viewfinder 1.7 (spec Â§11.2).
    compileSdk = 37
    defaultConfig {
        applicationId = "com.filmcamera"
        // minSdk 26: above viewfinder min (23); revisit at first build. targetSdk: VERIFY FGS rules (Â§12).
        minSdk = 26
        targetSdk = 36
        versionCode = 141
        versionName = "1.3.50"
    }
    signingConfigs {
        // Fixed debug key, committed on purpose (debug keys are not secret): every CI
        // runner would otherwise generate its own, and a debug APK from one run could
        // not be installed over one from another ("App not installed").
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // kotlinOptions DSL removed in newer Kotlin/AGP; canonical compilerOptions form:
    buildFeatures { compose = true }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // CameraX 1.7.0 (spec Â§6.1). camera-compose provides CameraXViewfinder.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.compose)
    // Background develop (Â§12): WorkManager foreground-capable jobs.
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.exifinterface)
    // Roll/library store (Â§11.4 S3): Room added at M6 with matching KSP pin.
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// Oppo Find X9 Ultra fork: own package id so it installs next to the original Film Camera
// app instead of replacing it (and needs no uninstall when the signing keys differ).
// Kept in its own block at the end of the file so daily upstream merges don't conflict.
// The launcher name is overridden in src/debug and src/release res.
android {
    defaultConfig {
        applicationIdSuffix = ".x9ultra"
        // CI build number, compared with the "debug-<n>" releases by the in-app update check.
        System.getenv("X9_BUILD")?.takeIf { it.isNotBlank() }?.let { versionNameSuffix = "+$it" }
        // Signed fork release (release-x9.yml): "<upstream version>.<n>", tagged "x9-<that>".
        System.getenv("X9_RELEASE")?.takeIf { it.isNotBlank() }?.let {
            val n = it.toInt()
            require(n in 1..99) { "X9_RELEASE must be 1..99, was $n" }
            versionNameSuffix = ".$n"
            versionCode = versionCode!! * 100 + n
        }
    }
    buildTypes {
        // Test builds are signed with the public debug key and so cannot update the released
        // app; a package id of their own lets both be installed side by side.
        getByName("debug") { applicationIdSuffix = ".debug" }
    }
}

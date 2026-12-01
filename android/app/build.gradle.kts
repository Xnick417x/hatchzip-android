import java.util.Properties

plugins {
    alias(libs.plugins.hatchzip.application)
}

// The app's base version tracks Cargo.toml; Android-only feature releases add a letter suffix (a, b, ...).
val workspaceVersion: String = run {
    val cargo = rootProject.layout.projectDirectory.file("../Cargo.toml").asFile.readText()
    Regex("""(?m)^version\s*=\s*"([^"]+)"""").find(cargo)?.groupValues?.get(1) ?: "0.0.0"
}
val androidVersionSuffix = "a"
val suffixCode = androidVersionSuffix.lowercase().firstOrNull()?.takeIf { it in 'a'..'z' }?.let { it - 'a' + 1 } ?: 0
val versionParts = workspaceVersion.split('.', '-').mapNotNull { it.toIntOrNull() } + listOf(0, 0, 0)
val computedVersionCode = versionParts[0] * 10_000_000 + versionParts[1] * 100_000 + versionParts[2] * 100 + suffixCode
val computedVersionName = "$workspaceVersion$androidVersionSuffix"

// Release signing comes from keystore.properties (kept out of git), or the HATCHZIP_KEYSTORE_* environment variables in CI, with the upload key that Play App Signing expects. Without either, the bundle is built unsigned, which checks that it builds but can't be uploaded.
val keystore = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? = keystore.getProperty(key) ?: System.getenv(env)

android {
    namespace = "io.github.xnick417x.hatch.app"

    defaultConfig {
        applicationId = "io.github.xnick417x.hatch"
        versionCode = computedVersionCode
        versionName = computedVersionName
        vectorDrawables.useSupportLibrary = true
        ndk {
            // The ABIs the engine is built for. AndroidX brings 32-bit x86 code of its own, which would let the app install where the engine can't load.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    // The NDK that strips the engine and extracts its symbols, the same one cargo-ndk builds with.
    ndkVersion = libs.versions.ndk.get()

    flavorDimensions += "distribution"
    productFlavors {
        // Full build (Google Play & GitHub releases): includes UnRAR when built with -Phatchzip.rar=true.
        create("full") {
            dimension = "distribution"
            buildConfigField("boolean", "FOSS_ONLY", "false")
        }
        // Pure FOSS build (F-Droid): built with -Phatchzip.rar=false so no non-free UnRAR code is linked.
        create("foss") {
            dimension = "distribution"
            buildConfigField("boolean", "FOSS_ONLY", "true")
        }
    }

    signingConfigs {
        val store = signingValue("storeFile", "HATCHZIP_KEYSTORE_FILE")
        if (store != null) {
            create("release") {
                // Relative to the Android project, where keystore.properties is.
                storeFile = rootProject.file(store)
                storePassword = signingValue("storePassword", "HATCHZIP_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "HATCHZIP_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "HATCHZIP_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
            // Function names for the Rust engine go into the App Bundle's metadata, so Play Console can read native crashes and ANRs. Users never download them.
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
        }
    }

    packaging {
        jniLibs {
            // Uncompressed and page aligned, as Android 15's 16 KB pages require.
            useLegacyPackaging = false
        }
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.kotlin_module", "DebugProbesKt.bin")
        }
    }

    bundle {
        abi { enableSplit = true }
        density { enableSplit = true }
        language { enableSplit = false }
    }

    buildFeatures {
        buildConfig = true
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":core:data"))
    implementation(project(":core:filesystem"))
    implementation(project(":core:engine"))
    implementation(project(":feature:home"))
    implementation(project(":feature:browser"))
    implementation(project(":feature:archive"))
    implementation(project(":feature:tasks"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:onboarding"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.compose.material3.navigation.suite)
    implementation(libs.compose.material3.adaptive)
    implementation(libs.compose.material3.adaptive.layout)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)

    androidTestImplementation(libs.androidx.test.uiautomator)
}

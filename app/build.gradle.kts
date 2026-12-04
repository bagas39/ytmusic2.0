plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val youtubedlVersion = "0.18.1"

val ytdlpLibraryAar by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

android {
    namespace = "com.bagas39.ytmusic2"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bagas39.ytmusic2"
        minSdk = 24
        targetSdk = 34
        versionCode = 6
        versionName = "1.3.0"

        ndk {
            abiFilters += listOf("x86", "x86_64", "armeabi-v7a", "arm64-v8a")
        }
    }

    androidResources {
        localeFilters += listOf("en", "id", "in")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt")
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "**/libpython.zip.so"
        }
    }
}

androidComponents.onVariants { variant ->
    val capName = variant.name.replaceFirstChar { it.uppercase() }
    val slimTask = tasks.register<SlimYtdlpRuntimeTask>("slim${capName}YtdlpRuntime") {
        libraryAar.from(ytdlpLibraryAar)
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(
        slimTask,
        SlimYtdlpRuntimeTask::outputJniDir
    )
    variant.sources.res?.addGeneratedSourceDirectory(
        slimTask,
        SlimYtdlpRuntimeTask::outputResDir
    )
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.media:media:1.7.0")

    // Jetpack Compose (Hybrid UI Control Dock)
    implementation(platform("androidx.compose:compose-bom:2024.10.00"))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.activity:activity-compose:1.9.3")
    // yt-dlp native untuk Android (engine yang dipakai Seal)
    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedlVersion")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$youtubedlVersion")
    ytdlpLibraryAar("io.github.junkfood02.youtubedl-android:library:$youtubedlVersion@aar")

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
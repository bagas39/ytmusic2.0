import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val youtubedlVersion = "0.18.1"
val ffmpegAudioBundleUrl =
    "https://github.com/bagas39/ffmpeg-android-audio/releases/download/v7.1.1-audio-1/ffmpeg-audio-android-v7.1.1-audio-1.zip"
val ffmpegAudioBundleSha256 =
    "c1df022a0a3ec4a36cf06bd4a33fd10c92ce5e6418db87d9505a7da237395f03"
val localFfmpegBundlePath = providers.gradleProperty("ffmpegAudioBundlePath")
val ffmpegCacheDir = File(gradle.gradleUserHomeDir, "caches/ytmusic2-ffmpeg")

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
    val fetchFfmpegTask = tasks.register<FetchFfmpegAudioTask>("fetch${capName}FfmpegAudio") {
        bundleUrl.set(ffmpegAudioBundleUrl)
        expectedSha256.set(ffmpegAudioBundleSha256)
        localBundlePath.set(localFfmpegBundlePath)
        cacheDir.set(ffmpegCacheDir)
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(
        slimTask,
        SlimYtdlpRuntimeTask::outputJniDir
    )
    variant.sources.jniLibs?.addGeneratedSourceDirectory(
        fetchFfmpegTask,
        FetchFfmpegAudioTask::outputJniDir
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
    // yt-dlp native untuk Android (engine yang dipakai Seal) + prebuilt FFmpeg audio-only
    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedlVersion")
    ytdlpLibraryAar("io.github.junkfood02.youtubedl-android:library:$youtubedlVersion@aar")

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.roborazzi)
}

val youtubedlVersion = "0.18.1"
val ffmpegAudioBundleUrl =
    "https://github.com/bagas39/ffmpeg-android-audio/releases/download/v7.1.1-audio-2/ffmpeg-audio-android-v7.1.1-audio-2.zip"
val ffmpegAudioBundleSha256 =
    "3a2cb208958697d8734bd2255a110ce04e3363d2382e6086312e90c94c079911"
val localFfmpegBundlePath = providers.gradleProperty("ffmpegAudioBundlePath")
val ffmpegCacheDir = File(gradle.gradleUserHomeDir, "caches/ytmusic2-ffmpeg")
val enableAbiSplits =
    providers.gradleProperty("enableAbiSplits").map(String::toBoolean).getOrElse(false)
val releaseKeystorePath = providers.environmentVariable("KEYSTORE_PATH").orNull
val releaseKeystorePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
val hasReleaseSigning =
    !releaseKeystorePath.isNullOrBlank() &&
        !releaseKeystorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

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
        versionCode = 10
        versionName = "1.3.4"

        if (!enableAbiSplits) {
            ndk {
                abiFilters += listOf("x86", "x86_64", "armeabi-v7a", "arm64-v8a")
            }
        }
    }

    if (enableAbiSplits) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
                isUniversalApk = true
            }
        }
    }

    androidResources {
        localeFilters += listOf("en", "id", "in")
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "**/libpython.zip.so"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2048m"
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2"
                )
            }
        }
    }
}

roborazzi {
    outputDir.set(file("src/test/snapshots/images"))
}

room {
    schemaDirectory("$projectDir/schemas")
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
    implementation(libs.androidx.core.ktx)
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.media:media:1.7.0")
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedlVersion")
    ytdlpLibraryAar("io.github.junkfood02.youtubedl-android:library:$youtubedlVersion@aar")

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
plugins {
    id("com.android.application") version "8.9.2"
}

val allApks = providers.gradleProperty("allApks").orNull == "true"
val androidAbis = if (!allApks) listOf("armeabi-v7a") else listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
val minimumAndroidApi = 23
val compileAndroidApi = 35
// skia-bindings 0.90.0 hardcodes API_LEVEL=26 and its prebuilt Skia binaries are built
// against API 26. The Java layer runs on API 23+, while the Rust/Skia native library
// must be compiled with platform 26 to match (mixing target 23 with -D__ANDROID_API__=26
// fails availability checks in NDK libc++ for strtof_l/strtod_l).
val rustNdkApi = 26
val androidNdkVersion = "27.3.13750724"
val rustLibraries = layout.buildDirectory.dir("generated/rustJniLibs/$allApks")

android {
    namespace = "com.altvos"
    compileSdk = compileAndroidApi
    ndkVersion = androidNdkVersion

    defaultConfig {
        applicationId = "com.altvos"
        minSdk = minimumAndroidApi
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include(*androidAbis.toTypedArray())
            isUniversalApk = allApks
        }
    }

    // API 23's PackageManager/NativeActivity cannot load uncompressed .so directly from the
    // APK (extractNativeLibs=false requires API 24+). Force extraction to nativeLibraryDir.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    sourceSets.named("main") {
        jniLibs.srcDir(rustLibraries)
    }

    applicationVariants.all {
        outputs.all {
            val apk = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            val architecture = apk.getFilter(com.android.build.OutputFile.ABI) ?: "universal"
            val suffix = if (buildType.name == "release") "-unsigned" else ""
            apk.outputFileName = "altvOS-${architecture}-${versionName}-${buildType.name}${suffix}.apk"
        }
    }
}

val buildRust by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    inputs.files(rootProject.files("Cargo.toml", "Cargo.lock", "build.rs", "src", "ui", "vendor/i-slint-backend-android-activity", "vendor/i-slint-renderer-skia"))
    inputs.property("abis", androidAbis)
    inputs.property("api", rustNdkApi)
    inputs.property("compileApi", compileAndroidApi)
    inputs.property("ndk", androidNdkVersion)
    outputs.dir(rustLibraries)

    doFirst {
        val sdk = android.sdkDirectory
        val ndk = android.ndkDirectory
        environment("ANDROID_HOME", sdk.absolutePath)
        environment("ANDROID_NDK_HOME", ndk.absolutePath)
        environment("ANDROID_NDK", ndk.absolutePath)
        // cargo-ndk's ANDROID_PLATFORM is the native API (26 for Skia); Slint's Java build uses the compile SDK.
        environment("ANDROID_JAR", sdk.resolve("platforms/android-${compileAndroidApi}/android.jar").absolutePath)
    }

    val targets = androidAbis.flatMap { listOf("-t", it) }
    commandLine(
        listOf("cargo", "ndk", "--platform", rustNdkApi.toString()) + targets +
            listOf("-o", rustLibraries.get().asFile.absolutePath, "build", "--release", "--locked")
    )
}

tasks.named("preBuild") {
    dependsOn(buildRust)
}

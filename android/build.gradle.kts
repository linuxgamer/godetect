plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.godetect.tf2demo"
    compileSdk = 35
    // Pin the build tools so AGP does not try to download its default (34.0.0)
    // on machines that only have the current SDK component installed.
    buildToolsVersion = "36.1.0"

    // APK names: demo-analysis-android-<buildType>.apk instead of android-<buildType>.apk.
    base {
        archivesName.set("demo-analysis-android")
    }

    signingConfigs {
        // The keystore is committed (standard Android debug credentials:
        // password "android", alias "androiddebugkey") so that CI builds and
        // local builds share one signature and update over each other without
        // uninstalling. Never use this key for store publishing.
        getByName("debug") {
            storeFile = rootProject.file("signing/debug.keystore")
        }
    }

    defaultConfig {
        applicationId = "dev.godetect.tf2demo"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "2.0.0"
        ndk {
            // 64-bit ARM only while the 3D player and its GLES renderer are
            // being brought up. Add the other ABIs once it is stable.
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildTypes {
        release {
            // R8 shrinks/dexes the Kotlin side; the proguard rules keep the
            // JNI entry points and the org.json reflection paths alive.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Signed with the debug key so CI-produced release APKs are
            // installable; no secrets to distribute, this build is not meant
            // for store publishing.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

// Cross-compiles the Rust JNI library into src/main/jniLibs; AGP picks the
// .so files up from there automatically. Requires cargo-ndk on PATH and
// ANDROID_NDK_HOME (or ANDROID_HOME/ndk/<version>) pointing at the NDK.
val cargoTargets = listOf("arm64-v8a")
val cargoArgs = mutableListOf("cargo", "ndk")
cargoTargets.forEach { cargoArgs += listOf("-t", it) }
cargoArgs += listOf("--platform", "26", "-o", layout.projectDirectory.dir("src/main/jniLibs").asFile.absolutePath)
cargoArgs += listOf("build", "--release")

tasks.register<Exec>("buildRust") {
    group = "build"
    description = "Builds the demo-analysis JNI library with cargo-ndk."
    workingDir = rootDir.resolve("rust")
    commandLine = cargoArgs
    environment("ANDROID_HOME", System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: "")
    // Optional but a big win: cache rustc invocations across clean build
    // directories and Kotlin-only rebuilds. The wrapper is inherited when
    // installed; no-op when it isn't.
    val wrapper = System.getenv("RUSTC_WRAPPER")
        ?: listOf("/usr/bin/sccache", "/usr/local/bin/sccache").firstOrNull { File(it).canExecute() }
    if (wrapper != null) environment("RUSTC_WRAPPER", wrapper)

    // Let Gradle skip the task when neither the Rust sources nor the
    // analyzer checkout changed. Cargo is incremental on its own, but this
    // avoids even starting it for Kotlin-only edits.
    inputs.dir(rootDir.resolve("rust/src"))
    inputs.file(rootDir.resolve("rust/Cargo.toml"))
    inputs.file(rootDir.resolve("rust/Cargo.lock"))
    rootDir.resolve("../tf2-demo-analyser/src").takeIf { it.isDirectory }?.let { inputs.dir(it) }
    outputs.dir(layout.projectDirectory.dir("src/main/jniLibs"))
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn("buildRust")
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Minimal JSON parsing for the JNI bridge; avoids pulling in serde-kotlin mirrors.
    implementation("org.json:json:20240303")

    testImplementation("junit:junit:4.13.2")
}

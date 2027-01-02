import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

// The ONNX Runtime the APK ships, from Maven Central. sherpa-onnx's own desktop builds use 1.28.2,
// which Maven Central does not have for Android.
val onnxRuntimeVersion = "1.32.0"
val onnxRuntimeDir = layout.buildDirectory.dir("onnxruntime")

fun cmakePath(path: String): String = path.replace('\\', '/')

// CI sets this on pull requests only. Main, tags, and local builds leave it unset.
val testBuild = System.getenv("BUDGIE_TEST_BUILD") == "1"

val onnxRuntimeAar = configurations.create("onnxRuntimeAar") {
    isCanBeConsumed = false
    isTransitive = false
}

android {
    namespace = "io.github.oorgalorg.budgie"
    compileSdk = 37
    // Android 13+ then offers the app's languages, one file under res/values-<language>/ each.
    androidResources { generateLocaleConfig = true }
    buildFeatures {
        resValues = true
    }
    // Pin the NDK to r27c for byte-identical native builds (F-Droid reproducible).
    ndkVersion = "27.2.12479018"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            // Exactly the version CI installs and F-Droid builds with, for identical native output.
            version = "3.31.6"
        }
    }

    defaultConfig {
        applicationId = "io.github.oorgalorg.budgie"
        minSdk = 30
        targetSdk = 37
        // Must grow with every release, or the APK won't install over the previous one.
        versionCode = 70
        versionName = "2.6.0-beta.4"
        // CI sets BUDGIE_GIT_SHA so About shows which commit a test APK contains.
        System.getenv("BUDGIE_GIT_SHA")?.take(7)?.takeIf { it.isNotEmpty() }?.let {
            versionNameSuffix = "-$it"
        }
        // The suffix lets a pull request APK sit beside main or a GitHub Release.
        if (testBuild) {
            applicationIdSuffix = ".test"
        }
        manifestPlaceholders["appLabel"] = if (testBuild) "Budgie Test" else "@string/app_name"
        manifestPlaceholders["appIcon"] = if (testBuild) "@mipmap/ic_launcher_test" else "@mipmap/ic_launcher"
        // IME subtype label in keyboard settings (manifest ${appLabel} covers the service row).
        resValue("string", "ime_subtype_label", if (testBuild) "Budgie Test" else "Budgie")

        // arm64-v8a only. ChromeOS x86_64 is omitted on purpose; app/lint.xml ignores that warning.
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                // Pass the project root so CMakeLists.txt can find third_party/.
                arguments(
                    "-DPROJECT_ROOT=${cmakePath(rootDir.absolutePath)}",
                    "-DSHERPA_ONNXRUNTIME_INCLUDE_DIR=${cmakePath(onnxRuntimeDir.get().asFile.resolve("headers").absolutePath)}",
                    "-DSHERPA_ONNXRUNTIME_LIB_DIR=${cmakePath(onnxRuntimeDir.get().asFile.resolve("jni/arm64-v8a").absolutePath)}",
                    // The Maven AAR links the C++ runtime statically. Match that model.
                    "-DANDROID_STL=c++_static"
                )
                abiFilters("arm64-v8a")
                targets("sherpa-onnx-jni", "copy-onnxruntime", "budgie-cpu")
            }
        }
    }

    // foss: GitHub and F-Droid, with no Google Play library. play: Google Play. These two keep one
    // applicationId, so a Play install and a GitHub install are the same app.
    flavorDimensions += "store"
    productFlavors {
        create("foss") { dimension = "store" }
        create("play") { dimension = "store" }
        // Budgie Lab keeps every dictation for study (docs/lab.md). It is never published, and its
        // own app ID lets it sit beside Budgie.
        create("lab") {
            dimension = "store"
            applicationIdSuffix = ".lab"
            manifestPlaceholders["appLabel"] = "Budgie Lab"
            manifestPlaceholders["appIcon"] = "@mipmap/ic_launcher_test"
            resValue("string", "ime_subtype_label", "Budgie Lab")
        }
    }

    // Release builds are signed with a fixed key from the environment (see .github/workflows/release.yml),
    // so new versions install over old ones. Local release builds without it fall back to the debug
    // key; the release workflow refuses to build without it. For the play bundle, the release
    // workflow puts the Play upload key in the same variables (docs/play-release.md).
    // CI debug builds, and pull request install builds, use DEBUG_KEYSTORE_FILE when that file
    // exists. The release key never signs those builds. When the debug keystore is absent, the
    // plugin keeps the default per-machine debug key.
    val releaseKeystore = System.getenv("RELEASE_KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }
    val debugKeystore = System.getenv("DEBUG_KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = releaseKeystore
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
        }
        if (debugKeystore != null) {
            getByName("debug") {
                storeFile = debugKeystore
                storePassword = System.getenv("DEBUG_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("DEBUG_KEY_ALIAS")
                keyPassword = System.getenv("DEBUG_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Optimized native code like a release build, so local transcription in a debug APK
            // runs at real speed (CMake's Debug type would build sherpa-onnx at -O0).
            externalNativeBuild { cmake { arguments("-DCMAKE_BUILD_TYPE=RelWithDebInfo") } }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // META-INF/version-control-info.textproto (the git revision). AGP's default for
            // release builds, set here because the reproducible build counts on it.
            vcsInfo { include = true }
        }
    }

    packaging {
        // Compressed in the APK: about 17 MB smaller download, unpacked by Android at install.
        jniLibs.useLegacyPackaging = true
    }

    // F-Droid rebuilds the APK from source. The dependency metadata block is not reproducible.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // Test icon files stay out of store and main APKs. CI adds this folder only for pull requests.
    if (testBuild) {
        sourceSets.named("main") {
            res.srcDir("src/testApp/res")
        }
    }

    // Lab wears the test icon, to tell it from Budgie.
    sourceSets.named("lab") { res.srcDir("src/testApp/res") }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            // android.util.Log etc. return defaults instead of throwing in JVM tests.
            isReturnDefaultValues = true
            // Opt-in JNI integration test, see LocalTranscriberIntegrationTest.
            all { test ->
                System.getenv("SHERPA_JNI_DIR")?.let {
                    test.systemProperty("java.library.path", it)
                    test.testLogging.showStandardStreams = true
                }
            }
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies.add(
    onnxRuntimeAar.name,
    "com.microsoft.onnxruntime:onnxruntime-android:$onnxRuntimeVersion@aar"
)

dependencies {
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    // Used directly (OnBackPressedCallback, the title bar's CoordinatorLayout), so declared, not
    // left to come in through appcompat and material.
    implementation("androidx.activity:activity:1.13.1")
    implementation("androidx.coordinatorlayout:coordinatorlayout:1.4.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
    // Play's In-App Updates. checkFossDependencies keeps every Play library out of foss.
    "playImplementation"("com.google.android.play:app-update-ktx:2.1.0")
    // The AAR is resolved only by onnxRuntimeAar. CMake links and copies libonnxruntime.so.
    // An implementation dependency would package the same .so a second time.

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}

// Unpack the Maven AAR before CMake runs. sherpa-onnx links against these files.
// Sync, not Copy: headers that a new ONNX Runtime version dropped don't stay behind.
val extractOnnxRuntime = tasks.register<Sync>("extractOnnxRuntime") {
    group = "build"
    description = "Unpack ONNX Runtime headers and arm64-v8a libonnxruntime.so from the Maven AAR."
    from(onnxRuntimeAar.elements.map { artifacts ->
        zipTree(artifacts.single().asFile)
    }) {
        include("headers/**", "jni/arm64-v8a/libonnxruntime.so")
    }
    into(onnxRuntimeDir)
}

tasks.named("preBuild").configure { dependsOn(extractOnnxRuntime) }

// F-Droid refuses Google Play, Play services and Firebase libraries, so every foss build fails
// when one gets into foss.
val nonFreeGroups = listOf("com.google.android.play", "com.google.android.gms", "com.google.firebase")
val checkFossDependencies = tasks.register("checkFossDependencies") {
    group = "verification"
    description = "Fail when a foss runtime classpath contains a Play, Play services or Firebase module."
    val classpaths = listOf("fossDebugRuntimeClasspath", "fossReleaseRuntimeClasspath")
        .map { configurations.named(it) }
    doLast {
        val found = classpaths.flatMap { cp ->
            cp.get().incoming.resolutionResult.allComponents
                .mapNotNull { it.moduleVersion }
                .filter { m -> nonFreeGroups.any { m.group.startsWith(it) } }
                .map { "${cp.name}: $it" }
        }
        if (found.isNotEmpty()) throw GradleException("Non-free Google libraries in foss:\n" + found.joinToString("\n"))
    }
}
tasks.matching { it.name.startsWith("preFoss") && it.name.endsWith("Build") }
    .configureEach { dependsOn(checkFossDependencies) }
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }
    .configureEach { dependsOn(extractOnnxRuntime) }

// Baseline profiles are compiled from profiling annotations and dex content.
// Disabling them removes assets/dexopt/baseline.prof[m] from the APK.
// They are non-essential for correctness and can vary between build environments.
tasks.configureEach {
    if (name.contains("ArtProfile", ignoreCase = true)) enabled = false
}

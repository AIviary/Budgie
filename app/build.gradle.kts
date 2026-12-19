import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

android {
    namespace = "com.evilknivel.phonewhisper"
    compileSdk = 37
    // Pin the NDK to r27c for byte-identical native builds (F-Droid reproducible).
    ndkVersion = "27.2.12479018"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1+"
        }
    }

    defaultConfig {
        // Budgie installs as its own app; the Kotlin package stays com.evilknivel.phonewhisper so
        // later commits from evilknivel/phone-whisper still merge.
        applicationId = "io.github.oorgalorg.budgie"
        minSdk = 30
        targetSdk = 37
        // Must grow with every release, or the APK won't install over the previous one.
        versionCode = 36
        versionName = "1.9.0"
        // CI sets BUDGIE_GIT_SHA so About shows which commit a test APK contains.
        System.getenv("BUDGIE_GIT_SHA")?.take(7)?.takeIf { it.isNotEmpty() }?.let {
            versionNameSuffix = "-$it"
        }

        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                // Pass the project root so CMakeLists.txt can find third_party/.
                arguments(
                    "-DPROJECT_ROOT=${rootDir}",
                    "-DORT_INSTALL_DIR=${rootDir}/build/onnxruntime-android-install",
                    "-DANDROID_STL=c++_shared"
                )
                abiFilters("arm64-v8a")
            }
        }
    }

    // Release builds are signed with a fixed key from the environment (see .github/workflows/release.yml),
    // so new versions install over old ones. Local release builds without it fall back to the debug
    // key; the release workflow refuses to build without it.
    val releaseKeystore = System.getenv("RELEASE_KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = releaseKeystore
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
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

dependencies {
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    // Used directly (OnBackPressedCallback, the title bar's CoordinatorLayout), so declared, not
    // left to come in through appcompat and material; same versions those bring.
    implementation("androidx.activity:activity:1.8.0")
    implementation("androidx.coordinatorlayout:coordinatorlayout:1.1.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.apache.commons:commons-compress:1.28.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}

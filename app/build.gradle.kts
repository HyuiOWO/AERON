plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.diffplug.spotless")
}

// Code formatting (v0.6.3 PR4): ktlint via Spotless, 120-column limit from
// .editorconfig. Generated UniFFI bindings are excluded (regenerated every
// build by core/build.rs).
spotless {
    kotlin {
        target("src/main/kotlin/**/*.kt", "src/test/**/*.kt", "src/androidTest/**/*.kt")
        targetExclude("src/main/kotlin/uniffi/**/*.kt")
        // function-naming fights @Composable idiom (AERONApp/AboutScreen/...);
        // no-wildcard-imports fights Compose layout/material3 wildcards.
        ktlint("1.3.1").editorConfigOverride(
            mapOf(
                "ktlint_standard_function-naming" to "disabled",
                "ktlint_standard_no-wildcard-imports" to "disabled",
            ),
        )
    }
}

android {
    namespace = "com.aeron.browser"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.aeron.browser"
        // API 26 (Android 8.0) keeps the footprint small while covering the
        // vast majority of in-use devices and lets us ship vector/adaptive
        // launcher icons without per-density PNGs.
        minSdk = 26
        targetSdk = 34
        versionCode = 22
        versionName = "0.7.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }

        // Only ship the ABIs we actually build the Rust core for. x86_64 is
        // included (v0.5.7) so the CI emulator smoke test can load the native
        // core — an arm-only APK cannot start on an x86_64 emulator at all.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        // Fixed keystore (committed, see .gitignore exception) so the APK is
        // signed with a STABLE key across builds. This lets a device install-over
        // a previous build without first uninstalling it. AGP auto-creates a
        // `debug` signing config, but configuring it inline via
        // `signingConfigs { debug { ... } }` resolves `debug` to the *build-type*
        // accessor in this AGP version (wrong receiver type), so we define an
        // explicit `release` config backed by the committed debug.keystore and
        // point the build types at it instead.
        create("release") {
            storeFile = file("debug.keystore")
            storePassword = "aerondebugkey"
            keyAlias = "aeron"
            keyPassword = "aerondebugkey"
            storeType = "PKCS12"
        }
    }

    buildTypes {
        release {
            // Optimized build (v0.6.2): R8 minify + resource shrinking.
            // Same ".debug" applicationId suffix and same keystore as the
            // debug build, so app-release.apk installs OVER app-debug.apk
            // releases from earlier versions and keeps user data.
            isMinifyEnabled = true
            isShrinkResources = true
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("release")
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
        // AGP 8 disables BuildConfig generation by default; CrashReporter.kt
        // reads BuildConfig.VERSION_NAME / VERSION_CODE, so opt back in.
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            // Robolectric JVM tests (e.g. the cold-start DB-path regression
            // test) need the merged manifest/resources on the unit-test
            // classpath; without this they cannot create a Context.
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    // AndroidX core + lifecycle
    implementation("androidx.core:core-ktx:1.13.1")
    // Splash screen API (cold-start branding while the Rust core / UI initialise).
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.activity:activity-compose:1.9.0")
    // Daily background filter-list refresh (v0.6.2); network-constrained.
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Compose (versions managed by the BOM)
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Pull-to-refresh around the WebView (v0.7.2 PR4).
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Persistence: history, bookmarks, settings and the adblock whitelist all
    // live in the Rust core (Storage, backed by bundled rusqlite). The old
    // Room + DataStore + Gson layer was removed in v0.5.4 — the Rust side opens
    // the same `aeron.db` file Room used, so existing data migrates in place.
    //
    // The ONLY exception keeping the DataStore library is SessionMigration.kt
    // (marked "xóa ở v0.6.0"): a one-time v0.5.3 → v0.5.5 class that reads the
    // old `aeron_session.preferences_pb` to copy the saved session into the new
    // file. Remove this dependency once that class is deleted.
    // NOTE: no Jetpack DataStore dependency since v0.5.8 (session/settings
    // persistence is plain files + Rust SQLite; the legacy preferences_pb is
    // read once by Rust migrateSettingsFromV053).

    // JNA runtime required by the UniFFI-generated Kotlin bindings that call
    // into the Rust core (com.sun.jna.*). Version must be >= 5.12.0 per UniFFI.
    // On Android JNA MUST be the AAR variant: the plain JAR ships no native
    // libjnidispatch.so, so UniFFI's first call into the Rust core would throw
    // UnsatisfiedLinkError at runtime and crash the app on real devices. The
    // AAR bundles libjnidispatch for every ABI we ship.
    implementation("net.java.dev.jna:jna:5.14.0@aar")

    // Tests
    testImplementation("junit:junit:4.13.2")
    // Robolectric: JVM cold-start regression tests (StorageManager DB path).
    // Runs for real in CI via :app:testDebugUnitTest (build-and-test.yml).
    testImplementation("org.robolectric:robolectric:4.13")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    // ApplicationProvider for the instrumented cold-start smoke test; runs on
    // the emulator in .github/workflows/smoke-test.yml. (ActivityScenario
    // lives in androidx.test:core too, but we launch via Instrumentation to
    // avoid depending on the spotty androidx.activity:activity-testing module.)
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.6.8")
}

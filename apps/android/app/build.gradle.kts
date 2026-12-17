import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Release signing: apps/android/key.properties (written by CI from repository secrets), or the same
// four values as environment variables. Without them the release build uses the debug key, so forks
// and local builds still produce an installable APK.
val signing: Map<String, String?> = run {
    val file = rootProject.file("key.properties")
    val props = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }
    fun value(prop: String, env: String) = props.getProperty(prop) ?: System.getenv(env)
    mapOf(
        "storeFile" to value("storeFile", "ANDROID_KEYSTORE_FILE"),
        "storePassword" to value("storePassword", "ANDROID_KEYSTORE_PASSWORD"),
        "keyAlias" to value("keyAlias", "ANDROID_KEY_ALIAS"),
        "keyPassword" to value("keyPassword", "ANDROID_KEY_PASSWORD"),
    )
}
val hasReleaseKey = signing.values.all { !it.isNullOrBlank() }

android {
    namespace = "com.wisdomose.journalbuddy"
    // AndroidX releases from late 2026 (Compose 1.13, Navigation 2.10) require compiling against 37.2.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.wisdomose.journalbuddy"
        // Credential Manager passkeys need Android 9 (API 28) or later.
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "BASE_URL", "\"https://journal.wisdomose.com\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(signing.getValue("storeFile")!!)
                storePassword = signing["storePassword"]
                keyAlias = signing["keyAlias"]
                keyPassword = signing["keyPassword"]
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        // The end-to-end build: the debug build pointed at an API started from source on the CI runner
        // (.github/workflows/android-e2e.yml). 10.0.2.2 is the emulator's name for the runner itself;
        // plain HTTP to it is allowed by src/e2e/res/xml/network_security_config.xml and nowhere else.
        // The release build is not touched by any of this.
        create("e2e") {
            initWith(getByName("debug"))
            matchingFallbacks += listOf("debug")
            buildConfigField("String", "BASE_URL", "\"http://10.0.2.2:3000\"")
        }
    }
    // Unit tests run on the build type that instrumented tests use, so the
    // default stays debug; the end-to-end workflow passes -PtestBuildType=e2e.
    testBuildType = providers.gradleProperty("testBuildType").getOrElse("debug")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Each instrumented test starts from a clean app (database, session, WorkManager).
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
        animationsDisabled = true
    }
}

// Room's schema for each database version, committed so later migrations can be checked against it.
room {
    schemaDirectory("$projectDir/schemas")
}

// The shared calculation cases are read where they are (spec/calc-cases at the repository root),
// never copied: CalcCasesTest runs the files marked for "android" against the app's calc copy.
val calcCasesDir: File = rootProject.file("../../spec/calc-cases")
tasks.withType<Test>().configureEach {
    inputs.dir(calcCasesDir).withPropertyName("calcCases").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("calcCasesDir", calcCasesDir.absolutePath)
}

dependencies {
    implementation(project(":api-client"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.lucide.icons)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)
    "e2eImplementation"(libs.compose.ui.test.manifest)
}

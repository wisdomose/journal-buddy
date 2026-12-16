import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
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
    }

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
    }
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

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

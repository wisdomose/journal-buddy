// The generated client for /api/v1 (PLAN.md §2): API interfaces and models only, written by
// `pnpm clients` from openapi/openapi.json into src/main/kotlin. Never edited by hand; CI fails when
// it is stale. Its own module so regenerating replaces the whole source tree and nothing else, and
// so it compiles once and is cached while the app changes.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.wisdomose.journalbuddy.api"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // In the interfaces' and models' signatures, so the app sees them too.
    api(libs.retrofit)
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
}

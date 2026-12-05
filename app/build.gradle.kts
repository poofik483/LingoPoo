plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.lingopoo.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lingopoo.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = false
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests {
            // android.util.Log is stubbed to throw in local unit tests,
            // so any code path that logs — including every "discarded a
            // malformed item" branch in Exercise.kt, which is precisely
            // what those tests exercise — would fail for the logging
            // rather than the logic. Defaults make Log a no-op.
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.security.crypto)
    // Every provider network call (Fish Audio preview, OpenRouter/Groq/
    // Gemini model lists and health checks) went through plain
    // HttpURLConnection until this reused the reference voicetts
    // project's networking stack. Some networks appear to block DNS
    // resolution for specific domains only (fish.audio, Google's
    // generativelanguage.googleapis.com) — plain HttpURLConnection with
    // the system resolver just hangs/times out on exactly those, which
    // is why voice preview and Gemini's model list failed while
    // OpenRouter/Groq (different domains) didn't. See NetworkClients.kt.
    implementation(libs.okhttp)
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.8") {
        exclude(group = "com.github.k2-fsa.sherpa-onnx", module = "sherpa-onnx-jvm")
    }
    implementation("org.apache.commons:commons-compress:1.28.0")

    testImplementation(libs.junit)
    // The real org.json, because the android.jar used by local unit
    // tests stubs every method to throw "not mocked" — and the JSON
    // round-trip (generate -> parse -> persist -> reload) is exactly
    // the part of the exercise model most worth testing off-device.
    testImplementation("org.json:json:20231013")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

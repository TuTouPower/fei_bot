import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { load(it) }
    }
}

fun prop(key: String, fallback: String): String {
    return (localProps.getProperty(key) ?: System.getenv(key) ?: fallback)
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
}

android {
    namespace = "com.aifei.agent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aifei.agent"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        buildConfigField("String", "DEFAULT_LLM_BASE_URL", "\"${prop("workbuddy.baseUrl", "http://127.0.0.1:7864/v1")}\"")
        buildConfigField("String", "DEFAULT_LLM_API_KEY", "\"${prop("workbuddy.apiKey", "")}\"")
        buildConfigField("String", "DEFAULT_LLM_MODEL", "\"${prop("workbuddy.model", "hy4flash-free")}\"")
        buildConfigField("String", "DEFAULT_WHISPER_URL", "\"${prop("groq.url", "https://api.groq.com/openai/v1/audio/transcriptions")}\"")
        buildConfigField("String", "DEFAULT_WHISPER_API_KEY", "\"${prop("groq.apiKey", "")}\"")
        buildConfigField("String", "DEFAULT_WHISPER_MODEL", "\"${prop("groq.model", "whisper-large-v3")}\"")
        buildConfigField("String", "DEFAULT_MAC_LAN_IP", "\"${prop("mac.lanIp", "192.168.31.76")}\"")
        buildConfigField("String", "DEFAULT_PROXY_HOST", "\"${prop("proxy.host", "")}\"")
        buildConfigField("int", "DEFAULT_PROXY_PORT", prop("proxy.port", "7890"))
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

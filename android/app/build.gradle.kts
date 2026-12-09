plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun envOr(name: String, fallback: String) = System.getenv(name)?.takeIf { it.isNotBlank() } ?: fallback

android {
    namespace = "org.vhsfever.review"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.vhsfever.review"
        minSdk = 26
        targetSdk = 35
        versionCode = envOr("GITHUB_RUN_NUMBER", "1").toInt()
        versionName = "0.1." + envOr("GITHUB_RUN_NUMBER", "1")
        buildConfigField("String", "TMDB_TOKEN", "\"" + envOr("TMDB_API_READ_ACCESS_TOKEN", "") + "\"")
        buildConfigField("String", "REPO", "\"homelessbrian/vhs-fever-catalog\"")
        buildConfigField("String", "BOXART_REPO", "\"homelessbrian/vhs-fever-boxart\"")
    }
    signingConfigs {
        create("stable") {
            // Same fixed key as before, now supplied from CI secrets — never committed.
            storeFile = file("vhsfever-review.keystore")
            storePassword = System.getenv("REVIEW_KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("REVIEW_KEY_ALIAS") ?: ""
            keyPassword = System.getenv("REVIEW_KEY_PASSWORD") ?: ""
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("stable") }
        getByName("release") {
            // Android's standard shrink-and-optimize step: a smaller, noticeably smoother app.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("stable")
        }
    }
    // The FFmpeg decoder's libraries depend on each other; extracting them
    // at install lets the system linker find them (loading straight from
    // the APK fails on some phones and the player crashes on open).
    packaging { jniLibs { useLegacyPackaging = true } }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.9.3")
    implementation("androidx.media3:media3-ui:1.9.3")
    // FFmpeg software decoding for formats phones can't play natively
    // (MPEG-2 video in DVD-rip MKVs, Dolby/DTS soundtracks), same as the TV app.
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.9.3-0.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Streaming JSON reader for the movie list (com.google.gson.stream.JsonReader):
    // android.util.JsonReader is a stub that throws in unit tests, so the feed parse uses Gson's.
    implementation("com.google.code.gson:gson:2.11.0")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.downtube"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.downtube"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // Motor de extracción de YouTube
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.5")
    // Herramienta super eficiente para descargar cosas (la usaremos más adelante)
    implementation("com.squareup.okhttp3:okhttp:4.11.0")
    // Coil para cargar imágenes asíncronamente en Compose
    implementation("io.coil-kt:coil-compose:2.4.0")
    // Librería completa de íconos de Material Design para Compose
    implementation("androidx.compose.material:material-icons-extended")
    // ExoPlayer para reproducir video y audio
    implementation("androidx.media3:media3-exoplayer:1.2.0")
    implementation("androidx.media3:media3-ui:1.2.0")
    // Reproducción de transmisiones en vivo (HLS)
    implementation("androidx.media3:media3-exoplayer-hls:1.2.0")
    implementation("net.jthink:jaudiotagger:3.0.1")
    // Módulo de sesión para Media3 (Foreground Service)
    implementation("androidx.media3:media3-session:1.2.0")
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
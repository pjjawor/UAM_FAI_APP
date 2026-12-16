plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pjjawor.fai"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pjjawor.fai"
        minSdk = 26
        targetSdk = 34
        // Numer przebiegu CI rośnie z każdym buildem — po nim aplikacja poznaje, że jest aktualizacja (Updater.kt, version.json).
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = run ?: 1
        versionName = if (run != null) "1.$run" else "dev"
        resValue("string", "build_sha", System.getenv("GITHUB_SHA")?.take(7) ?: "dev")
    }

    // Stały klucz podpisu (aktualizacje instalują się na wierzch). Repozytorium jest publiczne:
    // klucza nie ma w kodzie — CI odtwarza go z sekretu DEBUG_KEYSTORE_B64.
    signingConfigs {
        getByName("debug") {
            if (file("debug.keystore").exists()) {
                storeFile = file("debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.testLogging {
                    events("failed")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    showExceptions = true
                    showCauses = true
                }
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // skaner kodów Google (bez uprawnienia do aparatu)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // kody QR i kreskowe na etykiety sprzętu własnego (tylko generowanie, bez sieci)
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}

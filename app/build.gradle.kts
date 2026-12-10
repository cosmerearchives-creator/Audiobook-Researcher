plugins { id("com.android.application") }

android {
    namespace = "com.cosmerearchives.audiobookresearcher"
    compileSdk = 35

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "com.cosmerearchives.audiobookresearcher"
        minSdk = 26
        targetSdk = 35
        versionCode = (providers.gradleProperty("releaseVersionCode").orNull ?: "1").toInt()
        versionName = providers.gradleProperty("releaseVersionName").orNull ?: "0.1.0"
        // Offline speech recognition for ebook sync ships native code; phones only.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("production") {
            val storePath = System.getenv("ANDROID_KEYSTORE_FILE")
            if (!storePath.isNullOrBlank()) {
                storeFile = file(storePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("production")
        }
    }
}

dependencies {
    // Offline speech recognition used to align audiobook audio with the imported ebook.
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    testImplementation("junit:junit:4.13.2")
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    testImplementation("junit:junit:4.13.2")
}

val hasStableSigning = listOf(
    System.getenv("ASHEN_KEYSTORE_PATH"),
    System.getenv("ASHEN_KEYSTORE_PASSWORD"),
    System.getenv("ASHEN_KEY_ALIAS"),
    System.getenv("ASHEN_KEY_PASSWORD")
).all { !it.isNullOrBlank() }

android {
    namespace = "com.ashen.ai"
    compileSdk = 35

    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.ashen.ai"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        if (hasStableSigning) {
            create("stable") {
                storeFile = file(System.getenv("ASHEN_KEYSTORE_PATH")!!)
                storePassword = System.getenv("ASHEN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ASHEN_KEY_ALIAS")
                keyPassword = System.getenv("ASHEN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasStableSigning) {
                signingConfig = signingConfigs.getByName("stable")
            }
            // Without signing secrets (for example, on forked PRs), use
            // Android Gradle Plugin's default debug signing configuration.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

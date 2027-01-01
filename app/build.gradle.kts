plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

val stableKeystorePath = System.getenv("ELLA_KEYSTORE_PATH")
val stableKeystorePassword = System.getenv("ELLA_KEYSTORE_PASSWORD")
val stableKeyAlias = System.getenv("ELLA_KEY_ALIAS")
val stableKeyPassword = System.getenv("ELLA_KEY_PASSWORD")

val hasStableSigning = listOf(
    stableKeystorePath, stableKeystorePassword, stableKeyAlias, stableKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "com.ella.ai"
    compileSdk = 35

    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.ella.ai"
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
                storeFile = file(stableKeystorePath!!)
                storePassword = stableKeystorePassword
                keyAlias = stableKeyAlias
                keyPassword = stableKeyPassword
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

    kotlin {
        compilerOptions {
            jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget("17")
        }
    }
}

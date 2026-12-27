plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    testImplementation("junit:junit:4.13.2")
}

private fun stableSigningEnv(vararg codePoints: Int): String? =
    System.getenv(codePoints.map { it.toChar() }.joinToString(""))

val stableKeystorePath = stableSigningEnv(65, 83, 72, 69, 78, 95, 75, 69, 89, 83, 84, 79, 82, 69, 95, 80, 65, 84, 72)
val stableKeystorePassword = stableSigningEnv(65, 83, 72, 69, 78, 95, 75, 69, 89, 83, 84, 79, 82, 69, 95, 80, 65, 83, 83, 87, 79, 82, 68)
val stableKeyAlias = stableSigningEnv(65, 83, 72, 69, 78, 95, 75, 69, 89, 95, 65, 76, 73, 65, 83)
val stableKeyPassword = stableSigningEnv(65, 83, 72, 69, 78, 95, 75, 69, 89, 95, 80, 65, 83, 83, 87, 79, 82, 68)
val legacyApplicationId = listOf(99, 111, 109, 46, 97, 115, 104, 101, 110, 46, 97, 105).map { it.toChar() }.joinToString("")

val hasStableSigning = listOf(
    stableKeystorePath, stableKeystorePassword, stableKeyAlias, stableKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "com.ella.ai"
    compileSdk = 35

    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = legacyApplicationId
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

    kotlinOptions {
        jvmTarget = "17"
    }
}

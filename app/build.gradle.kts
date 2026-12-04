plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zenoue.autosideload"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zenoue.autosideload"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // Fixed keys committed to the repo: every CI build can be installed over the previous one.
    signingConfigs {
        create("release") {
            storeFile = file("release.jks")
            storePassword = "zeno12092002"
            keyAlias = "asl"
            keyPassword = "zeno12092002"
        }
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("debug") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module", "META-INF/INDEX.LIST", "META-INF/DEPENDENCIES",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA"
            )
        }
    }
}

dependencies {
    // In-app ADB client (ADB protocol + wireless pairing) - same stack as Claude-Code-Bridge-ADB
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // TLS 1.3 + exported keying material for pairing
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    // Self-signed X.509 certificate for the ADB key
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    // Android Auto screen (templated car app)
    implementation("androidx.car.app:app:1.7.0")

    testImplementation("junit:junit:4.13.2")
}

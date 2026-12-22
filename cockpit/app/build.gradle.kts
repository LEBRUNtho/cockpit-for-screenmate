import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signature : keystore.properties à la racine de cockpit/ (jamais versionné, voir README). Absent : clé de débogage.
val propsSignature = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "io.github.lebruntho.cockpit"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "io.github.lebruntho.cockpit"
        minSdk = 34
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-beta"
    }

    signingConfigs {
        create("cockpit") {
            if (propsSignature.containsKey("storePassword")) {
                storeFile = rootProject.file(propsSignature.getProperty("storeFile"))
                storePassword = propsSignature.getProperty("storePassword")
                keyAlias = propsSignature.getProperty("keyAlias")
                keyPassword = propsSignature.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false   // l'assistant root est chargé par nom de classe via app_process
            signingConfig = signingConfigs.getByName(if (propsSignature.containsKey("storePassword")) "cockpit" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    lint { checkReleaseBuilds = false; abortOnError = false }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Les tests vérifient les textes français, quelle que soit la langue du Mac ou du PC.
        unitTests.all { it.systemProperty("user.language", "fr") }
    }
}

dependencies {
    // Client ADB pur Kotlin (Apache-2.0) : sert uniquement à lancer l'assistant root via l'adbd local.
    implementation("dev.mobile:dadb:1.2.10")
    testImplementation("junit:junit:4.13.2")
}

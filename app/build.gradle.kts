plugins {
    id("com.android.application")
}

import java.util.Properties

val qazterVersion = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

val stableKeystorePath = System.getenv("QAZTER_KEYSTORE_FILE")
val stableKeystorePassword = System.getenv("QAZTER_KEYSTORE_PASSWORD")
val stableKeyPassword = System.getenv("QAZTER_KEY_PASSWORD") ?: stableKeystorePassword
val stableKeyAlias = System.getenv("QAZTER_KEY_ALIAS") ?: "qazter"
val stableKeystoreType = System.getenv("QAZTER_KEYSTORE_TYPE") ?: "JKS"

android {
    namespace = "kz.qazter"
    compileSdk = 35

    signingConfigs {
        if (!stableKeystorePath.isNullOrBlank()
            && !stableKeystorePassword.isNullOrBlank()) {
            create("qazterStable") {
                storeFile = file(stableKeystorePath)
                storeType = stableKeystoreType
                storePassword = stableKeystorePassword
                keyAlias = stableKeyAlias
                keyPassword = stableKeyPassword
            }
        }
    }

    defaultConfig {
        applicationId = "kz.qazter"
        minSdk = 22
        targetSdk = 34
        versionCode = qazterVersion.getProperty("versionCode").toInt()
        versionName = qazterVersion.getProperty("versionName")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        debug {
            if (!stableKeystorePath.isNullOrBlank()
                && !stableKeystorePassword.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("qazterStable")
            }
        }
        release {
            isMinifyEnabled = false
            if (!stableKeystorePath.isNullOrBlank()
                && !stableKeystorePassword.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("qazterStable")
            }
        }
    }
}

// Keep the approved HTML and logo in the repository root as the source of truth.
// The Android app packages copies only when Gradle builds the APK.
tasks.register<Copy>("prepareQazterAssets") {
    from(rootProject.file("qazterm.html")) {
        into("assets")
        rename { "qazterm.html" }
    }
    from(rootProject.file("qazter_logo.webp")) {
        into("res/drawable-nodpi")
        rename { "qazter_logo.webp" }
    }
    into(layout.projectDirectory.dir("src/main"))
}

tasks.named("preBuild").configure {
    dependsOn("prepareQazterAssets")
}

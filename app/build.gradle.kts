import java.util.Properties

plugins {
    id("com.android.application")
}

val qazterVersion = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

val stableKeystorePath = System.getenv("QAZTER_KEYSTORE_FILE")
val stableKeystorePassword = System.getenv("QAZTER_KEYSTORE_PASSWORD")
val stableKeyPassword = System.getenv("QAZTER_KEY_PASSWORD") ?: stableKeystorePassword
val stableKeyAlias = System.getenv("QAZTER_KEY_ALIAS")
val stableKeystoreType = System.getenv("QAZTER_KEYSTORE_TYPE") ?: "JKS"
val hasStableSigningKey = !stableKeystorePath.isNullOrBlank()
    && !stableKeystorePassword.isNullOrBlank()
    && !stableKeyAlias.isNullOrBlank()

android {
    namespace = "kz.qazter"
    compileSdk = 35

    signingConfigs {
        if (hasStableSigningKey) {
            create("qazterStable") {
                storeFile = file(stableKeystorePath!!)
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
            // Diagnostic build upgrades the real kz.qazter package for device-accurate testing.
            versionNameSuffix = "-diag"
            buildConfigField("boolean", "IS_DIAGNOSTIC_BUILD", "true")
            if (hasStableSigningKey) {
                signingConfig = signingConfigs.getByName("qazterStable")
            }
        }
        release {
            buildConfigField("boolean", "IS_DIAGNOSTIC_BUILD", "false")
            isMinifyEnabled = false
            if (hasStableSigningKey) {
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

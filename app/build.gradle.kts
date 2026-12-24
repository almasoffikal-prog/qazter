plugins {
    id("com.android.application")
}

android {
    namespace = "kz.qazter"
    compileSdk = 35

    defaultConfig {
        applicationId = "kz.qazter"
        minSdk = 26
        targetSdk = 34
    }

    flavorDimensions += "stage"
    productFlavors {
        create("installer") {
            dimension = "stage"
            applicationId = "kz.qazter"
            versionCode = 8
            versionName = "installer-0.1.0"
        }
        create("qazter") {
            dimension = "stage"
            applicationId = "kz.qazter"
            versionCode = 9
            versionName = "0.3.5"
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        create("release") {
            val keyPath = System.getenv("QAZTER_KEYSTORE_PATH")
            if (!keyPath.isNullOrBlank()) {
                storeFile = file(keyPath)
                storePassword = System.getenv("QAZTER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("QAZTER_KEY_ALIAS")
                keyPassword = System.getenv("QAZTER_KEY_PASSWORD")
                storeType = System.getenv("QAZTER_KEYSTORE_TYPE") ?: "JKS"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
}

// Installer is a separate flavor; the existing QazTer sources remain unchanged.
tasks.register<Copy>("prepareQazterAssets") {
    from(rootProject.file("qazterm.html")) {
        into("assets")
        rename { "qazterm.html" }
    }
    from(rootProject.file("логатип qazter.jpg")) {
        into("res/drawable-nodpi")
        rename { "qazter_logo.jpg" }
    }
    into(layout.projectDirectory.dir("src/main"))
}

tasks.named("preBuild").configure {
    dependsOn("prepareQazterAssets")
}

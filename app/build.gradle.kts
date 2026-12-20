plugins {
    id("com.android.application")
}

import java.util.Properties

val qazterVersion = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

android {
    namespace = "kz.qazter"
    compileSdk = 35

    defaultConfig {
        applicationId = "kz.qazter"
        minSdk = 26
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
        release {
            isMinifyEnabled = false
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

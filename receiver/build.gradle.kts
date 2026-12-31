plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "dev.tvremotr.receiver"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "dev.tvremotr.receiver"
        minSdk = 21 // Cheap TV boxes run very old Android versions.
        targetSdk = 36 // See app/build.gradle.kts.
        versionCode = 7
        versionName = "1.4.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":media"))
    implementation(project(":protocol"))
    testImplementation(libs.junit)
}

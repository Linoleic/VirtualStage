plugins {
    alias(libs.plugins.android.application)
}

// Dependency-free probe app for observing real lifecycle/render/network behavior
// while hosted on VirtualStage's VirtualDisplay or during FakeScreen blackout.
android {
    namespace = "com.virtualstage.probe"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.virtualstage.probe"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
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

kotlin {
    jvmToolchain(17)
}

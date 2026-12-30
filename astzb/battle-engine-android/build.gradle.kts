plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.local.stzb.battleengine"
    compileSdk = 35
    // Pin the same Build Tools as :app. Without this the Android Gradle Plugin defaults to
    // 35.0.0, which is not installed, and the build fails with
    // "Failed to find Build Tools revision 35.0.0".
    buildToolsVersion = "35.0.1"

    defaultConfig {
        minSdk = 33
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

}

dependencies {
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.17.0")
}

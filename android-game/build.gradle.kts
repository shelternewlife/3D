plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.devimpact.gamestudio.android"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.devimpact.gamestudio.runner"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(project(":game-core"))
    runtimeOnly("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-arm64-v8a")
    runtimeOnly("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-armeabi-v7a")
    runtimeOnly("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-x86")
    runtimeOnly("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-x86_64")
}

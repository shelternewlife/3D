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
val basisuAndroidNatives by configurations.creating

dependencies {
    implementation(project(":game-core"))
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-arm64-v8a")
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-armeabi-v7a")
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-x86")
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-x86_64")
}

android.sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/basisu-jni"))

tasks.register<Copy>("extractBasisuAndroidNatives") {
    from(basisuAndroidNatives.map { zipTree(it) })
    include("**/*.so")
    eachFile {
        val segments = relativePath.segments
        relativePath = org.gradle.api.file.RelativePath(true, *segments.takeLast(2).toTypedArray())
    }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("generated/basisu-jni"))
}

tasks.named("preBuild").configure {
    dependsOn("extractBasisuAndroidNatives")
}

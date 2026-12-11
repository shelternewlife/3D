plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val releaseSigningStoreFile = providers.gradleProperty("devimpactSigningStoreFile").orNull
val releaseSigningStorePassword = providers.gradleProperty("devimpactSigningStorePassword").orNull
val releaseSigningKeyAlias = providers.gradleProperty("devimpactSigningKeyAlias").orNull
val releaseSigningKeyPassword = providers.gradleProperty("devimpactSigningKeyPassword").orNull
val releaseSigningConfigured = !releaseSigningStoreFile.isNullOrBlank() &&
    !releaseSigningStorePassword.isNullOrBlank() &&
    !releaseSigningKeyAlias.isNullOrBlank() &&
    !releaseSigningKeyPassword.isNullOrBlank()
val releaseVariantRequested = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
if (releaseVariantRequested && !releaseSigningConfigured) {
    error("Release APK/AAB builds must be signed. Configure a .jks keystore and signing credentials in GPlatform Android Signing.")
}

android {
    namespace = "com.devimpact.gamestudio.android"
    buildFeatures { buildConfig = true }
    compileSdk = providers.gradleProperty("devimpactCompileSdk").orElse("35").get().toInt()
    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(releaseSigningStoreFile!!)
                storePassword = releaseSigningStorePassword
                keyAlias = releaseSigningKeyAlias
                keyPassword = releaseSigningKeyPassword
            }
        }
    }
    buildTypes {
        getByName("release") {
            if (releaseSigningConfigured) signingConfig = signingConfigs.getByName("release")
        }
    }
    defaultConfig {
        manifestPlaceholders["devimpactAdMobAppId"] =
            providers.gradleProperty("devimpactAdMobAppId").orElse("").get().ifBlank { "ca-app-pub-3940256099942544~3347511713" }
        buildConfigField("boolean", "ADMOB_ENABLED", providers.gradleProperty("devimpactAdMobEnabled").orElse("false").get())
        buildConfigField("boolean", "ADMOB_TEST_MODE", providers.gradleProperty("devimpactAdMobTestMode").orElse("true").get())
        buildConfigField("String", "ADMOB_BANNER_UNIT_ID", "\"${providers.gradleProperty("devimpactAdMobBannerUnitId").orElse("").get()}\"")
        buildConfigField("boolean", "ADMOB_BANNER_ENABLED", providers.gradleProperty("devimpactAdMobBannerEnabled").orElse("false").get())
        buildConfigField("String", "ADMOB_INTERSTITIAL_UNIT_ID", "\"${providers.gradleProperty("devimpactAdMobInterstitialUnitId").orElse("").get()}\"")
        buildConfigField("boolean", "ADMOB_INTERSTITIAL_ENABLED", providers.gradleProperty("devimpactAdMobInterstitialEnabled").orElse("false").get())
        buildConfigField("String", "ADMOB_REWARDED_UNIT_ID", "\"${providers.gradleProperty("devimpactAdMobRewardedUnitId").orElse("").get()}\"")
        buildConfigField("boolean", "ADMOB_REWARDED_ENABLED", providers.gradleProperty("devimpactAdMobRewardedEnabled").orElse("false").get())
        buildConfigField("String", "ADMOB_REWARDED_INTERSTITIAL_UNIT_ID", "\"${providers.gradleProperty("devimpactAdMobRewardedInterstitialUnitId").orElse("").get()}\"")
        buildConfigField("boolean", "ADMOB_REWARDED_INTERSTITIAL_ENABLED", providers.gradleProperty("devimpactAdMobRewardedInterstitialEnabled").orElse("false").get())
        buildConfigField("String", "ADMOB_NATIVE_UNIT_ID", "\"${providers.gradleProperty("devimpactAdMobNativeUnitId").orElse("").get()}\"")
        buildConfigField("boolean", "ADMOB_NATIVE_ENABLED", providers.gradleProperty("devimpactAdMobNativeEnabled").orElse("false").get())
        buildConfigField("String", "ADMOB_APP_OPEN_UNIT_ID", "\"${providers.gradleProperty("devimpactAdMobAppOpenUnitId").orElse("").get()}\"")
        buildConfigField("boolean", "ADMOB_APP_OPEN_ENABLED", providers.gradleProperty("devimpactAdMobAppOpenEnabled").orElse("false").get())
        applicationId = providers.gradleProperty("devimpactApplicationId").orElse("com.devimpact.generated.game").get()
        minSdk = providers.gradleProperty("devimpactMinSdk").orElse("26").get().toInt()
        targetSdk = providers.gradleProperty("devimpactTargetSdk").orElse("35").get().toInt()
        versionCode = providers.gradleProperty("devimpactVersionCode").orElse("1").get().toInt()
        versionName = providers.gradleProperty("devimpactVersion").orElse("1.0.0").get()
        manifestPlaceholders["devimpactScreenOrientation"] =
            providers.gradleProperty("devimpactScreenOrientation").orElse("portrait").get()
        buildConfigField("String", "DEVIMPACT_INPUT_SCHEME", "\"${providers.gradleProperty("devimpactInputScheme").orElse("touch").get()}\"")
        buildConfigField("float", "DEVIMPACT_INPUT_SENSITIVITY", "${providers.gradleProperty("devimpactInputSensitivity").orElse("1.0").get()}f")
        buildConfigField("boolean", "DEVIMPACT_INPUT_INVERT_Y", providers.gradleProperty("devimpactInputInvertY").orElse("false").get())
        buildConfigField("float", "DEVIMPACT_INPUT_DEAD_ZONE", "${providers.gradleProperty("devimpactInputDeadZone").orElse("0.15").get()}f")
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
    implementation("com.google.android.gms:play-services-ads:25.5.0")
    implementation("com.google.ar:core:1.48.0")
    implementation("com.google.android.ump:user-messaging-platform:4.0.0")
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-arm64-v8a")
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-armeabi-v7a")
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-x86")
    basisuAndroidNatives("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-x86_64")
}

android.sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/basisu-jni"))

tasks.register<Copy>("extractBasisuAndroidNatives") {
    // Each Maven classifier is a distinct Android ABI. Some published jars
    // store the JNI library at the same archive path, so flattening the last
    // two path segments merges different ABIs and triggers duplicate entries.
    // Re-root every native library under the ABI declared by its classifier.
    val abiByClassifier = mapOf(
        "natives-arm64-v8a" to "arm64-v8a",
        "natives-armeabi-v7a" to "armeabi-v7a",
        "natives-x86" to "x86",
        "natives-x86_64" to "x86_64"
    )
    basisuAndroidNatives.resolvedConfiguration.resolvedArtifacts.forEach { artifact ->
        val classifier = artifact.classifier
            ?: error("BasisU Android native artifact is missing its classifier: ${artifact.file.name}")
        val abi = abiByClassifier[classifier]
            ?: error("Unsupported BasisU Android native classifier: $classifier")
        from(zipTree(artifact.file)) {
            include("**/*.so")
            eachFile {
                relativePath = org.gradle.api.file.RelativePath(true, abi, name)
            }
            includeEmptyDirs = false
        }
    }
    into(layout.buildDirectory.dir("generated/basisu-jni"))
}

tasks.named("preBuild").configure {
    dependsOn("extractBasisuAndroidNatives")
}

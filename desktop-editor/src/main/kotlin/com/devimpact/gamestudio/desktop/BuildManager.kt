package com.devimpact.gamestudio.desktop

import java.io.File
import java.time.Instant
import java.util.Properties
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.naming.ldap.Rdn
import javax.security.auth.x500.X500Principal
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

enum class BuildTarget { WINDOWS, ANDROID, LINUX, WEB }

data class BuildConfiguration(
    val target: BuildTarget = BuildTarget.ANDROID,
    val version: String = "1.0.0",
    val versionCode: Int = 1,
    val outputDirectory: String = "build/outputs",
    val applicationId: String = "com.devimpact.generated.game",
    val compileSdk: Int = 35,
    val minSdk: Int = 26,
    val targetSdk: Int = 35,
    val variant: String = "debug",
    val orientation: String = "portrait",
    val inputScheme: String = "touch",
    val inputSensitivity: Double = 1.0,
    val inputInvertY: Boolean = false,
    val inputDeadZone: Double = 0.15,
    val androidEnabled: Boolean = true,
    val windowsEnabled: Boolean = true,
    val linuxEnabled: Boolean = false,
    val webEnabled: Boolean = true
)

data class BuildResult(
    val success: Boolean,
    val message: String,
    val log: String,
    val reportFile: File?
)

data class AndroidSigningProfile(
 val storeFile:String="", val keyAlias:String="release", val validityYears:Int=25,
 val developerName:String="", val organizationalUnit:String="", val organization:String="",
 val city:String="", val state:String="", val countryCode:String=""
)
data class AndroidSigningCredentials(val profile:AndroidSigningProfile,val storePassword:String,val keyPassword:String)

object BuildManager {
    fun locateSourceRoot(): File? {
        val candidates = buildList {
            System.getenv("DEVIMPACT_3D_SOURCE")?.let { add(File(it)) }
            var current: File? = File(System.getProperty("user.dir")).absoluteFile
            repeat(8) {
                current?.let { add(it) }
                current = current?.parentFile
            }
        }
        return candidates.firstOrNull {
            File(it, "settings.gradle.kts").isFile &&
                File(it, "desktop-editor/build.gradle.kts").isFile &&
                File(it, "android-game/build.gradle.kts").isFile
        }?.canonicalFile
    }

    fun loadConfiguration(projectDirectory: File?): BuildConfiguration {
        val file = projectDirectory?.let { File(it, ".devimpact-build.properties") }
        val legacy = if (file != null && file.isFile) Properties().apply { file.inputStream().use(::load) } else Properties()
        val projectSettings = projectDirectory?.let(::readProjectSettings) ?: Properties()
        return BuildConfiguration(
            target = runCatching { BuildTarget.valueOf(legacy.getProperty("target", "ANDROID")) }.getOrDefault(BuildTarget.ANDROID),
            version = projectSettings.getProperty("project.version", legacy.getProperty("version", "0.1.0")),
            versionCode = projectSettings.getProperty("release.versionCode", "1").toIntOrNull()?.coerceAtLeast(1) ?: 1,
            outputDirectory = projectSettings.getProperty("build.outputDirectory", legacy.getProperty("outputDirectory", "build/outputs")),
            applicationId = projectSettings.getProperty("build.applicationId", "com.devimpact.generated.game"),
            compileSdk = projectSettings.getProperty("build.compileSdk", "35").toIntOrNull() ?: 35,
            minSdk = projectSettings.getProperty("build.minSdk", "26").toIntOrNull() ?: 26,
            targetSdk = projectSettings.getProperty("build.targetSdk", "35").toIntOrNull() ?: 35,
            variant = projectSettings.getProperty("build.variant", "debug"),
            orientation = projectSettings.getProperty("platform.orientation", "portrait"),
            inputScheme = projectSettings.getProperty("input.scheme", "touch"),
            inputSensitivity = projectSettings.getProperty("input.sensitivity", "1.0").toDoubleOrNull() ?: 1.0,
            inputInvertY = projectSettings.getProperty("input.invertY", "false").toBoolean(),
            inputDeadZone = projectSettings.getProperty("input.deadZone", "0.15").toDoubleOrNull() ?: 0.15,
            androidEnabled = projectSettings.getProperty("platform.android", "true").toBoolean(),
            windowsEnabled = projectSettings.getProperty("platform.windows", "true").toBoolean(),
            linuxEnabled = projectSettings.getProperty("platform.linux", "false").toBoolean(),
            webEnabled = projectSettings.getProperty("platform.web", "true").toBoolean()
        )
    }

    fun saveConfiguration(projectDirectory: File?, configuration: BuildConfiguration) {
        requireNotNull(projectDirectory) { "Save/open a game project before saving Build Configuration." }
        require(configuration.version.matches(Regex("[0-9]+(\\.[0-9A-Za-z-]+){1,3}"))) { "Build version must use a numeric version format such as 1.2.3." }
        require(configuration.versionCode >= 1) { "Android/iOS build number must be at least 1." }
        if (configuration.target == BuildTarget.ANDROID) {
            require(configuration.applicationId.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\\\.[A-Za-z][A-Za-z0-9_]*)+"))) { "Android application ID is invalid." }
            require(configuration.compileSdk >= 26 && configuration.minSdk >= 21 && configuration.targetSdk >= configuration.minSdk && configuration.compileSdk >= configuration.targetSdk) {
                "SDK values are invalid: require minSdk >= 21, minSdk <= targetSdk <= compileSdk."
            }
            require(configuration.variant in setOf("debug", "release")) { "Build variant must be debug or release." }
            require(configuration.orientation in setOf("portrait", "landscape")) { "Android orientation must be portrait or landscape." }
            require(configuration.inputScheme in setOf("touch", "keyboard", "gamepad")) { "Input scheme must be touch, keyboard or gamepad." }
            require(configuration.inputSensitivity.isFinite() && configuration.inputSensitivity in 0.01..10.0) { "Input sensitivity must be between 0.01 and 10." }
            require(configuration.inputDeadZone.isFinite() && configuration.inputDeadZone in 0.0..0.9) { "Gamepad dead zone must be between 0 and 0.9." }
        }
        require(configuration.androidEnabled || configuration.windowsEnabled || configuration.linuxEnabled || configuration.webEnabled) { "Enable at least one supported platform in Platform Settings." }
        require(configuration.target != BuildTarget.ANDROID || configuration.androidEnabled) { "Android target is disabled in Platform Settings." }
        require(configuration.target != BuildTarget.WINDOWS || configuration.windowsEnabled) { "Windows target is disabled in Platform Settings." }
        require(configuration.target != BuildTarget.LINUX || configuration.linuxEnabled) { "Linux target is disabled in Platform Settings." }
        require(configuration.target != BuildTarget.WEB || configuration.webEnabled) { "Web target is disabled in Platform Settings." }
        require(configuration.outputDirectory.isNotBlank()) { "Build output directory cannot be blank." }
        val projectRoot = projectDirectory.canonicalFile.toPath()
        val outputPath = File(projectDirectory, configuration.outputDirectory).canonicalFile.toPath()
        require(outputPath != projectRoot && outputPath.startsWith(projectRoot)) { "Build output directory must be a subfolder inside the selected project." }
        val file = File(projectDirectory, ".devimpact-build.properties")
        Properties().apply {
            setProperty("target", configuration.target.name)
            setProperty("version", configuration.version)
            setProperty("outputDirectory", configuration.outputDirectory)
        }.store(file.outputStream(), "GPlatform Build Configuration")
        val settingsFile = File(projectDirectory, ".devimpact/settings.properties")
        val settings = readProjectSettings(projectDirectory)
        settings.setProperty("project.version", configuration.version)
        settings.setProperty("release.versionCode", configuration.versionCode.toString())
        settings.setProperty("build.outputDirectory", configuration.outputDirectory)
        settings.setProperty("build.applicationId", configuration.applicationId)
        settings.setProperty("build.compileSdk", configuration.compileSdk.toString())
        settings.setProperty("build.minSdk", configuration.minSdk.toString())
        settings.setProperty("build.targetSdk", configuration.targetSdk.toString())
        settings.setProperty("build.variant", configuration.variant)
        settings.setProperty("platform.orientation", configuration.orientation)
        settings.setProperty("input.scheme", configuration.inputScheme)
        settings.setProperty("input.sensitivity", configuration.inputSensitivity.toString())
        settings.setProperty("input.invertY", configuration.inputInvertY.toString())
        settings.setProperty("input.deadZone", configuration.inputDeadZone.toString())
        settings.setProperty("platform.android", configuration.androidEnabled.toString())
        settings.setProperty("platform.windows", configuration.windowsEnabled.toString())
        settings.setProperty("platform.linux", configuration.linuxEnabled.toString())
        settings.setProperty("platform.web", configuration.webEnabled.toString())
        require(settingsFile.parentFile.exists() || settingsFile.parentFile.mkdirs()) { "Cannot create project settings folder." }
        settings.store(settingsFile.outputStream(), "GPlatform project configuration")
    }

    fun loadSigningProfile(projectDirectory: File?): AndroidSigningProfile {
        if (projectDirectory == null) return AndroidSigningProfile()
        val s = readProjectSettings(projectDirectory)
        return AndroidSigningProfile(s.getProperty("android.signing.storeFile",""),s.getProperty("android.signing.keyAlias","release"),s.getProperty("android.signing.validityYears","25").toIntOrNull() ?: 25,s.getProperty("android.signing.developerName",""),s.getProperty("android.signing.organizationalUnit",""),s.getProperty("android.signing.organization",""),s.getProperty("android.signing.city",""),s.getProperty("android.signing.state",""),s.getProperty("android.signing.countryCode",""))
    }

    fun saveSigningProfile(projectDirectory: File?, profile: AndroidSigningProfile) {
        requireNotNull(projectDirectory) { "Open a game project before configuring Android signing." }
        validateSigningProfile(profile)
        val file=File(projectDirectory,".devimpact/settings.properties")
        val s=readProjectSettings(projectDirectory)
        s.setProperty("android.signing.storeFile",File(profile.storeFile).absoluteFile.canonicalFile.path)
        s.setProperty("android.signing.keyAlias",profile.keyAlias)
        s.setProperty("android.signing.validityYears",profile.validityYears.toString())
        s.setProperty("android.signing.developerName",profile.developerName.trim())
        s.setProperty("android.signing.organizationalUnit",profile.organizationalUnit.trim())
        s.setProperty("android.signing.organization",profile.organization.trim())
        s.setProperty("android.signing.city",profile.city.trim())
        s.setProperty("android.signing.state",profile.state.trim())
        s.setProperty("android.signing.countryCode",profile.countryCode.trim().uppercase())
        require(file.parentFile.exists() || file.parentFile.mkdirs()) { "Cannot create project settings folder." }
        s.store(file.outputStream(),"Project settings; signing passwords are never stored")
    }

    private fun validateSigningProfile(p: AndroidSigningProfile) {
        require(p.storeFile.isNotBlank() && p.storeFile.lowercase().endsWith(".jks")) { "Choose a keystore file ending in .jks." }
        require(p.keyAlias.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "Key alias must contain 1–64 letters, numbers, dots, underscores or hyphens." }
        require(p.validityYears in 25..100) { "Certificate validity must be 25–100 years for long-term Android app signing." }
        require(p.developerName.isNotBlank()) { "Developer / certificate owner name is required." }
        require(p.countryCode.matches(Regex("[A-Za-z]{2}"))) { "Country must be a two-letter ISO country code, such as TN or US." }
    }

    fun createAndroidKeystore(p: AndroidSigningProfile, storePassword: String, keyPassword: String): String {
        validateSigningProfile(p)
        require(storePassword.length >= 6 && keyPassword.length >= 6) { "Both passwords must contain at least 6 characters." }
        val target=File(p.storeFile).absoluteFile.canonicalFile
        require(!target.exists()) { "This keystore already exists. Choose another file; existing signing keys are never overwritten." }
        require(target.parentFile.exists() || target.parentFile.mkdirs()) { "Cannot create keystore directory." }
        val bin=File(System.getProperty("java.home"),"bin")
        val keytool=File(bin,if(System.getProperty("os.name").startsWith("Windows",true)) "keytool.exe" else "keytool")
        val dn=mutableListOf("CN="+Rdn.escapeValue(p.developerName.trim()))
        if(p.organizationalUnit.isNotBlank()) dn += "OU="+Rdn.escapeValue(p.organizationalUnit.trim())
        if(p.organization.isNotBlank()) dn += "O="+Rdn.escapeValue(p.organization.trim())
        if(p.city.isNotBlank()) dn += "L="+Rdn.escapeValue(p.city.trim())
        if(p.state.isNotBlank()) dn += "ST="+Rdn.escapeValue(p.state.trim())
        dn += "C="+p.countryCode.uppercase()
        val command=listOf(if(keytool.isFile) keytool.absolutePath else "keytool","-genkeypair","-v","-keystore",target.absolutePath,"-storetype","JKS","-alias",p.keyAlias,"-keyalg","RSA","-keysize","2048","-validity",(p.validityYears*365).toString(),"-dname",X500Principal(dn.joinToString(", ")).name,"-storepass:env","DEVIMPACT_KEYSTORE_STORE_PASSWORD","-keypass:env","DEVIMPACT_KEYSTORE_KEY_PASSWORD")
        val builder=ProcessBuilder(command).redirectErrorStream(true)
        builder.environment()["DEVIMPACT_KEYSTORE_STORE_PASSWORD"]=storePassword
        builder.environment()["DEVIMPACT_KEYSTORE_KEY_PASSWORD"]=keyPassword
        val process=builder.start()
        val output=process.inputStream.bufferedReader().use { it.readText() }
        val exit=process.waitFor()
        require(exit==0 && target.isFile) { target.delete(); "keytool failed (exit $exit): $output" }
        verifyAndroidKeystore(AndroidSigningCredentials(p,storePassword,keyPassword))
        return target.absolutePath
    }

    private fun verifyAndroidKeystore(c: AndroidSigningCredentials) {
        val f=File(c.profile.storeFile).absoluteFile
        require(f.isFile) { "Signing keystore does not exist: ${f.absolutePath}" }
        val ks=KeyStore.getInstance("JKS")
        f.inputStream().use { ks.load(it,c.storePassword.toCharArray()) }
        require(ks.containsAlias(c.profile.keyAlias) && ks.isKeyEntry(c.profile.keyAlias)) { "Keystore does not contain the configured private-key alias." }
        require(ks.getKey(c.profile.keyAlias,c.keyPassword.toCharArray()) is PrivateKey) { "Incorrect key password or alias is not a private key." }
        val certificate = ks.getCertificate(c.profile.keyAlias) as? X509Certificate
            ?: error("Signing alias does not contain an X.509 certificate.")
        certificate.checkValidity()
    }

    fun execute(
        projectDirectory: File?,
        configuration: BuildConfiguration,
        action: String,
        onOutput: (String) -> Unit = {},
        signingCredentials: AndroidSigningCredentials? = null,
        windowsSigningCredentials: WindowsSigningCredentials? = null
    ): BuildResult {
        if (action == "Build Report") {
            val baseDirectory = projectDirectory ?: File(System.getProperty("user.dir"))
            val reportDirectory = File(baseDirectory, "build-reports")
            val latest = reportDirectory.listFiles()
                ?.filter { it.isFile && it.name.startsWith("build-report-") && it.extension.equals("txt", true) }
                ?.maxByOrNull { it.lastModified() }
            if (latest == null) {
                return BuildResult(false, "No build report exists in ${reportDirectory.absolutePath}. Run a build operation first.", "", null)
            }
            return try {
                BuildResult(true, latest.readText(Charsets.UTF_8), "", latest)
            } catch (e: Exception) {
                BuildResult(false, "Could not read build report '${latest.absolutePath}': ${e.message}", "", latest)
            }
        }
        val root = locateSourceRoot()
            ?: return report(projectDirectory, action, false,
                "GPlatform source not found. Set the legacy DEVIMPACT_3D_SOURCE environment variable to the repository root or launch GPlatform from the repository checkout.")
        if (action != "Clean Build" && !configuration.version.matches(Regex("[0-9]+(\\.[0-9A-Za-z-]+){1,3}"))) {
            return report(projectDirectory, action, false, "Build version must use a numeric version format such as 1.2.3.")
        }
        val target = when (action) {
            "Build for Windows" -> BuildTarget.WINDOWS
            "Build for Android", "Export APK", "Export AAB" -> BuildTarget.ANDROID
            "Build for Linux" -> BuildTarget.LINUX
            "Build for Web" -> BuildTarget.WEB
            else -> configuration.target
        }
        val platformEnabled = when (target) {
            BuildTarget.ANDROID -> configuration.androidEnabled
            BuildTarget.WINDOWS -> configuration.windowsEnabled
            BuildTarget.LINUX -> configuration.linuxEnabled
            BuildTarget.WEB -> configuration.webEnabled
        }
        if (action !in setOf("Clean Build", "Build Report") && !platformEnabled) {
            return report(projectDirectory, action, false, "${target.name} builds are disabled in Platform Settings. Enable this platform before building.")
        }
        val compatibility = when (target) {
            BuildTarget.ANDROID -> PlatformCompatibilityRuntime.assess(RuntimePlatform.ANDROID, configuration.minSdk, 0, 0, System.getProperty("os.name"))
            BuildTarget.WINDOWS -> PlatformCompatibilityRuntime.assess(RuntimePlatform.WINDOWS, 0, Runtime.getRuntime().maxMemory().let { (it / (1024 * 1024)).toInt() }, Runtime.getRuntime().availableProcessors(), System.getProperty("os.name"))
            BuildTarget.LINUX, BuildTarget.WEB -> null
        }
        if (compatibility != null && compatibility.blockers.isNotEmpty() && action !in setOf("Clean Build", "Build Report")) {
            return report(projectDirectory, action, false, compatibility.blockers.joinToString(" ") { it.message })
        }
        if (target == BuildTarget.LINUX && action !in setOf("Clean Build", "Build Report") && !System.getProperty("os.name").startsWith("Linux", true)) {
            return report(
                projectDirectory,
                action,
                false,
                "Linux packaging requires the editor/build process to run on a Linux host. Reopen this project on Linux and run Build for Linux again; no Windows or Android package was substituted."
            )
        }
        if (target == BuildTarget.ANDROID) {
            if (configuration.versionCode < 1) return report(projectDirectory, action, false, "Android versionCode must be at least 1 and must increase for every Play Store update.")
            if (!configuration.applicationId.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) {
                return report(projectDirectory, action, false, "Android application ID is invalid.")
            }
            if (configuration.compileSdk < 26 || configuration.minSdk < 21 || configuration.targetSdk < configuration.minSdk || configuration.compileSdk < configuration.targetSdk) {
                return report(projectDirectory, action, false, "SDK values are invalid: require minSdk >= 21, minSdk <= targetSdk <= compileSdk.")
            }
            if (configuration.variant !in setOf("debug", "release") || configuration.orientation !in setOf("portrait", "landscape")) {
                return report(projectDirectory, action, false, "Build variant or Android orientation is invalid.")
            }
            if (configuration.inputScheme !in setOf("touch", "keyboard", "gamepad") || !configuration.inputSensitivity.isFinite() || configuration.inputSensitivity !in 0.01..10.0 || !configuration.inputDeadZone.isFinite() || configuration.inputDeadZone !in 0.0..0.9) {
                return report(projectDirectory, action, false, "Input settings are invalid. Check scheme, sensitivity (0.01–10) and gamepad dead zone (0–0.9).")
            }
        }
        if (action == "Clean Build") {
            val project = projectDirectory
                ?: return report(null, action, false, "Open a game project before cleaning build outputs.")
            return cleanBuildOutputs(root, project, configuration, onOutput)
        }
        val projectForHistory = projectDirectory
        if (action !in setOf("Build Report", "Clean Build") && projectForHistory != null) {
            runCatching {
                ProjectVersionControl(projectForHistory).createSnapshot("Before ${target.name} ${configuration.version} build")
            }.onFailure { onOutput("Warning: could not create pre-build change snapshot: ${it.message}") }
        }
        if (action == "Rebuild Project") {
            val project = projectDirectory
                ?: return report(null, action, false, "Open a game project before rebuilding it.")
            val cleanResult = cleanBuildOutputs(root, project, configuration, onOutput)
            if (!cleanResult.success) {
                return report(project, action, false, "Rebuild stopped because the clean phase failed: ${cleanResult.message}", cleanResult.log)
            }
            if (target == BuildTarget.WEB) {
                return try {
                    onOutput("Starting Web export after successful clean...")
                    val exported = WebBuildExporter.export(project, configuration.outputDirectory, configuration.version)
                    report(project, action, true,
                        "Rebuild completed. Web app: ${File(exported.directory, "index.html").absolutePath}. Archive: ${exported.archive.absolutePath}. Scenes: ${exported.sceneCount}; assets copied: ${exported.assetCount}.",
                        cleanResult.log + "\nWeb export directory: ${exported.directory.absolutePath}\nZIP archive: ${exported.archive.absolutePath}")
                } catch (e: Exception) {
                    report(project, action, false, "Web rebuild failed after cleaning: ${e.message}", cleanResult.log + "\n" + e.stackTraceToString())
                }
            }
        }
        if (target == BuildTarget.WEB && action in setOf("Build for Web", "Build Game")) {
            val project = projectDirectory
                ?: return report(null, action, false, "Open a game project before exporting Web.")
            return try {
                val exported = WebBuildExporter.export(project, configuration.outputDirectory, configuration.version)
                report(
                    project,
                    action,
                    true,
                    "Web export completed. Browser app: ${File(exported.directory, "index.html").absolutePath}. Archive: ${exported.archive.absolutePath}. Scenes: ${exported.sceneCount}; assets copied: ${exported.assetCount}.",
                    "Output directory: ${exported.directory.absolutePath}\nZIP archive: ${exported.archive.absolutePath}\nActive scene and all scene JSON files copied. Assets folder copied when present."
                )
            } catch (e: Exception) {
                report(project, action, false, "Web export failed: ${e.message}", e.stackTraceToString())
            }
        }
        val requiresWindowsSigning = target == BuildTarget.WINDOWS && action !in setOf("Clean Build", "Build Report")
        if (requiresWindowsSigning && !System.getProperty("os.name").startsWith("Windows", true)) {
            return report(projectDirectory, action, false, "Windows EXE/MSI packaging and Authenticode signing must run on a Windows host with the Windows SDK SignTool installed.")
        }
        if (requiresWindowsSigning) {
            val credentials = windowsSigningCredentials ?: return report(projectDirectory, action, false, "Windows Release signing is required. Configure a Code Signing .pfx/.p12 certificate and password.")
            try { WindowsReleaseSigning.verifyPfx(credentials) } catch (e: Exception) {
                return report(projectDirectory, action, false, "Windows signing certificate validation failed: ${e.message}")
            }
        }
        val androidVariant = if (action == "Export APK" || action == "Export AAB") "release" else configuration.variant
        val requiresReleaseSigning = target == BuildTarget.ANDROID && androidVariant == "release"
        if (requiresReleaseSigning) {
            val project = projectDirectory ?: return report(null, action, false, "Open a game project before creating a release.")
            val lastReleased = ProjectReleaseManager.lastReleasedVersionCode(project, "ANDROID")
            if (configuration.versionCode <= lastReleased) {
                return report(project, action, false, "Android versionCode ${configuration.versionCode} must be greater than the last successful release number $lastReleased. Increase it before publishing an update.")
            }
            val credentials = signingCredentials ?: return report(projectDirectory,action,false,"Release signing is required. Configure a .jks keystore and both passwords.")
            try { verifyAndroidKeystore(credentials) } catch (e: Exception) {
                return report(projectDirectory,action,false,"Release signing validation failed: ${e.message}")
            }
        }
        val tasks = when (action) {
            "Rebuild Project" -> tasksFor(target, androidVariant)
            "Build for Windows" -> tasksFor(BuildTarget.WINDOWS)
            "Build for Android", "Export APK", "Export AAB" -> tasksFor(BuildTarget.ANDROID, androidVariant)
            "Build for Linux" -> tasksFor(BuildTarget.LINUX)
            "Build for Web" -> tasksFor(BuildTarget.WEB)
            "Build Game" -> tasksFor(configuration.target, androidVariant)
            else -> return report(projectDirectory, action, false, "Unknown build operation: $action")
        }
        return try {
            val executable = if (System.getProperty("os.name").startsWith("Windows", true)) {
                if (File(root, "gradlew.bat").isFile) File(root, "gradlew.bat").absolutePath else "gradle"
            } else if (File(root, "gradlew").isFile) File(root, "gradlew").absolutePath else "gradle"
            val log = StringBuilder()
            for (task in tasks) {
                val command = (if (System.getProperty("os.name").startsWith("Windows", true) && executable.endsWith(".bat", true))
                listOf("cmd.exe", "/c", executable) else listOf(executable)) +
                listOf(
                    "-PdevimpactVersion=" + configuration.version,
                    "-PdevimpactVersionCode=" + configuration.versionCode,
                    "-PdevimpactApplicationId=" + configuration.applicationId,
                    "-PdevimpactCompileSdk=" + configuration.compileSdk,
                    "-PdevimpactMinSdk=" + configuration.minSdk,
                    "-PdevimpactTargetSdk=" + configuration.targetSdk,
                    "-PdevimpactScreenOrientation=" + configuration.orientation,
                    "-PdevimpactInputScheme=" + configuration.inputScheme,
                    "-PdevimpactInputSensitivity=" + configuration.inputSensitivity,
                    "-PdevimpactInputInvertY=" + configuration.inputInvertY,
                    "-PdevimpactInputDeadZone=" + configuration.inputDeadZone
                ) + adMobGradleArguments(projectDirectory) + listOf(task)
                onOutput("> " + command.joinToString(" "))
                val processBuilder = ProcessBuilder(command).directory(root).redirectErrorStream(true)
                if (requiresReleaseSigning && signingCredentials != null) {
                    processBuilder.environment()["ORG_GRADLE_PROJECT_devimpactSigningStoreFile"] = File(signingCredentials.profile.storeFile).absolutePath
                    processBuilder.environment()["ORG_GRADLE_PROJECT_devimpactSigningStorePassword"] = signingCredentials.storePassword
                    processBuilder.environment()["ORG_GRADLE_PROJECT_devimpactSigningKeyAlias"] = signingCredentials.profile.keyAlias
                    processBuilder.environment()["ORG_GRADLE_PROJECT_devimpactSigningKeyPassword"] = signingCredentials.keyPassword
                    processBuilder.command().add("--no-daemon")
                }
                val process = processBuilder.start()
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> log.appendLine(line); onOutput(line) }
                }
                val exit = process.waitFor()
                if (exit != 0) return report(projectDirectory, action, false,
                    "Gradle task '$task' failed with exit code $exit.", log.toString())
            }
            if (requiresWindowsSigning && windowsSigningCredentials != null) {
                WindowsReleaseSigning.signAndVerify(collectArtifacts(root, target, androidVariant), windowsSigningCredentials, onOutput)
            }
            val artifacts = collectArtifacts(root, target, androidVariant)
            val staged = if (action == "Clean Build" || artifacts.isEmpty()) emptyList() else stageArtifacts(root, projectDirectory, configuration, artifacts)
            val exported = when (action) {
                "Export APK" -> exportAndroidArtifact(projectDirectory, configuration, "APK", androidVariant)
                "Export AAB" -> exportAndroidArtifact(projectDirectory, configuration, "AAB", "release")
                else -> null
            }
            if (action != "Clean Build" && artifacts.isNotEmpty() && projectDirectory != null) {
                runCatching {
                    ProjectVersionControl(projectDirectory).createSnapshot("After successful ${target.name} ${configuration.version} build")
                }.onFailure { onOutput("Warning: could not create post-build change snapshot: ${it.message}") }
                runCatching {
                    ProjectReleaseManager.recordSuccessfulRelease(
                        projectDirectory,
                        if (target == BuildTarget.ANDROID && requiresReleaseSigning) "ANDROID_RELEASE" else target.name,
                        configuration.version,
                        configuration.versionCode,
                        staged.ifEmpty { artifacts },
                        isRelease = target == BuildTarget.ANDROID && requiresReleaseSigning || target == BuildTarget.WINDOWS
                    )
                }.onFailure { onOutput("Warning: build succeeded but release history could not be written: ${it.message}") }
            }
            if (action != "Clean Build" && artifacts.isEmpty()) {
                report(projectDirectory, action, false, "Gradle tasks completed, but no expected distributable artifact was found.", log.toString())
            } else {
                report(projectDirectory, action, true,
                    if (action == "Clean Build") "Gradle clean completed." else "Build completed. Staged artifacts: ${staged.joinToString { it.absolutePath }}" + (exported?.let { "\nExported: $it" } ?: ""),
                    log.toString() + "\nArtifacts:\n" + staged.joinToString("\n") { it.absolutePath } + (exported?.let { "\nExported: $it" } ?: ""))
            }
        } catch (e: Exception) {
            report(projectDirectory, action, false, "Build execution failed: ${e.message}", e.stackTraceToString())
        }
    }

    private fun adMobGradleArguments(projectDirectory: File?): List<String> {
        val settingsFile = projectDirectory?.let { File(it, ".devimpact/settings.properties") }
        val properties = Properties()
        if (settingsFile?.isFile == true) settingsFile.inputStream().use(properties::load)
        val mapping = mapOf(
            "admob.enabled" to "devimpactAdMobEnabled",
            "admob.testMode" to "devimpactAdMobTestMode",
            "admob.appId" to "devimpactAdMobAppId",
            "admob.banner.enabled" to "devimpactAdMobBannerEnabled",
            "admob.banner.unitId" to "devimpactAdMobBannerUnitId",
            "admob.interstitial.enabled" to "devimpactAdMobInterstitialEnabled",
            "admob.interstitial.unitId" to "devimpactAdMobInterstitialUnitId",
            "admob.rewarded.enabled" to "devimpactAdMobRewardedEnabled",
            "admob.rewarded.unitId" to "devimpactAdMobRewardedUnitId",
            "admob.rewardedInterstitial.enabled" to "devimpactAdMobRewardedInterstitialEnabled",
            "admob.rewardedInterstitial.unitId" to "devimpactAdMobRewardedInterstitialUnitId",
            "admob.native.enabled" to "devimpactAdMobNativeEnabled",
            "admob.native.unitId" to "devimpactAdMobNativeUnitId",
            "admob.appOpen.enabled" to "devimpactAdMobAppOpenEnabled",
            "admob.appOpen.unitId" to "devimpactAdMobAppOpenUnitId"
        )
        return mapping.map { (key, gradleKey) ->
            "-P$gradleKey=" + properties.getProperty(key, when {
                key.endsWith(".enabled") -> "false"
                key == "admob.testMode" -> "true"
                else -> ""
            })
        }
    }

    private fun cleanBuildOutputs(
        root: File,
        project: File,
        configuration: BuildConfiguration,
        onOutput: (String) -> Unit
    ): BuildResult {
        val log = StringBuilder()
        var removedFiles = 0
        var removedDirectories = 0
        fun record(message: String) {
            log.appendLine(message)
            onOutput(message)
        }
        fun deleteGenerated(target: File) {
            if (!target.exists()) return
            require(target.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()) ||
                target.canonicalFile.toPath().startsWith(project.canonicalFile.toPath())) {
                "Refusing to clean a path outside the source or selected project."
            }
            val wasDirectory = target.isDirectory
            val count = if (wasDirectory) target.walkTopDown().count { it.isFile } else 1
            require(target.deleteRecursively()) { "Could not delete generated output: ${target.absolutePath}" }
            if (wasDirectory) removedDirectories++ else removedFiles++
            removedFiles += if (wasDirectory) count else 0
            record("Removed ${target.absolutePath}")
        }
        return try {
            record("Cleaning Gradle build directories...")
            val executable = if (System.getProperty("os.name").startsWith("Windows", true)) {
                if (File(root, "gradlew.bat").isFile) File(root, "gradlew.bat").absolutePath else "gradle"
            } else if (File(root, "gradlew").isFile) File(root, "gradlew").absolutePath else "gradle"
            val command = (if (System.getProperty("os.name").startsWith("Windows", true) && executable.endsWith(".bat", true))
                listOf("cmd.exe", "/c", executable) else listOf(executable)) + listOf("clean")
            record("> " + command.joinToString(" "))
            val process = ProcessBuilder(command).directory(root).redirectErrorStream(true).start()
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { line -> record(line) } }
            val exit = process.waitFor()
            if (exit != 0) return report(project, "Clean Build", false, "Gradle clean failed with exit code $exit. Generated project exports were left untouched.", log.toString())

            val projectOutput = File(project, configuration.outputDirectory.trim().ifBlank { "build/outputs" }).canonicalFile
            val canonicalProject = project.canonicalFile.toPath()
            val canonicalOutput = projectOutput.toPath()
            require(canonicalOutput.startsWith(canonicalProject) && canonicalOutput != canonicalProject) {
                "Configured output directory must be a child of the selected project; refusing to delete the project root or an external path."
            }
            val protectedDirectories = listOf("assets", "scenes", ".devimpact", "specifications")
                .map { File(project, it).canonicalFile.toPath() }
            require(protectedDirectories.none { protected -> canonicalOutput.startsWith(protected) || protected.startsWith(canonicalOutput) }) {
                "Configured output directory overlaps protected project data (assets, scenes, settings or specifications); refusing to clean it."
            }
            val knownOutputDirectories = listOf(File(projectOutput, "web"))
            knownOutputDirectories.forEach(::deleteGenerated)
            if (projectOutput.isDirectory) {
                val generated = projectOutput.listFiles().orEmpty().filter { file ->
                    file.isFile && (file.name.startsWith("web-build-") && file.extension.equals("zip", true) ||
                        file.extension.lowercase() in setOf("apk", "aab", "msi", "exe", "deb", "rpm"))
                }
                generated.forEach(::deleteGenerated)
            }
            record("Gradle clean completed. Generated project build exports removed: ${removedFiles} files, ${removedDirectories} directories.")
            report(project, "Clean Build", true,
                "Clean completed. Gradle module build directories and recognized generated exports in '${configuration.outputDirectory}' were removed. Project scenes, assets, source files, settings and build reports were preserved.",
                log.toString())
        } catch (e: Exception) {
            report(project, "Clean Build", false, "Clean Build failed: ${e.message}", log.toString() + "\\n" + e.stackTraceToString())
        }
    }

    private fun tasksFor(target: BuildTarget, androidVariant: String = "debug"): List<String> = when (target) {
        BuildTarget.WINDOWS -> listOf(":desktop-editor:packageExe", ":desktop-editor:packageMsi", ":desktop-editor:createDistributable")
        BuildTarget.ANDROID -> if (androidVariant == "release") listOf(":android-game:assembleRelease", ":android-game:bundleRelease") else listOf(":android-game:assembleDebug")
        BuildTarget.LINUX -> listOf(":desktop-editor:packageDeb", ":desktop-editor:packageRpm", ":desktop-editor:createDistributable")
        BuildTarget.WEB -> emptyList()
    }

    private fun stageArtifacts(root: File, projectDirectory: File?, configuration: BuildConfiguration, artifacts: List<File>): List<File> {
        val base = projectDirectory ?: root
        val output = File(base, configuration.outputDirectory.trim().ifBlank { "release-artifacts" })
        val canonicalBase = base.canonicalFile.toPath()
        val canonicalOutput = output.canonicalFile.toPath()
        require(canonicalOutput.startsWith(canonicalBase)) { "Output folder must stay inside the selected project." }
        output.mkdirs()
        return artifacts.map { source ->
            val destination = File(output, source.name)
            if (source.canonicalFile != destination.canonicalFile) source.copyTo(destination, overwrite = true)
            destination
        }
    }

    private fun collectArtifacts(root: File, target: BuildTarget, androidVariant: String = "debug"): List<File> {
        val dirs = when (target) {
            BuildTarget.WINDOWS -> listOf("desktop-editor/build/compose/binaries/main/exe", "desktop-editor/build/compose/binaries/main/msi", "desktop-editor/build/compose/binaries/main/app")
            BuildTarget.ANDROID -> if (androidVariant == "release") listOf("android-game/build/outputs/apk/release", "android-game/build/outputs/bundle/release") else listOf("android-game/build/outputs/apk/debug")
            BuildTarget.LINUX -> listOf("desktop-editor/build/compose/binaries/main/deb", "desktop-editor/build/compose/binaries/main/rpm", "desktop-editor/build/compose/binaries/main/app")
            BuildTarget.WEB -> emptyList()
        }
        return dirs.flatMap { relative ->
            File(root, relative).walkTopDown().filter { it.isFile }.toList()
        }
    }

    private fun report(projectDirectory: File?, action: String, success: Boolean, message: String, log: String = ""): BuildResult {
        val timestamp = Instant.now().toString()
        val reportDir = projectDirectory?.let { File(it, "build-reports") }
            ?: File(System.getProperty("user.dir"), "build-reports")
        val reportFile = runCatching {
            reportDir.mkdirs()
            File(reportDir, "build-report-${System.currentTimeMillis()}.txt").apply {
                writeText("GPlatform Build Report\nTime: $timestamp\nAction: $action\nResult: ${if (success) "SUCCESS" else "FAILED"}\n$message\n\n$log", Charsets.UTF_8)
            }
        }.getOrNull()
        return BuildResult(success, message, log, reportFile)
    }

    fun exportAndroidArtifact(projectDirectory: File?, configuration: BuildConfiguration, type: String, variant: String? = null): String {
        val root = locateSourceRoot() ?: error("Build source repository not found.")
        val selectedVariant = variant ?: configuration.variant
        val source = if (type == "APK")
            File(root, "android-game/build/outputs/apk/" + selectedVariant).walkTopDown().firstOrNull { it.isFile && it.extension.equals("apk", true) }
        else File(root, "android-game/build/outputs/bundle/release").walkTopDown().firstOrNull { it.isFile && it.extension.equals("aab", true) }
        require(source?.isFile == true) { "No $type file found. Run Build for Android first." }
        var selectedFile: File? = null
        val showChooser = {
            val chooser = JFileChooser()
            chooser.dialogTitle = "Export $type"
            chooser.dialogType = JFileChooser.SAVE_DIALOG
            chooser.selectedFile = File(projectDirectory ?: root, "${root.name}-${configuration.version}.${type.lowercase()}")
            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) selectedFile = chooser.selectedFile
        }
        if (SwingUtilities.isEventDispatchThread()) showChooser() else SwingUtilities.invokeAndWait { showChooser() }
        val target = selectedFile ?: error("Export cancelled.")
        source.copyTo(target, overwrite = true)
        return target.absolutePath
    }
}

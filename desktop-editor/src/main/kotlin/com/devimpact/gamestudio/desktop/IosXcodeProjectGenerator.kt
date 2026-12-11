package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.*
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.awt.*
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import javax.imageio.ImageIO

data class IosXcodeExportResult(val projectFile: File, val iconFile: File, val copiedFiles: Int, val hasSceneManifest: Boolean)

object IosXcodeProjectGenerator {
    private val bundlePattern = Regex("[A-Za-z][A-Za-z0-9-]*(\\.[A-Za-z][A-Za-z0-9-]*)+")

    fun generate(project: File, output: File, bundleId: String, displayName: String, version: String, orientation: String, iconSource: File?): IosXcodeExportResult {
        require(project.isDirectory) { "Open a valid game project." }
        require(bundlePattern.matches(bundleId)) { "Invalid reverse-DNS bundle identifier." }
        require(displayName.isNotBlank() && displayName.length <= 30 && displayName.none { it == '/' || it == '\\' }) { "Display name must be 1–30 characters." }
        require(version.matches(Regex("[0-9]+(\\.[0-9A-Za-z-]+){1,3}"))) { "Invalid version." }
        require(orientation in setOf("portrait", "landscape", "all")) { "Invalid orientation." }
        val root = project.canonicalFile
        val dest = output.canonicalFile
        require(dest.toPath().startsWith(root.toPath()) && dest != root) { "Xcode output must be inside the selected game project." }
        if (iconSource != null) require(iconSource.isFile && iconSource.extension.lowercase() in setOf("png", "jpg", "jpeg") && ImageIO.read(iconSource) != null) { "App icon must be a readable PNG or JPEG image." }
        val adMobSettings = Properties().apply {
            val settingsFile = File(root, ".devimpact/settings.properties")
            if (settingsFile.isFile) settingsFile.inputStream().use { load(it) }
        }
        val repo = BuildManager.locateSourceRoot() ?: error("GPlatform source repository not found.")
        val runtime = File(repo, "ios-runtime/NativeRuntime/Sources/DevImpactNativeRuntime/DevImpactSceneRuntime.swift")
        val nativePackage = File(repo, "ios-runtime/NativeRuntime")
        val sharedBridge = File(repo, "ios-runtime/src/iosMain/kotlin/com/devimpact/gamestudio/ios/IosSceneBridge.kt")
        val sharedBuild = File(repo, "ios-runtime/build.gradle.kts")
        require(runtime.isFile && File(nativePackage, "Package.swift").isFile) { "Native iOS Swift package is missing." }
        require(sharedBridge.isFile && sharedBuild.isFile) { "The Kotlin Multiplatform iOS framework sources are missing." }
        require(File(repo, "settings.gradle.kts").isFile) { "The GPlatform Gradle settings file is missing." }
        val cleanedName = displayName.replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifBlank { "DevImpactGame" }.take(40)
        val name = if (cleanedName.first().isLetter()) cleanedName else "Game-$cleanedName"
        val appDir = File(dest, name)
        require(!appDir.exists()) { "Generated game folder already exists; choose another output directory to avoid overwriting project files." }
        val projectBundle = File(appDir, "$name.xcodeproj").apply { mkdirs() }
        val src = File(appDir, name).apply { mkdirs() }
        val catalog = File(src, "Assets.xcassets").apply { mkdirs() }
        File(catalog, "Contents.json").writeText("""{"info":{"author":"xcode","version":1}}""", Charsets.UTF_8)
        val iconSet = File(catalog, "AppIcon.appiconset").apply { mkdirs() }
        val resources = File(src, "ProjectAssets").apply { mkdirs() }
        File(src, "App.swift").writeText(appSwift(), Charsets.UTF_8)
        File(src, "ContentView.swift").writeText(contentSwift(), Charsets.UTF_8)
        copyTree(nativePackage, File(appDir, "Packages/DevImpactNativeRuntime"))
        File(src, "Info.plist").writeText(infoPlist(displayName, orientation, version, adMobSettings), Charsets.UTF_8)
        val icon = File(iconSet, "AppIcon-1024.png")
        createIcon(iconSource, displayName, icon)
        createIconSet(iconSet, icon)
        var copied = 0
        listOf("assets" to "Assets", "assets" to "assets", "scenes" to "Scenes", "scenes" to "scenes").forEach { (sourceName, outputName) ->
            val input = File(root, sourceName)
            if (input.isDirectory) copied += copyTree(input, File(resources, outputName))
        }
        val manifest = listOf(File(root, ".devimpact/ios/scene.json"), File(root, "ios/scene.json")).firstOrNull { it.isFile }
        val hasManifest = if (manifest != null) {
            manifest.copyTo(File(resources, "scene.json")); copied++; true
        } else {
            val mainScene = File(root, "scenes/main.scene.json")
            if (mainScene.isFile) {
                File(resources, "scene.json").writeText(exportGameObjectScene(root, mainScene, resources), Charsets.UTF_8)
                copied++; true
            } else false
        }
        File(appDir, "Frameworks").mkdirs()
        val buildNumber = (adMobSettings.getProperty("release.versionCode", "1").toIntOrNull() ?: 1).coerceAtLeast(1)
        File(projectBundle, "project.pbxproj").writeText(pbx(name, bundleId, version, repo.canonicalPath, buildNumber), Charsets.UTF_8)
        val schemeDir = File(projectBundle, "xcshareddata/xcschemes").apply { mkdirs() }
        File(schemeDir, "$name.xcscheme").writeText(sharedScheme(name), Charsets.UTF_8)
        File(appDir, "README-iOS.md").writeText(readme(name, bundleId, orientation, hasManifest, root.absolutePath), Charsets.UTF_8)
        File(appDir, "build-ios.sh").writeText(buildScript(name), Charsets.UTF_8)
        File(appDir, "build-ios.sh").setExecutable(true)
        File(appDir, ".gitignore").writeText("build/\nDerivedData/\n*.xcuserstate\nxcuserdata/\n", Charsets.UTF_8)
        val props = Properties().apply {
            setProperty("bundleIdentifier", bundleId); setProperty("displayName", displayName)
            setProperty("version", version); setProperty("orientation", orientation)
            iconSource?.canonicalPath?.let { setProperty("iconSource", it) }
        }
        val settings = File(root, ".devimpact/ios-export.properties")
        settings.parentFile.mkdirs()
        props.store(settings.outputStream(), "Per-game iOS export settings")
        return IosXcodeExportResult(File(projectBundle, "project.pbxproj"), icon, copied, hasManifest)
    }

    private fun exportGameObjectScene(project: File, sceneFile: File, resourceRoot: File): String {
        val document = GameObjectSceneStore.readDocument(sceneFile)
        GameObjectScene(document) // Validate IDs, parent references and graph integrity before exporting.
        val objects = document.objects
        val ids = objects.map { it.id }.toSet()
        val assets = buildJsonArray {
            objects.forEach { obj ->
                val primitiveType = obj.meshFilter?.primitive ?: obj.mesh?.primitive ?: obj.type
                val primitive = when (primitiveType) {
                    GameObjectType.SPHERE -> "sphere"
                    GameObjectType.PLANE, GameObjectType.TERRAIN -> "plane"
                    GameObjectType.CAPSULE, GameObjectType.CHARACTER -> "capsule"
                    GameObjectType.CYLINDER -> "cylinder"
                    else -> "cube"
                }
                val bounds = when (obj.type) {
                    GameObjectType.TERRAIN -> floatArrayOf(obj.terrain?.width ?: 32f, 0.2f, obj.terrain?.depth ?: 32f)
                    GameObjectType.CHARACTER -> floatArrayOf((obj.character?.radius ?: 0.35f) * 2f, obj.character?.height ?: 1.8f, (obj.character?.radius ?: 0.35f) * 2f)
                    else -> floatArrayOf(1f, 1f, 1f)
                }
                val color = obj.material?.color ?: obj.mesh?.color ?: Float3(0.42f, 0.62f, 0.88f)
                val emissive = obj.material?.emissive ?: Float3()
                add(buildJsonObject {
                    put("id", JsonPrimitive(obj.id))
                    put("primitive", JsonPrimitive(primitive))
                    put("bounds", buildJsonArray { bounds.forEach { add(JsonPrimitive(it)) } })
                    put("material", buildJsonObject {
                        put("baseColor", vecJson(color))
                        put("metallic", JsonPrimitive(obj.material?.metallic ?: 0f))
                        put("roughness", JsonPrimitive(obj.material?.roughness ?: 0.65f))
                        put("emissive", vecJson(emissive))
                    })
                })
            }
        }
        val nodes = buildJsonArray {
            objects.forEach { obj ->
                val renderable = obj.type in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.TERRAIN, GameObjectType.CHARACTER)
                val animator = obj.animator?.takeIf { it.enabled && it.keyframes.size > 1 && it.keyframes.last().timeSeconds > 0f }
                add(buildJsonObject {
                    put("id", JsonPrimitive(obj.id))
                    put("assetId", JsonPrimitive(obj.id))
                    obj.parentId?.takeIf { it in ids }?.let { put("parentId", JsonPrimitive(it)) }
                    put("visible", JsonPrimitive(obj.active && renderable && obj.meshRenderer?.enabled != false && obj.meshFilter?.visible != false))
                    put("transform", buildJsonObject {
                        put("position", vecJson(obj.transform.position))
                        put("rotationDegrees", vecJson(obj.transform.rotationDegrees))
                        put("scale", vecJson(obj.transform.scale))
                    })
                    val collider = obj.collider?.takeIf { it.enabled }
                    if (collider != null) {
                        val body = obj.rigidBody
                        put("physics", buildJsonObject {
                            put("type", JsonPrimitive(if (body == null) "static" else if (body.isKinematic) "kinematic" else "dynamic"))
                            put("shape", JsonPrimitive(collider.shape.name.lowercase()))
                            put("mass", JsonPrimitive(body?.mass ?: 1f))
                            put("restitution", JsonPrimitive(body?.restitution ?: 0.1f))
                            put("friction", JsonPrimitive(0.5f))
                            put("linearDamping", JsonPrimitive(body?.linearDamping ?: 0.05f))
                            put("velocity", vecJson(body?.linearVelocity ?: Float3()))
                            put("radius", JsonPrimitive(collider.radius))
                            put("height", JsonPrimitive(collider.height))
                            put("usesGravity", JsonPrimitive(body?.useGravity ?: false))
                            put("trigger", JsonPrimitive(collider.isTrigger))
                        })
                    }
                    if (animator != null) {
                        put("animation", buildJsonObject {
                            put("duration", JsonPrimitive(animator.keyframes.last().timeSeconds))
                            put("loop", JsonPrimitive(animator.loop))
                            put("playOnLoad", JsonPrimitive(animator.playing))
                            put("speed", JsonPrimitive(animator.speed))
                            put("keyframes", buildJsonArray {
                                animator.keyframes.forEach { frame ->
                                    add(buildJsonObject {
                                        put("time", JsonPrimitive(frame.timeSeconds))
                                        put("position", vecJson(frame.position))
                                        put("rotationDegrees", vecJson(frame.rotationDegrees))
                                        put("scale", vecJson(frame.scale))
                                    })
                                }
                            })
                        })
                    }
                })
            }
        }
        val audio = buildJsonArray {
            objects.forEach { obj ->
                val cue = obj.audioSource?.takeIf { it.enabled && it.filePath.isNotBlank() } ?: return@forEach
                val audioFile = File(project, cue.filePath).canonicalFile
                require(audioFile.toPath().startsWith(project.canonicalFile.toPath()) && audioFile.isFile) {
                    "Audio source for " + obj.name + " is missing or outside the game project: " + cue.filePath
                }
                val relative = project.canonicalFile.toPath().relativize(audioFile.toPath()).toString().replace(File.separatorChar, '/')
                val copiedAudio = File(resourceRoot, relative)
                if (!copiedAudio.isFile) {
                    copiedAudio.parentFile.mkdirs()
                    audioFile.copyTo(copiedAudio, overwrite = true)
                }
                add(buildJsonObject {
                    put("id", JsonPrimitive("audio-" + obj.id))
                    put("file", JsonPrimitive(relative))
                    put("gain", JsonPrimitive(cue.volume))
                    put("loop", JsonPrimitive(cue.loop))
                    put("positional", JsonPrimitive(true))
                    put("nodeId", JsonPrimitive(obj.id))
                    put("playOnStart", JsonPrimitive(cue.playOnStart))
                })
            }
        }
        return buildJsonObject {
            put("gravity", buildJsonArray { add(JsonPrimitive(0f)); add(JsonPrimitive(-9.81f)); add(JsonPrimitive(0f)) })
            put("assets", assets)
            put("nodes", nodes)
            put("audio", audio)
        }.toString()
    }

    private fun vecJson(value: Float3) = buildJsonArray {
        add(JsonPrimitive(value.x)); add(JsonPrimitive(value.y)); add(JsonPrimitive(value.z))
    }

    fun loadSettings(project: File?): Properties {
        val file = project?.let { File(it, ".devimpact/ios-export.properties") }
        return Properties().apply { if (file?.isFile == true) file.inputStream().use(::load) }
    }

    private fun copyTree(from: File, to: File): Int {
        var count = 0
        Files.walk(from.toPath()).use { paths ->
            paths.forEach { path ->
                if (Files.isSymbolicLink(path)) return@forEach
                val target = to.toPath().resolve(from.toPath().relativize(path))
                if (Files.isDirectory(path)) Files.createDirectories(target)
                else { Files.createDirectories(target.parent); Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING); count++ }
            }
        }
        return count
    }

    private fun createIcon(source: File?, title: String, out: File) {
        val image = BufferedImage(1024, 1024, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        if (source != null) {
            val input = ImageIO.read(source); val side = minOf(input.width, input.height)
            g.drawImage(input.getSubimage((input.width-side)/2, (input.height-side)/2, side, side), 0, 0, 1024, 1024, null)
        } else {
            g.paint = GradientPaint(0f, 0f, Color(17,36,75), 1024f, 1024f, Color(26,145,170))
            g.fillRect(0,0,1024,1024)
            val initials = title.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercaseChar().toString() }.ifBlank { "G" }
            g.color = Color.WHITE; g.font = Font("SansSerif", Font.BOLD, 390)
            val fm = g.fontMetrics
            g.drawString(initials, (1024-fm.stringWidth(initials))/2, (1024-fm.height)/2+fm.ascent)
        }
        g.dispose()
        require(ImageIO.write(image, "png", out)) { "Could not generate app icon." }
    }

    private fun createIconSet(dir: File, master: File) {
        val rows = mutableListOf<String>()
        fun add(idiom: String, size: String, scale: String) {
            val px = (size.substringBefore('x').toDouble() * scale.dropLast(1).toInt()).toInt()
            val filename = "AppIcon-$px.png"
            if (!File(dir, filename).exists()) {
                val resized = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB)
                val g = resized.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                g.drawImage(ImageIO.read(master), 0, 0, px, px, null); g.dispose()
                ImageIO.write(resized, "png", File(dir, filename))
            }
            rows += """{"idiom":"$idiom","size":"$size","scale":"$scale","filename":"$filename"}"""
        }
        listOf(
            Triple("iphone","20x20",listOf("2x","3x")), Triple("iphone","29x29",listOf("2x","3x")),
            Triple("iphone","40x40",listOf("2x","3x")), Triple("iphone","60x60",listOf("2x","3x")),
            Triple("ipad","20x20",listOf("1x","2x")), Triple("ipad","29x29",listOf("1x","2x")),
            Triple("ipad","40x40",listOf("1x","2x")), Triple("ipad","76x76",listOf("1x","2x")),
            Triple("ipad","83.5x83.5",listOf("2x"))
        ).forEach { (idiom,size,scales) -> scales.forEach { add(idiom,size,it) } }
        rows += """{"idiom":"ios-marketing","size":"1024x1024","scale":"1x","filename":"AppIcon-1024.png"}"""
        File(dir,"Contents.json").writeText("{\"images\":[\n"+rows.joinToString(",\n") { "  $it" }+"\n],\"info\":{\"author\":\"xcode\",\"version\":1}}\n",Charsets.UTF_8)
    }

    private fun appSwift() = """
import SwiftUI
@main struct GameApp: App {
    var body: some Scene { WindowGroup { GameRootView().preferredColorScheme(.dark) } }
}
""".trimIndent()

    private fun contentSwift() = """
import SwiftUI
import SceneKit
import DevImpactNativeRuntime
import DevImpactSharedEngine
struct GameRootView: View {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var ads = DevImpactAdsManager.shared
    @State private var runtime: DevImpactSceneRuntime?
    @State private var score = 0
    @State private var coins = 0
    @State private var speed: Float = 0
    @State private var gameOver = false
    @State private var rewardCount = 0
    var body: some View {
        ZStack(alignment: .top) {
            NativeGameView(runtime: ${'.ignoresSafeArea()
            VStack(spacing: 10) {
                HStack(spacing: 18) {
                    Label("Score: \(score)", systemImage: "star.fill")
                    Label("Coins: \(coins)", systemImage: "circle.fill")
                    Label(String(format: "Speed: %.1f", speed), systemImage: "speedometer")
                    if gameOver { Text("GAME OVER").bold().foregroundColor(.red) }
                }
                .font(.caption.bold()).padding(12).background(.ultraThinMaterial, in: Capsule())
                Spacer()
                if ads.rewardedEnabled && ads.isReady {
                    Button("Watch ad for reward (+1)") { ads.showRewarded { rewardCount += 1 } }.buttonStyle(.borderedProminent)
                }
                if ads.rewardedInterstitialEnabled && ads.isReady {
                    Button("Watch rewarded interstitial") { ads.showRewardedInterstitial { rewardCount += 1 } }.buttonStyle(.bordered)
                }
                if ads.privacyOptionsRequired {
                    Button("Privacy options") { Task { await ads.showPrivacyOptions() } }.buttonStyle(.bordered)
                }
                if ads.nativeEnabled, let nativeAd = ads.nativeAd {
                    DevImpactNativeAdCard(nativeAd: nativeAd).frame(maxWidth: 520).frame(height: 280)
                }
                if ads.bannerEnabled && ads.isReady {
                    DevImpactBannerView(adUnitID: ads.bannerUnitID).frame(height: 60)
                }
                if rewardCount > 0 { Text("Ad rewards earned: \(rewardCount)").font(.caption2) }
            }.padding(.top, 12).padding(.bottom, 4)
        }
        .task { ads.start() }
        .onChange(of: scenePhase) { phase in
            runtime?.setApplicationActive(phase == .active)
            if phase == .active { ads.showAppOpenIfAvailable() }
        }
        .onChange(of: gameOver) { ended in if ended { ads.showInterstitial() } }
    }
}
struct NativeGameView: UIViewRepresentable {
    @Binding var runtime: DevImpactSceneRuntime?
    @Binding var score: Int
    @Binding var coins: Int
    @Binding var speed: Float
    @Binding var gameOver: Bool
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIView(context: Context) -> SCNView {
        let coordinator = context.coordinator
        let nativeRuntime = coordinator.runtime
        runtime = nativeRuntime
        let view = nativeRuntime.view
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        if let manifest = Bundle.main.url(forResource: "scene", withExtension: "json", subdirectory: "ProjectAssets") {
            do { try nativeRuntime.loadManifest(at: manifest) }
            catch { nativeRuntime.onRuntimeError?(error.localizedDescription) }
        }
        nativeRuntime.onAction = { [weak coordinator] action in
            guard let coordinator else { return }
            coordinator.session.applyAction(action: action)
        }
        nativeRuntime.onEngineHUDUpdate = { newScore, newCoins, newSpeed, isGameOver in
            DispatchQueue.main.async {
                score = newScore
                coins = newCoins
                speed = newSpeed
                gameOver = isGameOver
            }
        }
        nativeRuntime.startEngineLoop { deltaSeconds in
            coordinator.session.updateSnapshotJson(deltaSeconds: deltaSeconds)
        }
        nativeRuntime.setApplicationActive(true)
        return view
    }
    func updateUIView(_ uiView: SCNView, context: Context) {}
    static func dismantleUIView(_ uiView: SCNView, coordinator: Coordinator) {
        coordinator.runtime.stopEngineLoop()
        coordinator.runtime.dispose()
    }
    final class Coordinator {
        let runtime = DevImpactSceneRuntime()
        let session = IosGameSession()
    }
}
""".trimIndent()

    private fun infoPlist(title: String, orientation: String, version: String, adMob: Properties): String {
        val adsEnabled = adMob.getProperty("admob.ios.enabled", "false").toBoolean()
        val testMode = adMob.getProperty("admob.testMode", "true").toBoolean()
        val appId = adMob.getProperty("admob.ios.appId", "").trim().ifBlank { "ca-app-pub-3940256099942544~1458002511" }
        fun enabled(key: String) = adMob.getProperty("admob.ios.$key.enabled", "false").toBoolean()
        fun unit(key: String, testId: String): String = if (testMode) testId else adMob.getProperty("admob.ios.$key.unitId", "").trim()
        val adsPlist = """
<key>GADApplicationIdentifier</key><string>${xml(if (adsEnabled && !testMode) appId else "ca-app-pub-3940256099942544~1458002511")}</string>
<key>DevImpactAdMobEnabled</key><${if (adsEnabled) "true" else "false"}/>
<key>DevImpactAdMobTestMode</key><${if (testMode) "true" else "false"}/>
<key>DevImpactAdMobBannerEnabled</key><${if (enabled("banner")) "true" else "false"}/>
<key>DevImpactAdMobBannerUnitId</key><string>${xml(unit("banner", "ca-app-pub-3940256099942544/2435281174"))}</string>
<key>DevImpactAdMobInterstitialEnabled</key><${if (enabled("interstitial")) "true" else "false"}/>
<key>DevImpactAdMobInterstitialUnitId</key><string>${xml(unit("interstitial", "ca-app-pub-3940256099942544/4411468910"))}</string>
<key>DevImpactAdMobRewardedEnabled</key><${if (enabled("rewarded")) "true" else "false"}/>
<key>DevImpactAdMobRewardedUnitId</key><string>${xml(unit("rewarded", "ca-app-pub-3940256099942544/1712485313"))}</string>
<key>DevImpactAdMobRewardedInterstitialEnabled</key><${if (enabled("rewardedInterstitial")) "true" else "false"}/>
<key>DevImpactAdMobRewardedInterstitialUnitId</key><string>${xml(unit("rewardedInterstitial", "ca-app-pub-3940256099942544/6978759866"))}</string>
<key>DevImpactAdMobAppOpenEnabled</key><${if (enabled("appOpen")) "true" else "false"}/>
<key>DevImpactAdMobAppOpenUnitId</key><string>${xml(unit("appOpen", "ca-app-pub-3940256099942544/5575463023"))}</string>
<key>DevImpactAdMobNativeEnabled</key><${if (enabled("native")) "true" else "false"}/>
<key>DevImpactAdMobNativeUnitId</key><string>${xml(unit("native", "ca-app-pub-3940256099942544/3986624511"))}</string>
<key>SKAdNetworkItems</key><array><dict><key>SKAdNetworkIdentifier</key><string>cstr6suwn9.skadnetwork</string></dict></array>
""".trimIndent()
        val phone = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        val pad = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationPortraitUpsideDown</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleDisplayName</key><string>${xml(title)}</string>
<key>CFBundleExecutable</key><string>$(EXECUTABLE_NAME)</string>
<key>CFBundleIdentifier</key><string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>CFBundleName</key><string>$(PRODUCT_NAME)</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>1</string>
$adsPlist
<key>LSRequiresIPhoneOS</key><true/>
<key>MinimumOSVersion</key><string>15.0</string>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
<key>UILaunchScreen</key><dict/>
<key>UIApplicationSupportsIndirectInputEvents</key><true/>
<key>UISupportedInterfaceOrientations</key><array>$phone</array>
<key>UISupportedInterfaceOrientations~ipad</key><array>$pad</array>
<key>UIRequiresFullScreen</key><false/>
</dict></plist>
"""
    }
    private fun xml(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")

    private fun pbx(name: String, bundle: String, version: String, sourceRoot: String, buildNumber: Int): String {
        val ids = (1..50).associateWith { "%024X".format(it) }
        fun id(n: Int) = ids.getValue(n)
        val refs = listOf(10 to "App.swift",11 to "ContentView.swift",13 to "Info.plist",14 to "Assets.xcassets",15 to "ProjectAssets",18 to "DevImpactSharedEngine.framework").joinToString("\n") { (n,p) ->
            val type = when(p) { "Info.plist" -> "text.plist.xml"; "Assets.xcassets" -> "folder.assetcatalog"; "ProjectAssets" -> "folder"; "DevImpactSharedEngine.framework" -> "wrapper.framework"; else -> "sourcecode.swift" }
            val path = if (n == 18) "Frameworks/$p" else p
            "${id(n)} = {isa = PBXFileReference; lastKnownFileType = $type; path = $path; sourceTree = \"<group>\"; };"
        }
        val frameworkBuildScript = """
set -euo pipefail
ROOT="${'$'}DEVIMPACT_SOURCE_ROOT"
if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle is required to build the DevImpactSharedEngine KMP framework." >&2
  exit 1
fi
case "${'$'}PLATFORM_NAME" in
  iphonesimulator)
    if [[ " ${'$'}ARCHS " == *" arm64 "* ]]; then TARGET=iosSimulatorArm64; else TARGET=iosX64; fi
    ;;
  iphoneos) TARGET=iosArm64 ;;
  *) echo "Unsupported Apple platform: ${'$'}PLATFORM_NAME" >&2; exit 1 ;;
esac
case "${'$'}CONFIGURATION" in Debug) GRADLE_CONFIGURATION=debug ;; Release) GRADLE_CONFIGURATION=release ;; *) echo "Unsupported configuration: ${'$'}CONFIGURATION" >&2; exit 1 ;; esac
(cd "${'$'}ROOT" && gradle ":ios-runtime:link${'$'}{CONFIGURATION}Framework${'$'}TARGET")
SOURCE_FRAMEWORK="${'$'}ROOT/ios-runtime/build/bin/${'$'}TARGET/${'$'}{GRADLE_CONFIGURATION}Framework/DevImpactSharedEngine.framework"
DEST_FRAMEWORK="${'$'}SRCROOT/Frameworks/DevImpactSharedEngine.framework"
if [[ ! -d "${'$'}SOURCE_FRAMEWORK" ]]; then echo "KMP framework output not found: ${'$'}SOURCE_FRAMEWORK" >&2; exit 1; fi
rm -rf "${'$'}DEST_FRAMEWORK"
mkdir -p "$(dirname "${'$'}DEST_FRAMEWORK")"
ditto "${'$'}SOURCE_FRAMEWORK" "${'$'}DEST_FRAMEWORK"
echo "Linked KMP framework for ${'$'}TARGET (${'$'}CONFIGURATION)."
""".trimIndent()
        return """
// !$*UTF8*$!
{ archiveVersion = 1; classes = {}; objectVersion = 56; objects = {
$refs
${id(20)} = {isa = PBXBuildFile; fileRef = ${id(10)}; };
${id(21)} = {isa = PBXBuildFile; fileRef = ${id(11)}; };
${id(23)} = {isa = PBXBuildFile; fileRef = ${id(14)}; };
${id(24)} = {isa = PBXBuildFile; fileRef = ${id(15)}; };
${id(25)} = {isa = PBXBuildFile; fileRef = ${id(18)}; };
${id(26)} = {isa = PBXBuildFile; productRef = ${id(43)}; };
${id(1)} = {isa = PBXGroup; children = (${id(2)},${id(3)},${id(16)},${id(18)},); sourceTree = "<group>"; };
${id(2)} = {isa = PBXGroup; children = (${id(10)},${id(11)},); name = Sources; path = $name; sourceTree = "<group>"; };
${id(3)} = {isa = PBXGroup; children = (${id(13)},${id(14)},${id(15)},); name = Resources; path = $name; sourceTree = "<group>"; };
${id(16)} = {isa = PBXGroup; children = (${id(17)},); name = Products; sourceTree = "<group>"; };
${id(17)} = {isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = $name.app; sourceTree = BUILT_PRODUCTS_DIR; };
${id(30)} = {isa = PBXNativeTarget; buildConfigurationList = ${id(38)}; buildPhases = (${id(41)},${id(31)},${id(32)},${id(33)},); buildRules = (); dependencies = (); name = $name; packageProductDependencies = (${id(43)},); productName = $name; productReference = ${id(17)}; productType = "com.apple.product-type.application"; };
${id(31)} = {isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = (${id(20)},${id(21)},); runOnlyForDeploymentPostprocessing = 0; };
${id(32)} = {isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = (${id(23)},${id(24)},); runOnlyForDeploymentPostprocessing = 0; };
${id(33)} = {isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (${id(25)},${id(26)},); runOnlyForDeploymentPostprocessing = 0; };
${id(41)} = {isa = PBXShellScriptBuildPhase; buildActionMask = 2147483647; files = (); inputPaths = (); name = "Build and link KMP framework"; outputPaths = ("$(SRCROOT)/Frameworks/DevImpactSharedEngine.framework"); runOnlyForDeploymentPostprocessing = 0; shellPath = /bin/bash; shellScript = ${pbxString(frameworkBuildScript)}; };
${id(42)} = {isa = XCLocalSwiftPackageReference; relativePath = Packages/DevImpactNativeRuntime; };
${id(43)} = {isa = XCSwiftPackageProductDependency; package = ${id(42)}; productName = DevImpactNativeRuntime; };
${id(34)} = {isa = PBXProject; attributes = {BuildIndependentTargetsInParallel = 1; LastUpgradeCheck = 1600; TargetAttributes = {${id(30)} = {CreatedOnToolsVersion = 16.0; }; }; }; buildConfigurationList = ${id(39)}; compatibilityVersion = "Xcode 14.0"; developmentRegion = en; hasScannedForEncodings = 0; knownRegions = (en,Base,); mainGroup = ${id(1)}; packageReferences = (${id(42)},); productRefGroup = ${id(16)}; targets = (${id(30)},); };
${id(35)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Debug; };
${id(36)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Release; };
${id(37)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = $buildNumber; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Debug; };
${id(40)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = 1; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Release; };
${id(38)} = {isa = XCConfigurationList; buildConfigurations = (${id(37)},${id(40)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
${id(39)} = {isa = XCConfigurationList; buildConfigurations = (${id(35)},${id(36)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
}; rootObject = ${id(34)}; }
""".trimIndent()+"\n"
    }

    private fun pbxString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun sharedScheme(name: String) = """<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
 <BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries>
  <BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES"><BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="00000000000000000000001E" BuildableName="$name.app" BlueprintName="$name" ReferencedContainer="container:$name.xcodeproj"/></BuildActionEntry>
 </BuildActionEntries></BuildAction>
 <TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" shouldUseLaunchSchemeArgsEnv="YES"/>
 <LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" debugServiceExtension="internal" allowLocationSimulation="YES"/>
 <ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"/>
 <AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>
"""
    private fun buildScript(name: String) = """#!/bin/sh
set -eu
cd "$(dirname "$0")"
MODE="${'$'}{1:-simulator}"
case "${'$'}MODE" in
  simulator)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath build/DerivedData CODE_SIGNING_ALLOWED=NO build
    ;;
  device)
    echo "Configure a valid Apple Team, signing identity and provisioning profile in Xcode before a signed device build." >&2
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData build
    ;;
  archive)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData -archivePath "build/$name.xcarchive" archive
    ;;
  *)
    echo "Usage: ./build-ios.sh [simulator|device|archive]" >&2
    exit 2
    ;;
esac
"""
    private fun readme(name: String, bundle: String, orientation: String, hasManifest: Boolean, sourceRoot: String): String {
        val sceneStatus = if (hasManifest) "The main GameObject scene or explicit iOS manifest is converted/copied and loaded. Primitive geometry, hierarchy, transforms, PBR base materials, rigid-body settings, transform keyframes, and audio cues are mapped to the native runtime. Custom scripts, skeletal skinning, cloth, particles, advanced constraints, and complete game-specific input logic still require native/shared adapters." else "No native manifest or scenes/main.scene.json was found. The host starts with an empty default SceneKit scene. Add a scene through the editor and regenerate to include it."
        return """
# $name — iPhone and iPad Xcode project

Bundle identifier: $bundle
Supported devices: iPhone and iPad (TARGETED_DEVICE_FAMILY = 1,2)
Orientation: $orientation
Minimum deployment: iOS 15+
Rendering and physics: SceneKit. Audio: SceneKit and AVFoundation.

Open $name.xcodeproj in Xcode on macOS. Choose an iPhone or iPad simulator and Build. Device signing requires selecting your Apple Development Team in Signing & Capabilities. This generator does not create Apple certificates or provisioning profiles.

This generated host includes the local DevImpactNativeRuntime Swift Package and links the Kotlin Multiplatform DevImpactSharedEngine static framework. Xcode resolves the local package from Packages/DevImpactNativeRuntime. A pre-build phase invokes the Gradle KMP link task for the selected simulator/device architecture, copies the resulting framework into Frameworks, and links it to the app target. Swift imports both modules, creates IosGameSession, forwards touch actions into the shared engine, advances it on SceneKit render frames, and displays score/coins/speed/game-over values from the shared snapshot.

The generated project uses the source repository at: $sourceRoot. Keep that repository available at this path when building, and install Gradle plus Xcode command-line tools on macOS. The KMP framework is rebuilt for the active SDK/configuration; no prebuilt or placeholder framework is committed. $sceneStatus
Run ./build-ios.sh on macOS with Xcode command-line tools installed.
""".trimIndent()+"\n"
    }
}
}runtime, score: ${'.ignoresSafeArea()
            VStack(spacing: 10) {
                HStack(spacing: 18) {
                    Label("Score: \(score)", systemImage: "star.fill")
                    Label("Coins: \(coins)", systemImage: "circle.fill")
                    Label(String(format: "Speed: %.1f", speed), systemImage: "speedometer")
                    if gameOver { Text("GAME OVER").bold().foregroundColor(.red) }
                }
                .font(.caption.bold()).padding(12).background(.ultraThinMaterial, in: Capsule())
                Spacer()
                if ads.rewardedEnabled && ads.isReady {
                    Button("Watch ad for reward (+1)") { ads.showRewarded { rewardCount += 1 } }.buttonStyle(.borderedProminent)
                }
                if ads.rewardedInterstitialEnabled && ads.isReady {
                    Button("Watch rewarded interstitial") { ads.showRewardedInterstitial { rewardCount += 1 } }.buttonStyle(.bordered)
                }
                if ads.privacyOptionsRequired {
                    Button("Privacy options") { Task { await ads.showPrivacyOptions() } }.buttonStyle(.bordered)
                }
                if ads.nativeEnabled, let nativeAd = ads.nativeAd {
                    DevImpactNativeAdCard(nativeAd: nativeAd).frame(maxWidth: 520).frame(height: 280)
                }
                if ads.bannerEnabled && ads.isReady {
                    DevImpactBannerView(adUnitID: ads.bannerUnitID).frame(height: 60)
                }
                if rewardCount > 0 { Text("Ad rewards earned: \(rewardCount)").font(.caption2) }
            }.padding(.top, 12).padding(.bottom, 4)
        }
        .task { ads.start() }
        .onChange(of: scenePhase) { phase in
            runtime?.setApplicationActive(phase == .active)
            if phase == .active { ads.showAppOpenIfAvailable() }
        }
        .onChange(of: gameOver) { ended in if ended { ads.showInterstitial() } }
    }
}
struct NativeGameView: UIViewRepresentable {
    @Binding var runtime: DevImpactSceneRuntime?
    @Binding var score: Int
    @Binding var coins: Int
    @Binding var speed: Float
    @Binding var gameOver: Bool
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIView(context: Context) -> SCNView {
        let coordinator = context.coordinator
        let nativeRuntime = coordinator.runtime
        runtime = nativeRuntime
        let view = nativeRuntime.view
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        if let manifest = Bundle.main.url(forResource: "scene", withExtension: "json", subdirectory: "ProjectAssets") {
            do { try nativeRuntime.loadManifest(at: manifest) }
            catch { nativeRuntime.onRuntimeError?(error.localizedDescription) }
        }
        nativeRuntime.onAction = { [weak coordinator] action in
            guard let coordinator else { return }
            coordinator.session.applyAction(action: action)
        }
        nativeRuntime.onEngineHUDUpdate = { newScore, newCoins, newSpeed, isGameOver in
            DispatchQueue.main.async {
                score = newScore
                coins = newCoins
                speed = newSpeed
                gameOver = isGameOver
            }
        }
        nativeRuntime.startEngineLoop { deltaSeconds in
            coordinator.session.updateSnapshotJson(deltaSeconds: deltaSeconds)
        }
        nativeRuntime.setApplicationActive(true)
        return view
    }
    func updateUIView(_ uiView: SCNView, context: Context) {}
    static func dismantleUIView(_ uiView: SCNView, coordinator: Coordinator) {
        coordinator.runtime.stopEngineLoop()
        coordinator.runtime.dispose()
    }
    final class Coordinator {
        let runtime = DevImpactSceneRuntime()
        let session = IosGameSession()
    }
}
""".trimIndent()

    private fun infoPlist(title: String, orientation: String, version: String, adMob: Properties): String {
        val adsEnabled = adMob.getProperty("admob.ios.enabled", "false").toBoolean()
        val testMode = adMob.getProperty("admob.testMode", "true").toBoolean()
        val appId = adMob.getProperty("admob.ios.appId", "").trim().ifBlank { "ca-app-pub-3940256099942544~1458002511" }
        fun enabled(key: String) = adMob.getProperty("admob.ios.$key.enabled", "false").toBoolean()
        fun unit(key: String, testId: String): String = if (testMode) testId else adMob.getProperty("admob.ios.$key.unitId", "").trim()
        val adsPlist = """
<key>GADApplicationIdentifier</key><string>${xml(if (adsEnabled && !testMode) appId else "ca-app-pub-3940256099942544~1458002511")}</string>
<key>DevImpactAdMobEnabled</key><${if (adsEnabled) "true" else "false"}/>
<key>DevImpactAdMobTestMode</key><${if (testMode) "true" else "false"}/>
<key>DevImpactAdMobBannerEnabled</key><${if (enabled("banner")) "true" else "false"}/>
<key>DevImpactAdMobBannerUnitId</key><string>${xml(unit("banner", "ca-app-pub-3940256099942544/2435281174"))}</string>
<key>DevImpactAdMobInterstitialEnabled</key><${if (enabled("interstitial")) "true" else "false"}/>
<key>DevImpactAdMobInterstitialUnitId</key><string>${xml(unit("interstitial", "ca-app-pub-3940256099942544/4411468910"))}</string>
<key>DevImpactAdMobRewardedEnabled</key><${if (enabled("rewarded")) "true" else "false"}/>
<key>DevImpactAdMobRewardedUnitId</key><string>${xml(unit("rewarded", "ca-app-pub-3940256099942544/1712485313"))}</string>
<key>DevImpactAdMobRewardedInterstitialEnabled</key><${if (enabled("rewardedInterstitial")) "true" else "false"}/>
<key>DevImpactAdMobRewardedInterstitialUnitId</key><string>${xml(unit("rewardedInterstitial", "ca-app-pub-3940256099942544/6978759866"))}</string>
<key>DevImpactAdMobAppOpenEnabled</key><${if (enabled("appOpen")) "true" else "false"}/>
<key>DevImpactAdMobAppOpenUnitId</key><string>${xml(unit("appOpen", "ca-app-pub-3940256099942544/5575463023"))}</string>
<key>DevImpactAdMobNativeEnabled</key><${if (enabled("native")) "true" else "false"}/>
<key>DevImpactAdMobNativeUnitId</key><string>${xml(unit("native", "ca-app-pub-3940256099942544/3986624511"))}</string>
<key>SKAdNetworkItems</key><array><dict><key>SKAdNetworkIdentifier</key><string>cstr6suwn9.skadnetwork</string></dict></array>
""".trimIndent()
        val phone = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        val pad = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationPortraitUpsideDown</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleDisplayName</key><string>${xml(title)}</string>
<key>CFBundleExecutable</key><string>$(EXECUTABLE_NAME)</string>
<key>CFBundleIdentifier</key><string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>CFBundleName</key><string>$(PRODUCT_NAME)</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>1</string>
$adsPlist
<key>LSRequiresIPhoneOS</key><true/>
<key>MinimumOSVersion</key><string>15.0</string>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
<key>UILaunchScreen</key><dict/>
<key>UIApplicationSupportsIndirectInputEvents</key><true/>
<key>UISupportedInterfaceOrientations</key><array>$phone</array>
<key>UISupportedInterfaceOrientations~ipad</key><array>$pad</array>
<key>UIRequiresFullScreen</key><false/>
</dict></plist>
"""
    }
    private fun xml(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")

    private fun pbx(name: String, bundle: String, version: String, sourceRoot: String, buildNumber: Int): String {
        val ids = (1..50).associateWith { "%024X".format(it) }
        fun id(n: Int) = ids.getValue(n)
        val refs = listOf(10 to "App.swift",11 to "ContentView.swift",13 to "Info.plist",14 to "Assets.xcassets",15 to "ProjectAssets",18 to "DevImpactSharedEngine.framework").joinToString("\n") { (n,p) ->
            val type = when(p) { "Info.plist" -> "text.plist.xml"; "Assets.xcassets" -> "folder.assetcatalog"; "ProjectAssets" -> "folder"; "DevImpactSharedEngine.framework" -> "wrapper.framework"; else -> "sourcecode.swift" }
            val path = if (n == 18) "Frameworks/$p" else p
            "${id(n)} = {isa = PBXFileReference; lastKnownFileType = $type; path = $path; sourceTree = \"<group>\"; };"
        }
        val frameworkBuildScript = """
set -euo pipefail
ROOT="${'$'}DEVIMPACT_SOURCE_ROOT"
if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle is required to build the DevImpactSharedEngine KMP framework." >&2
  exit 1
fi
case "${'$'}PLATFORM_NAME" in
  iphonesimulator)
    if [[ " ${'$'}ARCHS " == *" arm64 "* ]]; then TARGET=iosSimulatorArm64; else TARGET=iosX64; fi
    ;;
  iphoneos) TARGET=iosArm64 ;;
  *) echo "Unsupported Apple platform: ${'$'}PLATFORM_NAME" >&2; exit 1 ;;
esac
case "${'$'}CONFIGURATION" in Debug) GRADLE_CONFIGURATION=debug ;; Release) GRADLE_CONFIGURATION=release ;; *) echo "Unsupported configuration: ${'$'}CONFIGURATION" >&2; exit 1 ;; esac
(cd "${'$'}ROOT" && gradle ":ios-runtime:link${'$'}{CONFIGURATION}Framework${'$'}TARGET")
SOURCE_FRAMEWORK="${'$'}ROOT/ios-runtime/build/bin/${'$'}TARGET/${'$'}{GRADLE_CONFIGURATION}Framework/DevImpactSharedEngine.framework"
DEST_FRAMEWORK="${'$'}SRCROOT/Frameworks/DevImpactSharedEngine.framework"
if [[ ! -d "${'$'}SOURCE_FRAMEWORK" ]]; then echo "KMP framework output not found: ${'$'}SOURCE_FRAMEWORK" >&2; exit 1; fi
rm -rf "${'$'}DEST_FRAMEWORK"
mkdir -p "$(dirname "${'$'}DEST_FRAMEWORK")"
ditto "${'$'}SOURCE_FRAMEWORK" "${'$'}DEST_FRAMEWORK"
echo "Linked KMP framework for ${'$'}TARGET (${'$'}CONFIGURATION)."
""".trimIndent()
        return """
// !$*UTF8*$!
{ archiveVersion = 1; classes = {}; objectVersion = 56; objects = {
$refs
${id(20)} = {isa = PBXBuildFile; fileRef = ${id(10)}; };
${id(21)} = {isa = PBXBuildFile; fileRef = ${id(11)}; };
${id(23)} = {isa = PBXBuildFile; fileRef = ${id(14)}; };
${id(24)} = {isa = PBXBuildFile; fileRef = ${id(15)}; };
${id(25)} = {isa = PBXBuildFile; fileRef = ${id(18)}; };
${id(26)} = {isa = PBXBuildFile; productRef = ${id(43)}; };
${id(1)} = {isa = PBXGroup; children = (${id(2)},${id(3)},${id(16)},${id(18)},); sourceTree = "<group>"; };
${id(2)} = {isa = PBXGroup; children = (${id(10)},${id(11)},); name = Sources; path = $name; sourceTree = "<group>"; };
${id(3)} = {isa = PBXGroup; children = (${id(13)},${id(14)},${id(15)},); name = Resources; path = $name; sourceTree = "<group>"; };
${id(16)} = {isa = PBXGroup; children = (${id(17)},); name = Products; sourceTree = "<group>"; };
${id(17)} = {isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = $name.app; sourceTree = BUILT_PRODUCTS_DIR; };
${id(30)} = {isa = PBXNativeTarget; buildConfigurationList = ${id(38)}; buildPhases = (${id(41)},${id(31)},${id(32)},${id(33)},); buildRules = (); dependencies = (); name = $name; packageProductDependencies = (${id(43)},); productName = $name; productReference = ${id(17)}; productType = "com.apple.product-type.application"; };
${id(31)} = {isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = (${id(20)},${id(21)},); runOnlyForDeploymentPostprocessing = 0; };
${id(32)} = {isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = (${id(23)},${id(24)},); runOnlyForDeploymentPostprocessing = 0; };
${id(33)} = {isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (${id(25)},${id(26)},); runOnlyForDeploymentPostprocessing = 0; };
${id(41)} = {isa = PBXShellScriptBuildPhase; buildActionMask = 2147483647; files = (); inputPaths = (); name = "Build and link KMP framework"; outputPaths = ("$(SRCROOT)/Frameworks/DevImpactSharedEngine.framework"); runOnlyForDeploymentPostprocessing = 0; shellPath = /bin/bash; shellScript = ${pbxString(frameworkBuildScript)}; };
${id(42)} = {isa = XCLocalSwiftPackageReference; relativePath = Packages/DevImpactNativeRuntime; };
${id(43)} = {isa = XCSwiftPackageProductDependency; package = ${id(42)}; productName = DevImpactNativeRuntime; };
${id(34)} = {isa = PBXProject; attributes = {BuildIndependentTargetsInParallel = 1; LastUpgradeCheck = 1600; TargetAttributes = {${id(30)} = {CreatedOnToolsVersion = 16.0; }; }; }; buildConfigurationList = ${id(39)}; compatibilityVersion = "Xcode 14.0"; developmentRegion = en; hasScannedForEncodings = 0; knownRegions = (en,Base,); mainGroup = ${id(1)}; packageReferences = (${id(42)},); productRefGroup = ${id(16)}; targets = (${id(30)},); };
${id(35)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Debug; };
${id(36)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Release; };
${id(37)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = $buildNumber; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Debug; };
${id(40)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = 1; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Release; };
${id(38)} = {isa = XCConfigurationList; buildConfigurations = (${id(37)},${id(40)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
${id(39)} = {isa = XCConfigurationList; buildConfigurations = (${id(35)},${id(36)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
}; rootObject = ${id(34)}; }
""".trimIndent()+"\n"
    }

    private fun pbxString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun sharedScheme(name: String) = """<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
 <BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries>
  <BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES"><BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="00000000000000000000001E" BuildableName="$name.app" BlueprintName="$name" ReferencedContainer="container:$name.xcodeproj"/></BuildActionEntry>
 </BuildActionEntries></BuildAction>
 <TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" shouldUseLaunchSchemeArgsEnv="YES"/>
 <LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" debugServiceExtension="internal" allowLocationSimulation="YES"/>
 <ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"/>
 <AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>
"""
    private fun buildScript(name: String) = """#!/bin/sh
set -eu
cd "$(dirname "$0")"
MODE="${'$'}{1:-simulator}"
case "${'$'}MODE" in
  simulator)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath build/DerivedData CODE_SIGNING_ALLOWED=NO build
    ;;
  device)
    echo "Configure a valid Apple Team, signing identity and provisioning profile in Xcode before a signed device build." >&2
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData build
    ;;
  archive)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData -archivePath "build/$name.xcarchive" archive
    ;;
  *)
    echo "Usage: ./build-ios.sh [simulator|device|archive]" >&2
    exit 2
    ;;
esac
"""
    private fun readme(name: String, bundle: String, orientation: String, hasManifest: Boolean, sourceRoot: String): String {
        val sceneStatus = if (hasManifest) "The main GameObject scene or explicit iOS manifest is converted/copied and loaded. Primitive geometry, hierarchy, transforms, PBR base materials, rigid-body settings, transform keyframes, and audio cues are mapped to the native runtime. Custom scripts, skeletal skinning, cloth, particles, advanced constraints, and complete game-specific input logic still require native/shared adapters." else "No native manifest or scenes/main.scene.json was found. The host starts with an empty default SceneKit scene. Add a scene through the editor and regenerate to include it."
        return """
# $name — iPhone and iPad Xcode project

Bundle identifier: $bundle
Supported devices: iPhone and iPad (TARGETED_DEVICE_FAMILY = 1,2)
Orientation: $orientation
Minimum deployment: iOS 15+
Rendering and physics: SceneKit. Audio: SceneKit and AVFoundation.

Open $name.xcodeproj in Xcode on macOS. Choose an iPhone or iPad simulator and Build. Device signing requires selecting your Apple Development Team in Signing & Capabilities. This generator does not create Apple certificates or provisioning profiles.

This generated host includes the local DevImpactNativeRuntime Swift Package and links the Kotlin Multiplatform DevImpactSharedEngine static framework. Xcode resolves the local package from Packages/DevImpactNativeRuntime. A pre-build phase invokes the Gradle KMP link task for the selected simulator/device architecture, copies the resulting framework into Frameworks, and links it to the app target. Swift imports both modules, creates IosGameSession, forwards touch actions into the shared engine, advances it on SceneKit render frames, and displays score/coins/speed/game-over values from the shared snapshot.

The generated project uses the source repository at: $sourceRoot. Keep that repository available at this path when building, and install Gradle plus Xcode command-line tools on macOS. The KMP framework is rebuilt for the active SDK/configuration; no prebuilt or placeholder framework is committed. $sceneStatus
Run ./build-ios.sh on macOS with Xcode command-line tools installed.
""".trimIndent()+"\n"
    }
}
}score, coins: ${'.ignoresSafeArea()
            VStack(spacing: 10) {
                HStack(spacing: 18) {
                    Label("Score: \(score)", systemImage: "star.fill")
                    Label("Coins: \(coins)", systemImage: "circle.fill")
                    Label(String(format: "Speed: %.1f", speed), systemImage: "speedometer")
                    if gameOver { Text("GAME OVER").bold().foregroundColor(.red) }
                }
                .font(.caption.bold()).padding(12).background(.ultraThinMaterial, in: Capsule())
                Spacer()
                if ads.rewardedEnabled && ads.isReady {
                    Button("Watch ad for reward (+1)") { ads.showRewarded { rewardCount += 1 } }.buttonStyle(.borderedProminent)
                }
                if ads.rewardedInterstitialEnabled && ads.isReady {
                    Button("Watch rewarded interstitial") { ads.showRewardedInterstitial { rewardCount += 1 } }.buttonStyle(.bordered)
                }
                if ads.privacyOptionsRequired {
                    Button("Privacy options") { Task { await ads.showPrivacyOptions() } }.buttonStyle(.bordered)
                }
                if ads.nativeEnabled, let nativeAd = ads.nativeAd {
                    DevImpactNativeAdCard(nativeAd: nativeAd).frame(maxWidth: 520).frame(height: 280)
                }
                if ads.bannerEnabled && ads.isReady {
                    DevImpactBannerView(adUnitID: ads.bannerUnitID).frame(height: 60)
                }
                if rewardCount > 0 { Text("Ad rewards earned: \(rewardCount)").font(.caption2) }
            }.padding(.top, 12).padding(.bottom, 4)
        }
        .task { ads.start() }
        .onChange(of: scenePhase) { phase in
            runtime?.setApplicationActive(phase == .active)
            if phase == .active { ads.showAppOpenIfAvailable() }
        }
        .onChange(of: gameOver) { ended in if ended { ads.showInterstitial() } }
    }
}
struct NativeGameView: UIViewRepresentable {
    @Binding var runtime: DevImpactSceneRuntime?
    @Binding var score: Int
    @Binding var coins: Int
    @Binding var speed: Float
    @Binding var gameOver: Bool
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIView(context: Context) -> SCNView {
        let coordinator = context.coordinator
        let nativeRuntime = coordinator.runtime
        runtime = nativeRuntime
        let view = nativeRuntime.view
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        if let manifest = Bundle.main.url(forResource: "scene", withExtension: "json", subdirectory: "ProjectAssets") {
            do { try nativeRuntime.loadManifest(at: manifest) }
            catch { nativeRuntime.onRuntimeError?(error.localizedDescription) }
        }
        nativeRuntime.onAction = { [weak coordinator] action in
            guard let coordinator else { return }
            coordinator.session.applyAction(action: action)
        }
        nativeRuntime.onEngineHUDUpdate = { newScore, newCoins, newSpeed, isGameOver in
            DispatchQueue.main.async {
                score = newScore
                coins = newCoins
                speed = newSpeed
                gameOver = isGameOver
            }
        }
        nativeRuntime.startEngineLoop { deltaSeconds in
            coordinator.session.updateSnapshotJson(deltaSeconds: deltaSeconds)
        }
        nativeRuntime.setApplicationActive(true)
        return view
    }
    func updateUIView(_ uiView: SCNView, context: Context) {}
    static func dismantleUIView(_ uiView: SCNView, coordinator: Coordinator) {
        coordinator.runtime.stopEngineLoop()
        coordinator.runtime.dispose()
    }
    final class Coordinator {
        let runtime = DevImpactSceneRuntime()
        let session = IosGameSession()
    }
}
""".trimIndent()

    private fun infoPlist(title: String, orientation: String, version: String, adMob: Properties): String {
        val adsEnabled = adMob.getProperty("admob.ios.enabled", "false").toBoolean()
        val testMode = adMob.getProperty("admob.testMode", "true").toBoolean()
        val appId = adMob.getProperty("admob.ios.appId", "").trim().ifBlank { "ca-app-pub-3940256099942544~1458002511" }
        fun enabled(key: String) = adMob.getProperty("admob.ios.$key.enabled", "false").toBoolean()
        fun unit(key: String, testId: String): String = if (testMode) testId else adMob.getProperty("admob.ios.$key.unitId", "").trim()
        val adsPlist = """
<key>GADApplicationIdentifier</key><string>${xml(if (adsEnabled && !testMode) appId else "ca-app-pub-3940256099942544~1458002511")}</string>
<key>DevImpactAdMobEnabled</key><${if (adsEnabled) "true" else "false"}/>
<key>DevImpactAdMobTestMode</key><${if (testMode) "true" else "false"}/>
<key>DevImpactAdMobBannerEnabled</key><${if (enabled("banner")) "true" else "false"}/>
<key>DevImpactAdMobBannerUnitId</key><string>${xml(unit("banner", "ca-app-pub-3940256099942544/2435281174"))}</string>
<key>DevImpactAdMobInterstitialEnabled</key><${if (enabled("interstitial")) "true" else "false"}/>
<key>DevImpactAdMobInterstitialUnitId</key><string>${xml(unit("interstitial", "ca-app-pub-3940256099942544/4411468910"))}</string>
<key>DevImpactAdMobRewardedEnabled</key><${if (enabled("rewarded")) "true" else "false"}/>
<key>DevImpactAdMobRewardedUnitId</key><string>${xml(unit("rewarded", "ca-app-pub-3940256099942544/1712485313"))}</string>
<key>DevImpactAdMobRewardedInterstitialEnabled</key><${if (enabled("rewardedInterstitial")) "true" else "false"}/>
<key>DevImpactAdMobRewardedInterstitialUnitId</key><string>${xml(unit("rewardedInterstitial", "ca-app-pub-3940256099942544/6978759866"))}</string>
<key>DevImpactAdMobAppOpenEnabled</key><${if (enabled("appOpen")) "true" else "false"}/>
<key>DevImpactAdMobAppOpenUnitId</key><string>${xml(unit("appOpen", "ca-app-pub-3940256099942544/5575463023"))}</string>
<key>DevImpactAdMobNativeEnabled</key><${if (enabled("native")) "true" else "false"}/>
<key>DevImpactAdMobNativeUnitId</key><string>${xml(unit("native", "ca-app-pub-3940256099942544/3986624511"))}</string>
<key>SKAdNetworkItems</key><array><dict><key>SKAdNetworkIdentifier</key><string>cstr6suwn9.skadnetwork</string></dict></array>
""".trimIndent()
        val phone = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        val pad = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationPortraitUpsideDown</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleDisplayName</key><string>${xml(title)}</string>
<key>CFBundleExecutable</key><string>$(EXECUTABLE_NAME)</string>
<key>CFBundleIdentifier</key><string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>CFBundleName</key><string>$(PRODUCT_NAME)</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>1</string>
$adsPlist
<key>LSRequiresIPhoneOS</key><true/>
<key>MinimumOSVersion</key><string>15.0</string>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
<key>UILaunchScreen</key><dict/>
<key>UIApplicationSupportsIndirectInputEvents</key><true/>
<key>UISupportedInterfaceOrientations</key><array>$phone</array>
<key>UISupportedInterfaceOrientations~ipad</key><array>$pad</array>
<key>UIRequiresFullScreen</key><false/>
</dict></plist>
"""
    }
    private fun xml(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")

    private fun pbx(name: String, bundle: String, version: String, sourceRoot: String, buildNumber: Int): String {
        val ids = (1..50).associateWith { "%024X".format(it) }
        fun id(n: Int) = ids.getValue(n)
        val refs = listOf(10 to "App.swift",11 to "ContentView.swift",13 to "Info.plist",14 to "Assets.xcassets",15 to "ProjectAssets",18 to "DevImpactSharedEngine.framework").joinToString("\n") { (n,p) ->
            val type = when(p) { "Info.plist" -> "text.plist.xml"; "Assets.xcassets" -> "folder.assetcatalog"; "ProjectAssets" -> "folder"; "DevImpactSharedEngine.framework" -> "wrapper.framework"; else -> "sourcecode.swift" }
            val path = if (n == 18) "Frameworks/$p" else p
            "${id(n)} = {isa = PBXFileReference; lastKnownFileType = $type; path = $path; sourceTree = \"<group>\"; };"
        }
        val frameworkBuildScript = """
set -euo pipefail
ROOT="${'$'}DEVIMPACT_SOURCE_ROOT"
if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle is required to build the DevImpactSharedEngine KMP framework." >&2
  exit 1
fi
case "${'$'}PLATFORM_NAME" in
  iphonesimulator)
    if [[ " ${'$'}ARCHS " == *" arm64 "* ]]; then TARGET=iosSimulatorArm64; else TARGET=iosX64; fi
    ;;
  iphoneos) TARGET=iosArm64 ;;
  *) echo "Unsupported Apple platform: ${'$'}PLATFORM_NAME" >&2; exit 1 ;;
esac
case "${'$'}CONFIGURATION" in Debug) GRADLE_CONFIGURATION=debug ;; Release) GRADLE_CONFIGURATION=release ;; *) echo "Unsupported configuration: ${'$'}CONFIGURATION" >&2; exit 1 ;; esac
(cd "${'$'}ROOT" && gradle ":ios-runtime:link${'$'}{CONFIGURATION}Framework${'$'}TARGET")
SOURCE_FRAMEWORK="${'$'}ROOT/ios-runtime/build/bin/${'$'}TARGET/${'$'}{GRADLE_CONFIGURATION}Framework/DevImpactSharedEngine.framework"
DEST_FRAMEWORK="${'$'}SRCROOT/Frameworks/DevImpactSharedEngine.framework"
if [[ ! -d "${'$'}SOURCE_FRAMEWORK" ]]; then echo "KMP framework output not found: ${'$'}SOURCE_FRAMEWORK" >&2; exit 1; fi
rm -rf "${'$'}DEST_FRAMEWORK"
mkdir -p "$(dirname "${'$'}DEST_FRAMEWORK")"
ditto "${'$'}SOURCE_FRAMEWORK" "${'$'}DEST_FRAMEWORK"
echo "Linked KMP framework for ${'$'}TARGET (${'$'}CONFIGURATION)."
""".trimIndent()
        return """
// !$*UTF8*$!
{ archiveVersion = 1; classes = {}; objectVersion = 56; objects = {
$refs
${id(20)} = {isa = PBXBuildFile; fileRef = ${id(10)}; };
${id(21)} = {isa = PBXBuildFile; fileRef = ${id(11)}; };
${id(23)} = {isa = PBXBuildFile; fileRef = ${id(14)}; };
${id(24)} = {isa = PBXBuildFile; fileRef = ${id(15)}; };
${id(25)} = {isa = PBXBuildFile; fileRef = ${id(18)}; };
${id(26)} = {isa = PBXBuildFile; productRef = ${id(43)}; };
${id(1)} = {isa = PBXGroup; children = (${id(2)},${id(3)},${id(16)},${id(18)},); sourceTree = "<group>"; };
${id(2)} = {isa = PBXGroup; children = (${id(10)},${id(11)},); name = Sources; path = $name; sourceTree = "<group>"; };
${id(3)} = {isa = PBXGroup; children = (${id(13)},${id(14)},${id(15)},); name = Resources; path = $name; sourceTree = "<group>"; };
${id(16)} = {isa = PBXGroup; children = (${id(17)},); name = Products; sourceTree = "<group>"; };
${id(17)} = {isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = $name.app; sourceTree = BUILT_PRODUCTS_DIR; };
${id(30)} = {isa = PBXNativeTarget; buildConfigurationList = ${id(38)}; buildPhases = (${id(41)},${id(31)},${id(32)},${id(33)},); buildRules = (); dependencies = (); name = $name; packageProductDependencies = (${id(43)},); productName = $name; productReference = ${id(17)}; productType = "com.apple.product-type.application"; };
${id(31)} = {isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = (${id(20)},${id(21)},); runOnlyForDeploymentPostprocessing = 0; };
${id(32)} = {isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = (${id(23)},${id(24)},); runOnlyForDeploymentPostprocessing = 0; };
${id(33)} = {isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (${id(25)},${id(26)},); runOnlyForDeploymentPostprocessing = 0; };
${id(41)} = {isa = PBXShellScriptBuildPhase; buildActionMask = 2147483647; files = (); inputPaths = (); name = "Build and link KMP framework"; outputPaths = ("$(SRCROOT)/Frameworks/DevImpactSharedEngine.framework"); runOnlyForDeploymentPostprocessing = 0; shellPath = /bin/bash; shellScript = ${pbxString(frameworkBuildScript)}; };
${id(42)} = {isa = XCLocalSwiftPackageReference; relativePath = Packages/DevImpactNativeRuntime; };
${id(43)} = {isa = XCSwiftPackageProductDependency; package = ${id(42)}; productName = DevImpactNativeRuntime; };
${id(34)} = {isa = PBXProject; attributes = {BuildIndependentTargetsInParallel = 1; LastUpgradeCheck = 1600; TargetAttributes = {${id(30)} = {CreatedOnToolsVersion = 16.0; }; }; }; buildConfigurationList = ${id(39)}; compatibilityVersion = "Xcode 14.0"; developmentRegion = en; hasScannedForEncodings = 0; knownRegions = (en,Base,); mainGroup = ${id(1)}; packageReferences = (${id(42)},); productRefGroup = ${id(16)}; targets = (${id(30)},); };
${id(35)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Debug; };
${id(36)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Release; };
${id(37)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = $buildNumber; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Debug; };
${id(40)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = 1; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Release; };
${id(38)} = {isa = XCConfigurationList; buildConfigurations = (${id(37)},${id(40)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
${id(39)} = {isa = XCConfigurationList; buildConfigurations = (${id(35)},${id(36)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
}; rootObject = ${id(34)}; }
""".trimIndent()+"\n"
    }

    private fun pbxString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun sharedScheme(name: String) = """<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
 <BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries>
  <BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES"><BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="00000000000000000000001E" BuildableName="$name.app" BlueprintName="$name" ReferencedContainer="container:$name.xcodeproj"/></BuildActionEntry>
 </BuildActionEntries></BuildAction>
 <TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" shouldUseLaunchSchemeArgsEnv="YES"/>
 <LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" debugServiceExtension="internal" allowLocationSimulation="YES"/>
 <ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"/>
 <AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>
"""
    private fun buildScript(name: String) = """#!/bin/sh
set -eu
cd "$(dirname "$0")"
MODE="${'$'}{1:-simulator}"
case "${'$'}MODE" in
  simulator)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath build/DerivedData CODE_SIGNING_ALLOWED=NO build
    ;;
  device)
    echo "Configure a valid Apple Team, signing identity and provisioning profile in Xcode before a signed device build." >&2
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData build
    ;;
  archive)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData -archivePath "build/$name.xcarchive" archive
    ;;
  *)
    echo "Usage: ./build-ios.sh [simulator|device|archive]" >&2
    exit 2
    ;;
esac
"""
    private fun readme(name: String, bundle: String, orientation: String, hasManifest: Boolean, sourceRoot: String): String {
        val sceneStatus = if (hasManifest) "The main GameObject scene or explicit iOS manifest is converted/copied and loaded. Primitive geometry, hierarchy, transforms, PBR base materials, rigid-body settings, transform keyframes, and audio cues are mapped to the native runtime. Custom scripts, skeletal skinning, cloth, particles, advanced constraints, and complete game-specific input logic still require native/shared adapters." else "No native manifest or scenes/main.scene.json was found. The host starts with an empty default SceneKit scene. Add a scene through the editor and regenerate to include it."
        return """
# $name — iPhone and iPad Xcode project

Bundle identifier: $bundle
Supported devices: iPhone and iPad (TARGETED_DEVICE_FAMILY = 1,2)
Orientation: $orientation
Minimum deployment: iOS 15+
Rendering and physics: SceneKit. Audio: SceneKit and AVFoundation.

Open $name.xcodeproj in Xcode on macOS. Choose an iPhone or iPad simulator and Build. Device signing requires selecting your Apple Development Team in Signing & Capabilities. This generator does not create Apple certificates or provisioning profiles.

This generated host includes the local DevImpactNativeRuntime Swift Package and links the Kotlin Multiplatform DevImpactSharedEngine static framework. Xcode resolves the local package from Packages/DevImpactNativeRuntime. A pre-build phase invokes the Gradle KMP link task for the selected simulator/device architecture, copies the resulting framework into Frameworks, and links it to the app target. Swift imports both modules, creates IosGameSession, forwards touch actions into the shared engine, advances it on SceneKit render frames, and displays score/coins/speed/game-over values from the shared snapshot.

The generated project uses the source repository at: $sourceRoot. Keep that repository available at this path when building, and install Gradle plus Xcode command-line tools on macOS. The KMP framework is rebuilt for the active SDK/configuration; no prebuilt or placeholder framework is committed. $sceneStatus
Run ./build-ios.sh on macOS with Xcode command-line tools installed.
""".trimIndent()+"\n"
    }
}
}coins, speed: ${'.ignoresSafeArea()
            VStack(spacing: 10) {
                HStack(spacing: 18) {
                    Label("Score: \(score)", systemImage: "star.fill")
                    Label("Coins: \(coins)", systemImage: "circle.fill")
                    Label(String(format: "Speed: %.1f", speed), systemImage: "speedometer")
                    if gameOver { Text("GAME OVER").bold().foregroundColor(.red) }
                }
                .font(.caption.bold()).padding(12).background(.ultraThinMaterial, in: Capsule())
                Spacer()
                if ads.rewardedEnabled && ads.isReady {
                    Button("Watch ad for reward (+1)") { ads.showRewarded { rewardCount += 1 } }.buttonStyle(.borderedProminent)
                }
                if ads.rewardedInterstitialEnabled && ads.isReady {
                    Button("Watch rewarded interstitial") { ads.showRewardedInterstitial { rewardCount += 1 } }.buttonStyle(.bordered)
                }
                if ads.privacyOptionsRequired {
                    Button("Privacy options") { Task { await ads.showPrivacyOptions() } }.buttonStyle(.bordered)
                }
                if ads.nativeEnabled, let nativeAd = ads.nativeAd {
                    DevImpactNativeAdCard(nativeAd: nativeAd).frame(maxWidth: 520).frame(height: 280)
                }
                if ads.bannerEnabled && ads.isReady {
                    DevImpactBannerView(adUnitID: ads.bannerUnitID).frame(height: 60)
                }
                if rewardCount > 0 { Text("Ad rewards earned: \(rewardCount)").font(.caption2) }
            }.padding(.top, 12).padding(.bottom, 4)
        }
        .task { ads.start() }
        .onChange(of: scenePhase) { phase in
            runtime?.setApplicationActive(phase == .active)
            if phase == .active { ads.showAppOpenIfAvailable() }
        }
        .onChange(of: gameOver) { ended in if ended { ads.showInterstitial() } }
    }
}
struct NativeGameView: UIViewRepresentable {
    @Binding var runtime: DevImpactSceneRuntime?
    @Binding var score: Int
    @Binding var coins: Int
    @Binding var speed: Float
    @Binding var gameOver: Bool
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIView(context: Context) -> SCNView {
        let coordinator = context.coordinator
        let nativeRuntime = coordinator.runtime
        runtime = nativeRuntime
        let view = nativeRuntime.view
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        if let manifest = Bundle.main.url(forResource: "scene", withExtension: "json", subdirectory: "ProjectAssets") {
            do { try nativeRuntime.loadManifest(at: manifest) }
            catch { nativeRuntime.onRuntimeError?(error.localizedDescription) }
        }
        nativeRuntime.onAction = { [weak coordinator] action in
            guard let coordinator else { return }
            coordinator.session.applyAction(action: action)
        }
        nativeRuntime.onEngineHUDUpdate = { newScore, newCoins, newSpeed, isGameOver in
            DispatchQueue.main.async {
                score = newScore
                coins = newCoins
                speed = newSpeed
                gameOver = isGameOver
            }
        }
        nativeRuntime.startEngineLoop { deltaSeconds in
            coordinator.session.updateSnapshotJson(deltaSeconds: deltaSeconds)
        }
        nativeRuntime.setApplicationActive(true)
        return view
    }
    func updateUIView(_ uiView: SCNView, context: Context) {}
    static func dismantleUIView(_ uiView: SCNView, coordinator: Coordinator) {
        coordinator.runtime.stopEngineLoop()
        coordinator.runtime.dispose()
    }
    final class Coordinator {
        let runtime = DevImpactSceneRuntime()
        let session = IosGameSession()
    }
}
""".trimIndent()

    private fun infoPlist(title: String, orientation: String, version: String, adMob: Properties): String {
        val adsEnabled = adMob.getProperty("admob.ios.enabled", "false").toBoolean()
        val testMode = adMob.getProperty("admob.testMode", "true").toBoolean()
        val appId = adMob.getProperty("admob.ios.appId", "").trim().ifBlank { "ca-app-pub-3940256099942544~1458002511" }
        fun enabled(key: String) = adMob.getProperty("admob.ios.$key.enabled", "false").toBoolean()
        fun unit(key: String, testId: String): String = if (testMode) testId else adMob.getProperty("admob.ios.$key.unitId", "").trim()
        val adsPlist = """
<key>GADApplicationIdentifier</key><string>${xml(if (adsEnabled && !testMode) appId else "ca-app-pub-3940256099942544~1458002511")}</string>
<key>DevImpactAdMobEnabled</key><${if (adsEnabled) "true" else "false"}/>
<key>DevImpactAdMobTestMode</key><${if (testMode) "true" else "false"}/>
<key>DevImpactAdMobBannerEnabled</key><${if (enabled("banner")) "true" else "false"}/>
<key>DevImpactAdMobBannerUnitId</key><string>${xml(unit("banner", "ca-app-pub-3940256099942544/2435281174"))}</string>
<key>DevImpactAdMobInterstitialEnabled</key><${if (enabled("interstitial")) "true" else "false"}/>
<key>DevImpactAdMobInterstitialUnitId</key><string>${xml(unit("interstitial", "ca-app-pub-3940256099942544/4411468910"))}</string>
<key>DevImpactAdMobRewardedEnabled</key><${if (enabled("rewarded")) "true" else "false"}/>
<key>DevImpactAdMobRewardedUnitId</key><string>${xml(unit("rewarded", "ca-app-pub-3940256099942544/1712485313"))}</string>
<key>DevImpactAdMobRewardedInterstitialEnabled</key><${if (enabled("rewardedInterstitial")) "true" else "false"}/>
<key>DevImpactAdMobRewardedInterstitialUnitId</key><string>${xml(unit("rewardedInterstitial", "ca-app-pub-3940256099942544/6978759866"))}</string>
<key>DevImpactAdMobAppOpenEnabled</key><${if (enabled("appOpen")) "true" else "false"}/>
<key>DevImpactAdMobAppOpenUnitId</key><string>${xml(unit("appOpen", "ca-app-pub-3940256099942544/5575463023"))}</string>
<key>DevImpactAdMobNativeEnabled</key><${if (enabled("native")) "true" else "false"}/>
<key>DevImpactAdMobNativeUnitId</key><string>${xml(unit("native", "ca-app-pub-3940256099942544/3986624511"))}</string>
<key>SKAdNetworkItems</key><array><dict><key>SKAdNetworkIdentifier</key><string>cstr6suwn9.skadnetwork</string></dict></array>
""".trimIndent()
        val phone = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        val pad = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationPortraitUpsideDown</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleDisplayName</key><string>${xml(title)}</string>
<key>CFBundleExecutable</key><string>$(EXECUTABLE_NAME)</string>
<key>CFBundleIdentifier</key><string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>CFBundleName</key><string>$(PRODUCT_NAME)</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>1</string>
$adsPlist
<key>LSRequiresIPhoneOS</key><true/>
<key>MinimumOSVersion</key><string>15.0</string>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
<key>UILaunchScreen</key><dict/>
<key>UIApplicationSupportsIndirectInputEvents</key><true/>
<key>UISupportedInterfaceOrientations</key><array>$phone</array>
<key>UISupportedInterfaceOrientations~ipad</key><array>$pad</array>
<key>UIRequiresFullScreen</key><false/>
</dict></plist>
"""
    }
    private fun xml(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")

    private fun pbx(name: String, bundle: String, version: String, sourceRoot: String, buildNumber: Int): String {
        val ids = (1..50).associateWith { "%024X".format(it) }
        fun id(n: Int) = ids.getValue(n)
        val refs = listOf(10 to "App.swift",11 to "ContentView.swift",13 to "Info.plist",14 to "Assets.xcassets",15 to "ProjectAssets",18 to "DevImpactSharedEngine.framework").joinToString("\n") { (n,p) ->
            val type = when(p) { "Info.plist" -> "text.plist.xml"; "Assets.xcassets" -> "folder.assetcatalog"; "ProjectAssets" -> "folder"; "DevImpactSharedEngine.framework" -> "wrapper.framework"; else -> "sourcecode.swift" }
            val path = if (n == 18) "Frameworks/$p" else p
            "${id(n)} = {isa = PBXFileReference; lastKnownFileType = $type; path = $path; sourceTree = \"<group>\"; };"
        }
        val frameworkBuildScript = """
set -euo pipefail
ROOT="${'$'}DEVIMPACT_SOURCE_ROOT"
if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle is required to build the DevImpactSharedEngine KMP framework." >&2
  exit 1
fi
case "${'$'}PLATFORM_NAME" in
  iphonesimulator)
    if [[ " ${'$'}ARCHS " == *" arm64 "* ]]; then TARGET=iosSimulatorArm64; else TARGET=iosX64; fi
    ;;
  iphoneos) TARGET=iosArm64 ;;
  *) echo "Unsupported Apple platform: ${'$'}PLATFORM_NAME" >&2; exit 1 ;;
esac
case "${'$'}CONFIGURATION" in Debug) GRADLE_CONFIGURATION=debug ;; Release) GRADLE_CONFIGURATION=release ;; *) echo "Unsupported configuration: ${'$'}CONFIGURATION" >&2; exit 1 ;; esac
(cd "${'$'}ROOT" && gradle ":ios-runtime:link${'$'}{CONFIGURATION}Framework${'$'}TARGET")
SOURCE_FRAMEWORK="${'$'}ROOT/ios-runtime/build/bin/${'$'}TARGET/${'$'}{GRADLE_CONFIGURATION}Framework/DevImpactSharedEngine.framework"
DEST_FRAMEWORK="${'$'}SRCROOT/Frameworks/DevImpactSharedEngine.framework"
if [[ ! -d "${'$'}SOURCE_FRAMEWORK" ]]; then echo "KMP framework output not found: ${'$'}SOURCE_FRAMEWORK" >&2; exit 1; fi
rm -rf "${'$'}DEST_FRAMEWORK"
mkdir -p "$(dirname "${'$'}DEST_FRAMEWORK")"
ditto "${'$'}SOURCE_FRAMEWORK" "${'$'}DEST_FRAMEWORK"
echo "Linked KMP framework for ${'$'}TARGET (${'$'}CONFIGURATION)."
""".trimIndent()
        return """
// !$*UTF8*$!
{ archiveVersion = 1; classes = {}; objectVersion = 56; objects = {
$refs
${id(20)} = {isa = PBXBuildFile; fileRef = ${id(10)}; };
${id(21)} = {isa = PBXBuildFile; fileRef = ${id(11)}; };
${id(23)} = {isa = PBXBuildFile; fileRef = ${id(14)}; };
${id(24)} = {isa = PBXBuildFile; fileRef = ${id(15)}; };
${id(25)} = {isa = PBXBuildFile; fileRef = ${id(18)}; };
${id(26)} = {isa = PBXBuildFile; productRef = ${id(43)}; };
${id(1)} = {isa = PBXGroup; children = (${id(2)},${id(3)},${id(16)},${id(18)},); sourceTree = "<group>"; };
${id(2)} = {isa = PBXGroup; children = (${id(10)},${id(11)},); name = Sources; path = $name; sourceTree = "<group>"; };
${id(3)} = {isa = PBXGroup; children = (${id(13)},${id(14)},${id(15)},); name = Resources; path = $name; sourceTree = "<group>"; };
${id(16)} = {isa = PBXGroup; children = (${id(17)},); name = Products; sourceTree = "<group>"; };
${id(17)} = {isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = $name.app; sourceTree = BUILT_PRODUCTS_DIR; };
${id(30)} = {isa = PBXNativeTarget; buildConfigurationList = ${id(38)}; buildPhases = (${id(41)},${id(31)},${id(32)},${id(33)},); buildRules = (); dependencies = (); name = $name; packageProductDependencies = (${id(43)},); productName = $name; productReference = ${id(17)}; productType = "com.apple.product-type.application"; };
${id(31)} = {isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = (${id(20)},${id(21)},); runOnlyForDeploymentPostprocessing = 0; };
${id(32)} = {isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = (${id(23)},${id(24)},); runOnlyForDeploymentPostprocessing = 0; };
${id(33)} = {isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (${id(25)},${id(26)},); runOnlyForDeploymentPostprocessing = 0; };
${id(41)} = {isa = PBXShellScriptBuildPhase; buildActionMask = 2147483647; files = (); inputPaths = (); name = "Build and link KMP framework"; outputPaths = ("$(SRCROOT)/Frameworks/DevImpactSharedEngine.framework"); runOnlyForDeploymentPostprocessing = 0; shellPath = /bin/bash; shellScript = ${pbxString(frameworkBuildScript)}; };
${id(42)} = {isa = XCLocalSwiftPackageReference; relativePath = Packages/DevImpactNativeRuntime; };
${id(43)} = {isa = XCSwiftPackageProductDependency; package = ${id(42)}; productName = DevImpactNativeRuntime; };
${id(34)} = {isa = PBXProject; attributes = {BuildIndependentTargetsInParallel = 1; LastUpgradeCheck = 1600; TargetAttributes = {${id(30)} = {CreatedOnToolsVersion = 16.0; }; }; }; buildConfigurationList = ${id(39)}; compatibilityVersion = "Xcode 14.0"; developmentRegion = en; hasScannedForEncodings = 0; knownRegions = (en,Base,); mainGroup = ${id(1)}; packageReferences = (${id(42)},); productRefGroup = ${id(16)}; targets = (${id(30)},); };
${id(35)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Debug; };
${id(36)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Release; };
${id(37)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = $buildNumber; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Debug; };
${id(40)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = 1; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Release; };
${id(38)} = {isa = XCConfigurationList; buildConfigurations = (${id(37)},${id(40)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
${id(39)} = {isa = XCConfigurationList; buildConfigurations = (${id(35)},${id(36)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
}; rootObject = ${id(34)}; }
""".trimIndent()+"\n"
    }

    private fun pbxString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun sharedScheme(name: String) = """<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
 <BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries>
  <BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES"><BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="00000000000000000000001E" BuildableName="$name.app" BlueprintName="$name" ReferencedContainer="container:$name.xcodeproj"/></BuildActionEntry>
 </BuildActionEntries></BuildAction>
 <TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" shouldUseLaunchSchemeArgsEnv="YES"/>
 <LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" debugServiceExtension="internal" allowLocationSimulation="YES"/>
 <ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"/>
 <AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>
"""
    private fun buildScript(name: String) = """#!/bin/sh
set -eu
cd "$(dirname "$0")"
MODE="${'$'}{1:-simulator}"
case "${'$'}MODE" in
  simulator)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath build/DerivedData CODE_SIGNING_ALLOWED=NO build
    ;;
  device)
    echo "Configure a valid Apple Team, signing identity and provisioning profile in Xcode before a signed device build." >&2
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData build
    ;;
  archive)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData -archivePath "build/$name.xcarchive" archive
    ;;
  *)
    echo "Usage: ./build-ios.sh [simulator|device|archive]" >&2
    exit 2
    ;;
esac
"""
    private fun readme(name: String, bundle: String, orientation: String, hasManifest: Boolean, sourceRoot: String): String {
        val sceneStatus = if (hasManifest) "The main GameObject scene or explicit iOS manifest is converted/copied and loaded. Primitive geometry, hierarchy, transforms, PBR base materials, rigid-body settings, transform keyframes, and audio cues are mapped to the native runtime. Custom scripts, skeletal skinning, cloth, particles, advanced constraints, and complete game-specific input logic still require native/shared adapters." else "No native manifest or scenes/main.scene.json was found. The host starts with an empty default SceneKit scene. Add a scene through the editor and regenerate to include it."
        return """
# $name — iPhone and iPad Xcode project

Bundle identifier: $bundle
Supported devices: iPhone and iPad (TARGETED_DEVICE_FAMILY = 1,2)
Orientation: $orientation
Minimum deployment: iOS 15+
Rendering and physics: SceneKit. Audio: SceneKit and AVFoundation.

Open $name.xcodeproj in Xcode on macOS. Choose an iPhone or iPad simulator and Build. Device signing requires selecting your Apple Development Team in Signing & Capabilities. This generator does not create Apple certificates or provisioning profiles.

This generated host includes the local DevImpactNativeRuntime Swift Package and links the Kotlin Multiplatform DevImpactSharedEngine static framework. Xcode resolves the local package from Packages/DevImpactNativeRuntime. A pre-build phase invokes the Gradle KMP link task for the selected simulator/device architecture, copies the resulting framework into Frameworks, and links it to the app target. Swift imports both modules, creates IosGameSession, forwards touch actions into the shared engine, advances it on SceneKit render frames, and displays score/coins/speed/game-over values from the shared snapshot.

The generated project uses the source repository at: $sourceRoot. Keep that repository available at this path when building, and install Gradle plus Xcode command-line tools on macOS. The KMP framework is rebuilt for the active SDK/configuration; no prebuilt or placeholder framework is committed. $sceneStatus
Run ./build-ios.sh on macOS with Xcode command-line tools installed.
""".trimIndent()+"\n"
    }
}
}speed, gameOver: ${'.ignoresSafeArea()
            VStack(spacing: 10) {
                HStack(spacing: 18) {
                    Label("Score: \(score)", systemImage: "star.fill")
                    Label("Coins: \(coins)", systemImage: "circle.fill")
                    Label(String(format: "Speed: %.1f", speed), systemImage: "speedometer")
                    if gameOver { Text("GAME OVER").bold().foregroundColor(.red) }
                }
                .font(.caption.bold()).padding(12).background(.ultraThinMaterial, in: Capsule())
                Spacer()
                if ads.rewardedEnabled && ads.isReady {
                    Button("Watch ad for reward (+1)") { ads.showRewarded { rewardCount += 1 } }.buttonStyle(.borderedProminent)
                }
                if ads.rewardedInterstitialEnabled && ads.isReady {
                    Button("Watch rewarded interstitial") { ads.showRewardedInterstitial { rewardCount += 1 } }.buttonStyle(.bordered)
                }
                if ads.privacyOptionsRequired {
                    Button("Privacy options") { Task { await ads.showPrivacyOptions() } }.buttonStyle(.bordered)
                }
                if ads.nativeEnabled, let nativeAd = ads.nativeAd {
                    DevImpactNativeAdCard(nativeAd: nativeAd).frame(maxWidth: 520).frame(height: 280)
                }
                if ads.bannerEnabled && ads.isReady {
                    DevImpactBannerView(adUnitID: ads.bannerUnitID).frame(height: 60)
                }
                if rewardCount > 0 { Text("Ad rewards earned: \(rewardCount)").font(.caption2) }
            }.padding(.top, 12).padding(.bottom, 4)
        }
        .task { ads.start() }
        .onChange(of: scenePhase) { phase in
            runtime?.setApplicationActive(phase == .active)
            if phase == .active { ads.showAppOpenIfAvailable() }
        }
        .onChange(of: gameOver) { ended in if ended { ads.showInterstitial() } }
    }
}
struct NativeGameView: UIViewRepresentable {
    @Binding var runtime: DevImpactSceneRuntime?
    @Binding var score: Int
    @Binding var coins: Int
    @Binding var speed: Float
    @Binding var gameOver: Bool
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIView(context: Context) -> SCNView {
        let coordinator = context.coordinator
        let nativeRuntime = coordinator.runtime
        runtime = nativeRuntime
        let view = nativeRuntime.view
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        if let manifest = Bundle.main.url(forResource: "scene", withExtension: "json", subdirectory: "ProjectAssets") {
            do { try nativeRuntime.loadManifest(at: manifest) }
            catch { nativeRuntime.onRuntimeError?(error.localizedDescription) }
        }
        nativeRuntime.onAction = { [weak coordinator] action in
            guard let coordinator else { return }
            coordinator.session.applyAction(action: action)
        }
        nativeRuntime.onEngineHUDUpdate = { newScore, newCoins, newSpeed, isGameOver in
            DispatchQueue.main.async {
                score = newScore
                coins = newCoins
                speed = newSpeed
                gameOver = isGameOver
            }
        }
        nativeRuntime.startEngineLoop { deltaSeconds in
            coordinator.session.updateSnapshotJson(deltaSeconds: deltaSeconds)
        }
        nativeRuntime.setApplicationActive(true)
        return view
    }
    func updateUIView(_ uiView: SCNView, context: Context) {}
    static func dismantleUIView(_ uiView: SCNView, coordinator: Coordinator) {
        coordinator.runtime.stopEngineLoop()
        coordinator.runtime.dispose()
    }
    final class Coordinator {
        let runtime = DevImpactSceneRuntime()
        let session = IosGameSession()
    }
}
""".trimIndent()

    private fun infoPlist(title: String, orientation: String, version: String, adMob: Properties): String {
        val adsEnabled = adMob.getProperty("admob.ios.enabled", "false").toBoolean()
        val testMode = adMob.getProperty("admob.testMode", "true").toBoolean()
        val appId = adMob.getProperty("admob.ios.appId", "").trim().ifBlank { "ca-app-pub-3940256099942544~1458002511" }
        fun enabled(key: String) = adMob.getProperty("admob.ios.$key.enabled", "false").toBoolean()
        fun unit(key: String, testId: String): String = if (testMode) testId else adMob.getProperty("admob.ios.$key.unitId", "").trim()
        val adsPlist = """
<key>GADApplicationIdentifier</key><string>${xml(if (adsEnabled && !testMode) appId else "ca-app-pub-3940256099942544~1458002511")}</string>
<key>DevImpactAdMobEnabled</key><${if (adsEnabled) "true" else "false"}/>
<key>DevImpactAdMobTestMode</key><${if (testMode) "true" else "false"}/>
<key>DevImpactAdMobBannerEnabled</key><${if (enabled("banner")) "true" else "false"}/>
<key>DevImpactAdMobBannerUnitId</key><string>${xml(unit("banner", "ca-app-pub-3940256099942544/2435281174"))}</string>
<key>DevImpactAdMobInterstitialEnabled</key><${if (enabled("interstitial")) "true" else "false"}/>
<key>DevImpactAdMobInterstitialUnitId</key><string>${xml(unit("interstitial", "ca-app-pub-3940256099942544/4411468910"))}</string>
<key>DevImpactAdMobRewardedEnabled</key><${if (enabled("rewarded")) "true" else "false"}/>
<key>DevImpactAdMobRewardedUnitId</key><string>${xml(unit("rewarded", "ca-app-pub-3940256099942544/1712485313"))}</string>
<key>DevImpactAdMobRewardedInterstitialEnabled</key><${if (enabled("rewardedInterstitial")) "true" else "false"}/>
<key>DevImpactAdMobRewardedInterstitialUnitId</key><string>${xml(unit("rewardedInterstitial", "ca-app-pub-3940256099942544/6978759866"))}</string>
<key>DevImpactAdMobAppOpenEnabled</key><${if (enabled("appOpen")) "true" else "false"}/>
<key>DevImpactAdMobAppOpenUnitId</key><string>${xml(unit("appOpen", "ca-app-pub-3940256099942544/5575463023"))}</string>
<key>DevImpactAdMobNativeEnabled</key><${if (enabled("native")) "true" else "false"}/>
<key>DevImpactAdMobNativeUnitId</key><string>${xml(unit("native", "ca-app-pub-3940256099942544/3986624511"))}</string>
<key>SKAdNetworkItems</key><array><dict><key>SKAdNetworkIdentifier</key><string>cstr6suwn9.skadnetwork</string></dict></array>
""".trimIndent()
        val phone = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        val pad = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationPortraitUpsideDown</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleDisplayName</key><string>${xml(title)}</string>
<key>CFBundleExecutable</key><string>$(EXECUTABLE_NAME)</string>
<key>CFBundleIdentifier</key><string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>CFBundleName</key><string>$(PRODUCT_NAME)</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>1</string>
$adsPlist
<key>LSRequiresIPhoneOS</key><true/>
<key>MinimumOSVersion</key><string>15.0</string>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
<key>UILaunchScreen</key><dict/>
<key>UIApplicationSupportsIndirectInputEvents</key><true/>
<key>UISupportedInterfaceOrientations</key><array>$phone</array>
<key>UISupportedInterfaceOrientations~ipad</key><array>$pad</array>
<key>UIRequiresFullScreen</key><false/>
</dict></plist>
"""
    }
    private fun xml(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")

    private fun pbx(name: String, bundle: String, version: String, sourceRoot: String, buildNumber: Int): String {
        val ids = (1..50).associateWith { "%024X".format(it) }
        fun id(n: Int) = ids.getValue(n)
        val refs = listOf(10 to "App.swift",11 to "ContentView.swift",13 to "Info.plist",14 to "Assets.xcassets",15 to "ProjectAssets",18 to "DevImpactSharedEngine.framework").joinToString("\n") { (n,p) ->
            val type = when(p) { "Info.plist" -> "text.plist.xml"; "Assets.xcassets" -> "folder.assetcatalog"; "ProjectAssets" -> "folder"; "DevImpactSharedEngine.framework" -> "wrapper.framework"; else -> "sourcecode.swift" }
            val path = if (n == 18) "Frameworks/$p" else p
            "${id(n)} = {isa = PBXFileReference; lastKnownFileType = $type; path = $path; sourceTree = \"<group>\"; };"
        }
        val frameworkBuildScript = """
set -euo pipefail
ROOT="${'$'}DEVIMPACT_SOURCE_ROOT"
if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle is required to build the DevImpactSharedEngine KMP framework." >&2
  exit 1
fi
case "${'$'}PLATFORM_NAME" in
  iphonesimulator)
    if [[ " ${'$'}ARCHS " == *" arm64 "* ]]; then TARGET=iosSimulatorArm64; else TARGET=iosX64; fi
    ;;
  iphoneos) TARGET=iosArm64 ;;
  *) echo "Unsupported Apple platform: ${'$'}PLATFORM_NAME" >&2; exit 1 ;;
esac
case "${'$'}CONFIGURATION" in Debug) GRADLE_CONFIGURATION=debug ;; Release) GRADLE_CONFIGURATION=release ;; *) echo "Unsupported configuration: ${'$'}CONFIGURATION" >&2; exit 1 ;; esac
(cd "${'$'}ROOT" && gradle ":ios-runtime:link${'$'}{CONFIGURATION}Framework${'$'}TARGET")
SOURCE_FRAMEWORK="${'$'}ROOT/ios-runtime/build/bin/${'$'}TARGET/${'$'}{GRADLE_CONFIGURATION}Framework/DevImpactSharedEngine.framework"
DEST_FRAMEWORK="${'$'}SRCROOT/Frameworks/DevImpactSharedEngine.framework"
if [[ ! -d "${'$'}SOURCE_FRAMEWORK" ]]; then echo "KMP framework output not found: ${'$'}SOURCE_FRAMEWORK" >&2; exit 1; fi
rm -rf "${'$'}DEST_FRAMEWORK"
mkdir -p "$(dirname "${'$'}DEST_FRAMEWORK")"
ditto "${'$'}SOURCE_FRAMEWORK" "${'$'}DEST_FRAMEWORK"
echo "Linked KMP framework for ${'$'}TARGET (${'$'}CONFIGURATION)."
""".trimIndent()
        return """
// !$*UTF8*$!
{ archiveVersion = 1; classes = {}; objectVersion = 56; objects = {
$refs
${id(20)} = {isa = PBXBuildFile; fileRef = ${id(10)}; };
${id(21)} = {isa = PBXBuildFile; fileRef = ${id(11)}; };
${id(23)} = {isa = PBXBuildFile; fileRef = ${id(14)}; };
${id(24)} = {isa = PBXBuildFile; fileRef = ${id(15)}; };
${id(25)} = {isa = PBXBuildFile; fileRef = ${id(18)}; };
${id(26)} = {isa = PBXBuildFile; productRef = ${id(43)}; };
${id(1)} = {isa = PBXGroup; children = (${id(2)},${id(3)},${id(16)},${id(18)},); sourceTree = "<group>"; };
${id(2)} = {isa = PBXGroup; children = (${id(10)},${id(11)},); name = Sources; path = $name; sourceTree = "<group>"; };
${id(3)} = {isa = PBXGroup; children = (${id(13)},${id(14)},${id(15)},); name = Resources; path = $name; sourceTree = "<group>"; };
${id(16)} = {isa = PBXGroup; children = (${id(17)},); name = Products; sourceTree = "<group>"; };
${id(17)} = {isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = $name.app; sourceTree = BUILT_PRODUCTS_DIR; };
${id(30)} = {isa = PBXNativeTarget; buildConfigurationList = ${id(38)}; buildPhases = (${id(41)},${id(31)},${id(32)},${id(33)},); buildRules = (); dependencies = (); name = $name; packageProductDependencies = (${id(43)},); productName = $name; productReference = ${id(17)}; productType = "com.apple.product-type.application"; };
${id(31)} = {isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = (${id(20)},${id(21)},); runOnlyForDeploymentPostprocessing = 0; };
${id(32)} = {isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = (${id(23)},${id(24)},); runOnlyForDeploymentPostprocessing = 0; };
${id(33)} = {isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (${id(25)},${id(26)},); runOnlyForDeploymentPostprocessing = 0; };
${id(41)} = {isa = PBXShellScriptBuildPhase; buildActionMask = 2147483647; files = (); inputPaths = (); name = "Build and link KMP framework"; outputPaths = ("$(SRCROOT)/Frameworks/DevImpactSharedEngine.framework"); runOnlyForDeploymentPostprocessing = 0; shellPath = /bin/bash; shellScript = ${pbxString(frameworkBuildScript)}; };
${id(42)} = {isa = XCLocalSwiftPackageReference; relativePath = Packages/DevImpactNativeRuntime; };
${id(43)} = {isa = XCSwiftPackageProductDependency; package = ${id(42)}; productName = DevImpactNativeRuntime; };
${id(34)} = {isa = PBXProject; attributes = {BuildIndependentTargetsInParallel = 1; LastUpgradeCheck = 1600; TargetAttributes = {${id(30)} = {CreatedOnToolsVersion = 16.0; }; }; }; buildConfigurationList = ${id(39)}; compatibilityVersion = "Xcode 14.0"; developmentRegion = en; hasScannedForEncodings = 0; knownRegions = (en,Base,); mainGroup = ${id(1)}; packageReferences = (${id(42)},); productRefGroup = ${id(16)}; targets = (${id(30)},); };
${id(35)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Debug; };
${id(36)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Release; };
${id(37)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = $buildNumber; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Debug; };
${id(40)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = 1; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Release; };
${id(38)} = {isa = XCConfigurationList; buildConfigurations = (${id(37)},${id(40)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
${id(39)} = {isa = XCConfigurationList; buildConfigurations = (${id(35)},${id(36)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
}; rootObject = ${id(34)}; }
""".trimIndent()+"\n"
    }

    private fun pbxString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun sharedScheme(name: String) = """<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
 <BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries>
  <BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES"><BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="00000000000000000000001E" BuildableName="$name.app" BlueprintName="$name" ReferencedContainer="container:$name.xcodeproj"/></BuildActionEntry>
 </BuildActionEntries></BuildAction>
 <TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" shouldUseLaunchSchemeArgsEnv="YES"/>
 <LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" debugServiceExtension="internal" allowLocationSimulation="YES"/>
 <ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"/>
 <AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>
"""
    private fun buildScript(name: String) = """#!/bin/sh
set -eu
cd "$(dirname "$0")"
MODE="${'$'}{1:-simulator}"
case "${'$'}MODE" in
  simulator)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath build/DerivedData CODE_SIGNING_ALLOWED=NO build
    ;;
  device)
    echo "Configure a valid Apple Team, signing identity and provisioning profile in Xcode before a signed device build." >&2
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData build
    ;;
  archive)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData -archivePath "build/$name.xcarchive" archive
    ;;
  *)
    echo "Usage: ./build-ios.sh [simulator|device|archive]" >&2
    exit 2
    ;;
esac
"""
    private fun readme(name: String, bundle: String, orientation: String, hasManifest: Boolean, sourceRoot: String): String {
        val sceneStatus = if (hasManifest) "The main GameObject scene or explicit iOS manifest is converted/copied and loaded. Primitive geometry, hierarchy, transforms, PBR base materials, rigid-body settings, transform keyframes, and audio cues are mapped to the native runtime. Custom scripts, skeletal skinning, cloth, particles, advanced constraints, and complete game-specific input logic still require native/shared adapters." else "No native manifest or scenes/main.scene.json was found. The host starts with an empty default SceneKit scene. Add a scene through the editor and regenerate to include it."
        return """
# $name — iPhone and iPad Xcode project

Bundle identifier: $bundle
Supported devices: iPhone and iPad (TARGETED_DEVICE_FAMILY = 1,2)
Orientation: $orientation
Minimum deployment: iOS 15+
Rendering and physics: SceneKit. Audio: SceneKit and AVFoundation.

Open $name.xcodeproj in Xcode on macOS. Choose an iPhone or iPad simulator and Build. Device signing requires selecting your Apple Development Team in Signing & Capabilities. This generator does not create Apple certificates or provisioning profiles.

This generated host includes the local DevImpactNativeRuntime Swift Package and links the Kotlin Multiplatform DevImpactSharedEngine static framework. Xcode resolves the local package from Packages/DevImpactNativeRuntime. A pre-build phase invokes the Gradle KMP link task for the selected simulator/device architecture, copies the resulting framework into Frameworks, and links it to the app target. Swift imports both modules, creates IosGameSession, forwards touch actions into the shared engine, advances it on SceneKit render frames, and displays score/coins/speed/game-over values from the shared snapshot.

The generated project uses the source repository at: $sourceRoot. Keep that repository available at this path when building, and install Gradle plus Xcode command-line tools on macOS. The KMP framework is rebuilt for the active SDK/configuration; no prebuilt or placeholder framework is committed. $sceneStatus
Run ./build-ios.sh on macOS with Xcode command-line tools installed.
""".trimIndent()+"\n"
    }
}
}gameOver).ignoresSafeArea()
            VStack(spacing: 10) {
                HStack(spacing: 18) {
                    Label("Score: \(score)", systemImage: "star.fill")
                    Label("Coins: \(coins)", systemImage: "circle.fill")
                    Label(String(format: "Speed: %.1f", speed), systemImage: "speedometer")
                    if gameOver { Text("GAME OVER").bold().foregroundColor(.red) }
                }
                .font(.caption.bold()).padding(12).background(.ultraThinMaterial, in: Capsule())
                Spacer()
                if ads.rewardedEnabled && ads.isReady {
                    Button("Watch ad for reward (+1)") { ads.showRewarded { rewardCount += 1 } }.buttonStyle(.borderedProminent)
                }
                if ads.rewardedInterstitialEnabled && ads.isReady {
                    Button("Watch rewarded interstitial") { ads.showRewardedInterstitial { rewardCount += 1 } }.buttonStyle(.bordered)
                }
                if ads.privacyOptionsRequired {
                    Button("Privacy options") { Task { await ads.showPrivacyOptions() } }.buttonStyle(.bordered)
                }
                if ads.nativeEnabled, let nativeAd = ads.nativeAd {
                    DevImpactNativeAdCard(nativeAd: nativeAd).frame(maxWidth: 520).frame(height: 280)
                }
                if ads.bannerEnabled && ads.isReady {
                    DevImpactBannerView(adUnitID: ads.bannerUnitID).frame(height: 60)
                }
                if rewardCount > 0 { Text("Ad rewards earned: \(rewardCount)").font(.caption2) }
            }.padding(.top, 12).padding(.bottom, 4)
        }
        .task { ads.start() }
        .onChange(of: scenePhase) { phase in
            runtime?.setApplicationActive(phase == .active)
            if phase == .active { ads.showAppOpenIfAvailable() }
        }
        .onChange(of: gameOver) { ended in if ended { ads.showInterstitial() } }
    }
}
struct NativeGameView: UIViewRepresentable {
    @Binding var runtime: DevImpactSceneRuntime?
    @Binding var score: Int
    @Binding var coins: Int
    @Binding var speed: Float
    @Binding var gameOver: Bool
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIView(context: Context) -> SCNView {
        let coordinator = context.coordinator
        let nativeRuntime = coordinator.runtime
        runtime = nativeRuntime
        let view = nativeRuntime.view
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        if let manifest = Bundle.main.url(forResource: "scene", withExtension: "json", subdirectory: "ProjectAssets") {
            do { try nativeRuntime.loadManifest(at: manifest) }
            catch { nativeRuntime.onRuntimeError?(error.localizedDescription) }
        }
        nativeRuntime.onAction = { [weak coordinator] action in
            guard let coordinator else { return }
            coordinator.session.applyAction(action: action)
        }
        nativeRuntime.onEngineHUDUpdate = { newScore, newCoins, newSpeed, isGameOver in
            DispatchQueue.main.async {
                score = newScore
                coins = newCoins
                speed = newSpeed
                gameOver = isGameOver
            }
        }
        nativeRuntime.startEngineLoop { deltaSeconds in
            coordinator.session.updateSnapshotJson(deltaSeconds: deltaSeconds)
        }
        nativeRuntime.setApplicationActive(true)
        return view
    }
    func updateUIView(_ uiView: SCNView, context: Context) {}
    static func dismantleUIView(_ uiView: SCNView, coordinator: Coordinator) {
        coordinator.runtime.stopEngineLoop()
        coordinator.runtime.dispose()
    }
    final class Coordinator {
        let runtime = DevImpactSceneRuntime()
        let session = IosGameSession()
    }
}
""".trimIndent()

    private fun infoPlist(title: String, orientation: String, version: String, adMob: Properties): String {
        val adsEnabled = adMob.getProperty("admob.ios.enabled", "false").toBoolean()
        val testMode = adMob.getProperty("admob.testMode", "true").toBoolean()
        val appId = adMob.getProperty("admob.ios.appId", "").trim().ifBlank { "ca-app-pub-3940256099942544~1458002511" }
        fun enabled(key: String) = adMob.getProperty("admob.ios.$key.enabled", "false").toBoolean()
        fun unit(key: String, testId: String): String = if (testMode) testId else adMob.getProperty("admob.ios.$key.unitId", "").trim()
        val adsPlist = """
<key>GADApplicationIdentifier</key><string>${xml(if (adsEnabled && !testMode) appId else "ca-app-pub-3940256099942544~1458002511")}</string>
<key>DevImpactAdMobEnabled</key><${if (adsEnabled) "true" else "false"}/>
<key>DevImpactAdMobTestMode</key><${if (testMode) "true" else "false"}/>
<key>DevImpactAdMobBannerEnabled</key><${if (enabled("banner")) "true" else "false"}/>
<key>DevImpactAdMobBannerUnitId</key><string>${xml(unit("banner", "ca-app-pub-3940256099942544/2435281174"))}</string>
<key>DevImpactAdMobInterstitialEnabled</key><${if (enabled("interstitial")) "true" else "false"}/>
<key>DevImpactAdMobInterstitialUnitId</key><string>${xml(unit("interstitial", "ca-app-pub-3940256099942544/4411468910"))}</string>
<key>DevImpactAdMobRewardedEnabled</key><${if (enabled("rewarded")) "true" else "false"}/>
<key>DevImpactAdMobRewardedUnitId</key><string>${xml(unit("rewarded", "ca-app-pub-3940256099942544/1712485313"))}</string>
<key>DevImpactAdMobRewardedInterstitialEnabled</key><${if (enabled("rewardedInterstitial")) "true" else "false"}/>
<key>DevImpactAdMobRewardedInterstitialUnitId</key><string>${xml(unit("rewardedInterstitial", "ca-app-pub-3940256099942544/6978759866"))}</string>
<key>DevImpactAdMobAppOpenEnabled</key><${if (enabled("appOpen")) "true" else "false"}/>
<key>DevImpactAdMobAppOpenUnitId</key><string>${xml(unit("appOpen", "ca-app-pub-3940256099942544/5575463023"))}</string>
<key>DevImpactAdMobNativeEnabled</key><${if (enabled("native")) "true" else "false"}/>
<key>DevImpactAdMobNativeUnitId</key><string>${xml(unit("native", "ca-app-pub-3940256099942544/3986624511"))}</string>
<key>SKAdNetworkItems</key><array><dict><key>SKAdNetworkIdentifier</key><string>cstr6suwn9.skadnetwork</string></dict></array>
""".trimIndent()
        val phone = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        val pad = when(orientation) {
            "portrait" -> "<string>UIInterfaceOrientationPortrait</string>"
            "landscape" -> "<string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
            else -> "<string>UIInterfaceOrientationPortrait</string><string>UIInterfaceOrientationPortraitUpsideDown</string><string>UIInterfaceOrientationLandscapeLeft</string><string>UIInterfaceOrientationLandscapeRight</string>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleDisplayName</key><string>${xml(title)}</string>
<key>CFBundleExecutable</key><string>$(EXECUTABLE_NAME)</string>
<key>CFBundleIdentifier</key><string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>CFBundleName</key><string>$(PRODUCT_NAME)</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>1</string>
$adsPlist
<key>LSRequiresIPhoneOS</key><true/>
<key>MinimumOSVersion</key><string>15.0</string>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
<key>UILaunchScreen</key><dict/>
<key>UIApplicationSupportsIndirectInputEvents</key><true/>
<key>UISupportedInterfaceOrientations</key><array>$phone</array>
<key>UISupportedInterfaceOrientations~ipad</key><array>$pad</array>
<key>UIRequiresFullScreen</key><false/>
</dict></plist>
"""
    }
    private fun xml(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")

    private fun pbx(name: String, bundle: String, version: String, sourceRoot: String, buildNumber: Int): String {
        val ids = (1..50).associateWith { "%024X".format(it) }
        fun id(n: Int) = ids.getValue(n)
        val refs = listOf(10 to "App.swift",11 to "ContentView.swift",13 to "Info.plist",14 to "Assets.xcassets",15 to "ProjectAssets",18 to "DevImpactSharedEngine.framework").joinToString("\n") { (n,p) ->
            val type = when(p) { "Info.plist" -> "text.plist.xml"; "Assets.xcassets" -> "folder.assetcatalog"; "ProjectAssets" -> "folder"; "DevImpactSharedEngine.framework" -> "wrapper.framework"; else -> "sourcecode.swift" }
            val path = if (n == 18) "Frameworks/$p" else p
            "${id(n)} = {isa = PBXFileReference; lastKnownFileType = $type; path = $path; sourceTree = \"<group>\"; };"
        }
        val frameworkBuildScript = """
set -euo pipefail
ROOT="${'$'}DEVIMPACT_SOURCE_ROOT"
if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle is required to build the DevImpactSharedEngine KMP framework." >&2
  exit 1
fi
case "${'$'}PLATFORM_NAME" in
  iphonesimulator)
    if [[ " ${'$'}ARCHS " == *" arm64 "* ]]; then TARGET=iosSimulatorArm64; else TARGET=iosX64; fi
    ;;
  iphoneos) TARGET=iosArm64 ;;
  *) echo "Unsupported Apple platform: ${'$'}PLATFORM_NAME" >&2; exit 1 ;;
esac
case "${'$'}CONFIGURATION" in Debug) GRADLE_CONFIGURATION=debug ;; Release) GRADLE_CONFIGURATION=release ;; *) echo "Unsupported configuration: ${'$'}CONFIGURATION" >&2; exit 1 ;; esac
(cd "${'$'}ROOT" && gradle ":ios-runtime:link${'$'}{CONFIGURATION}Framework${'$'}TARGET")
SOURCE_FRAMEWORK="${'$'}ROOT/ios-runtime/build/bin/${'$'}TARGET/${'$'}{GRADLE_CONFIGURATION}Framework/DevImpactSharedEngine.framework"
DEST_FRAMEWORK="${'$'}SRCROOT/Frameworks/DevImpactSharedEngine.framework"
if [[ ! -d "${'$'}SOURCE_FRAMEWORK" ]]; then echo "KMP framework output not found: ${'$'}SOURCE_FRAMEWORK" >&2; exit 1; fi
rm -rf "${'$'}DEST_FRAMEWORK"
mkdir -p "$(dirname "${'$'}DEST_FRAMEWORK")"
ditto "${'$'}SOURCE_FRAMEWORK" "${'$'}DEST_FRAMEWORK"
echo "Linked KMP framework for ${'$'}TARGET (${'$'}CONFIGURATION)."
""".trimIndent()
        return """
// !$*UTF8*$!
{ archiveVersion = 1; classes = {}; objectVersion = 56; objects = {
$refs
${id(20)} = {isa = PBXBuildFile; fileRef = ${id(10)}; };
${id(21)} = {isa = PBXBuildFile; fileRef = ${id(11)}; };
${id(23)} = {isa = PBXBuildFile; fileRef = ${id(14)}; };
${id(24)} = {isa = PBXBuildFile; fileRef = ${id(15)}; };
${id(25)} = {isa = PBXBuildFile; fileRef = ${id(18)}; };
${id(26)} = {isa = PBXBuildFile; productRef = ${id(43)}; };
${id(1)} = {isa = PBXGroup; children = (${id(2)},${id(3)},${id(16)},${id(18)},); sourceTree = "<group>"; };
${id(2)} = {isa = PBXGroup; children = (${id(10)},${id(11)},); name = Sources; path = $name; sourceTree = "<group>"; };
${id(3)} = {isa = PBXGroup; children = (${id(13)},${id(14)},${id(15)},); name = Resources; path = $name; sourceTree = "<group>"; };
${id(16)} = {isa = PBXGroup; children = (${id(17)},); name = Products; sourceTree = "<group>"; };
${id(17)} = {isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = $name.app; sourceTree = BUILT_PRODUCTS_DIR; };
${id(30)} = {isa = PBXNativeTarget; buildConfigurationList = ${id(38)}; buildPhases = (${id(41)},${id(31)},${id(32)},${id(33)},); buildRules = (); dependencies = (); name = $name; packageProductDependencies = (${id(43)},); productName = $name; productReference = ${id(17)}; productType = "com.apple.product-type.application"; };
${id(31)} = {isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = (${id(20)},${id(21)},); runOnlyForDeploymentPostprocessing = 0; };
${id(32)} = {isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = (${id(23)},${id(24)},); runOnlyForDeploymentPostprocessing = 0; };
${id(33)} = {isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (${id(25)},${id(26)},); runOnlyForDeploymentPostprocessing = 0; };
${id(41)} = {isa = PBXShellScriptBuildPhase; buildActionMask = 2147483647; files = (); inputPaths = (); name = "Build and link KMP framework"; outputPaths = ("$(SRCROOT)/Frameworks/DevImpactSharedEngine.framework"); runOnlyForDeploymentPostprocessing = 0; shellPath = /bin/bash; shellScript = ${pbxString(frameworkBuildScript)}; };
${id(42)} = {isa = XCLocalSwiftPackageReference; relativePath = Packages/DevImpactNativeRuntime; };
${id(43)} = {isa = XCSwiftPackageProductDependency; package = ${id(42)}; productName = DevImpactNativeRuntime; };
${id(34)} = {isa = PBXProject; attributes = {BuildIndependentTargetsInParallel = 1; LastUpgradeCheck = 1600; TargetAttributes = {${id(30)} = {CreatedOnToolsVersion = 16.0; }; }; }; buildConfigurationList = ${id(39)}; compatibilityVersion = "Xcode 14.0"; developmentRegion = en; hasScannedForEncodings = 0; knownRegions = (en,Base,); mainGroup = ${id(1)}; packageReferences = (${id(42)},); productRefGroup = ${id(16)}; targets = (${id(30)},); };
${id(35)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Debug; };
${id(36)} = {isa = XCBuildConfiguration; buildSettings = {IPHONEOS_DEPLOYMENT_TARGET = 15.0; SDKROOT = iphoneos; }; name = Release; };
${id(37)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = $buildNumber; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Debug; };
${id(40)} = {isa = XCBuildConfiguration; buildSettings = {ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon; CODE_SIGN_STYLE = Automatic; CURRENT_PROJECT_VERSION = 1; DEVIMPACT_SOURCE_ROOT = ${pbxString(sourceRoot)}; FRAMEWORK_SEARCH_PATHS = "$(inherited) $(SRCROOT)/Frameworks"; GENERATE_INFOPLIST_FILE = NO; INFOPLIST_FILE = $name/Info.plist; IPHONEOS_DEPLOYMENT_TARGET = 15.0; MARKETING_VERSION = $version; PRODUCT_BUNDLE_IDENTIFIER = $bundle; PRODUCT_NAME = "$(TARGET_NAME)"; SWIFT_VERSION = 5.0; TARGETED_DEVICE_FAMILY = "1,2"; SUPPORTED_PLATFORMS = "iphoneos iphonesimulator"; SUPPORTS_MACCATALYST = NO; }; name = Release; };
${id(38)} = {isa = XCConfigurationList; buildConfigurations = (${id(37)},${id(40)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
${id(39)} = {isa = XCConfigurationList; buildConfigurations = (${id(35)},${id(36)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release; };
}; rootObject = ${id(34)}; }
""".trimIndent()+"\n"
    }

    private fun pbxString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun sharedScheme(name: String) = """<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
 <BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries>
  <BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES"><BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="00000000000000000000001E" BuildableName="$name.app" BlueprintName="$name" ReferencedContainer="container:$name.xcodeproj"/></BuildActionEntry>
 </BuildActionEntries></BuildAction>
 <TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" shouldUseLaunchSchemeArgsEnv="YES"/>
 <LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" debugServiceExtension="internal" allowLocationSimulation="YES"/>
 <ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"/>
 <AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>
"""
    private fun buildScript(name: String) = """#!/bin/sh
set -eu
cd "$(dirname "$0")"
MODE="${'$'}{1:-simulator}"
case "${'$'}MODE" in
  simulator)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath build/DerivedData CODE_SIGNING_ALLOWED=NO build
    ;;
  device)
    echo "Configure a valid Apple Team, signing identity and provisioning profile in Xcode before a signed device build." >&2
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData build
    ;;
  archive)
    xcodebuild -project "$name.xcodeproj" -scheme "$name" -configuration Release -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData -archivePath "build/$name.xcarchive" archive
    ;;
  *)
    echo "Usage: ./build-ios.sh [simulator|device|archive]" >&2
    exit 2
    ;;
esac
"""
    private fun readme(name: String, bundle: String, orientation: String, hasManifest: Boolean, sourceRoot: String): String {
        val sceneStatus = if (hasManifest) "The main GameObject scene or explicit iOS manifest is converted/copied and loaded. Primitive geometry, hierarchy, transforms, PBR base materials, rigid-body settings, transform keyframes, and audio cues are mapped to the native runtime. Custom scripts, skeletal skinning, cloth, particles, advanced constraints, and complete game-specific input logic still require native/shared adapters." else "No native manifest or scenes/main.scene.json was found. The host starts with an empty default SceneKit scene. Add a scene through the editor and regenerate to include it."
        return """
# $name — iPhone and iPad Xcode project

Bundle identifier: $bundle
Supported devices: iPhone and iPad (TARGETED_DEVICE_FAMILY = 1,2)
Orientation: $orientation
Minimum deployment: iOS 15+
Rendering and physics: SceneKit. Audio: SceneKit and AVFoundation.

Open $name.xcodeproj in Xcode on macOS. Choose an iPhone or iPad simulator and Build. Device signing requires selecting your Apple Development Team in Signing & Capabilities. This generator does not create Apple certificates or provisioning profiles.

This generated host includes the local DevImpactNativeRuntime Swift Package and links the Kotlin Multiplatform DevImpactSharedEngine static framework. Xcode resolves the local package from Packages/DevImpactNativeRuntime. A pre-build phase invokes the Gradle KMP link task for the selected simulator/device architecture, copies the resulting framework into Frameworks, and links it to the app target. Swift imports both modules, creates IosGameSession, forwards touch actions into the shared engine, advances it on SceneKit render frames, and displays score/coins/speed/game-over values from the shared snapshot.

The generated project uses the source repository at: $sourceRoot. Keep that repository available at this path when building, and install Gradle plus Xcode command-line tools on macOS. The KMP framework is rebuilt for the active SDK/configuration; no prebuilt or placeholder framework is committed. $sceneStatus
Run ./build-ios.sh on macOS with Xcode command-line tools installed.
""".trimIndent()+"\n"
    }
}

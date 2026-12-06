package com.devimpact.gamestudio.core

import java.io.File

data class GenerationReport(val directory:File,val files:List<File>)

object AndroidProjectGenerator {
    fun generate(spec:RunnerProjectSpec,parent:File):GenerationReport {
        require(spec.validate().isEmpty()){spec.validate().joinToString("\n")}
        val folder=spec.title.lowercase().replace(Regex("[^a-z0-9]+"),"-").trim('-').ifBlank{"runner-game"}
        var root=File(parent,folder)
        var suffix=2
        while(root.exists()){root=File(parent,"$folder-$suffix");suffix++}
        val pkg=spec.packageName.replace('.','/')
        val files=mutableListOf<File>()
        fun write(path:String,text:String){val f=File(root,path);f.parentFile?.mkdirs();f.writeText(text.trimIndent()+"\n");files+=f}

        fun copyRuntime(resource: String, path: String) {
            val file = File(root, path)
            file.parentFile?.mkdirs()
            val stream = AndroidProjectGenerator::class.java.getResourceAsStream("/engine-runtime/$resource")
                ?: error("Bundled engine runtime source is missing: $resource")
            stream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
            files += file
        }

        write("settings.gradle.kts","""
            pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
            dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
            rootProject.name = "GeneratedRunner"
            include(":app")
        """)
        write("build.gradle.kts","""
            plugins {
                id("com.android.application") version "8.9.1" apply false
                id("org.jetbrains.kotlin.android") version "2.1.20" apply false
            }
        """)
        write("gradle.properties","org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8\nandroid.useAndroidX=true")
        write("app/build.gradle.kts","""
            plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
            android {
                namespace = "${spec.packageName}"
                compileSdk = 35
                defaultConfig { applicationId = "${spec.packageName}"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "1.0" }
                compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
                kotlinOptions { jvmTarget = "17" }
            }
            val basisuAndroidNatives by configurations.creating
            dependencies {
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
                implementation("com.badlogicgames.gdx:gdx:1.14.2")
                implementation("com.crashinvaders.basisu:basisu-wrapper:1.1.2")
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
            tasks.named("preBuild").configure { dependsOn("extractBasisuAndroidNatives") }
        """)
        write("app/src/main/AndroidManifest.xml","""
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <uses-feature android:glEsVersion="0x00030000" android:required="true" />
                <application android:theme="@android:style/Theme.Material.NoActionBar" android:label="${spec.title.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;")}">
                    <activity android:name=".MainActivity" android:screenOrientation="portrait" android:exported="true">
                        <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
                    </activity>
                </application>
            </manifest>
        """)
        write("app/src/main/java/$pkg/GeneratedGameConfig.kt","""
            package ${spec.packageName}
            object GeneratedGameConfig {
                const val TITLE = "${spec.title.replace("\\","\\\\").replace("\"","\\\"")}"
                const val THEME = "${spec.theme}"
                const val LANES = ${spec.laneCount}
                const val START_SPEED = ${spec.startSpeed}f
                const val PLAYER_COLOR = 0x${spec.player.color.drop(1)}
                const val GROUND_COLOR = 0x${spec.environment.groundColor.drop(1)}
                const val SKY_COLOR = 0x${spec.environment.skyColor.drop(1)}
                val OBSTACLE_IDS = listOf(${spec.obstacles.joinToString { "\" ${it.id} \"" }})
                val OBSTACLE_COLORS = intArrayOf(${spec.obstacles.joinToString { "0x${it.color.drop(1)}" }})
                val OBSTACLE_HEIGHTS = floatArrayOf(${spec.obstacles.joinToString { "${it.height}f" }})
                const val COIN_COLOR = 0x${spec.coin.color.drop(1)}
                const val COIN_RADIUS = ${spec.coin.radius}f
                val ACTIONS = setOf(${spec.actions.joinToString { "\"$it\"" }})
            }
        """)
        write("app/src/main/java/$pkg/MainActivity.kt","""
            package ${spec.packageName}

            import android.app.Activity
            import android.graphics.Color
            import android.os.Bundle
            import android.view.Gravity
            import android.view.MotionEvent
            import android.widget.FrameLayout
            import android.widget.TextView
            import android.opengl.GLSurfaceView
            import com.devimpact.gamestudio.android.RunnerRenderer
            import com.devimpact.gamestudio.core.CameraStyle
            import com.devimpact.gamestudio.core.EndlessRunnerEngine
            import com.devimpact.gamestudio.core.EngineSettings
            import com.devimpact.gamestudio.core.RenderQuality
            import com.devimpact.gamestudio.core.Vec3

            class MainActivity : Activity() {
                private lateinit var engine: EndlessRunnerEngine
                private lateinit var surface: GLSurfaceView
                private lateinit var topHud: TextView

                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    engine = EndlessRunnerEngine(
                        EngineSettings(
                            laneCount = GeneratedGameConfig.LANES,
                            startSpeed = GeneratedGameConfig.START_SPEED,
                            quality = RenderQuality.HIGH,
                            cameraStyle = CameraStyle.CINEMATIC,
                            playerColor = rgb(GeneratedGameConfig.PLAYER_COLOR),
                            groundColor = rgb(GeneratedGameConfig.GROUND_COLOR),
                            skyColor = rgb(GeneratedGameConfig.SKY_COLOR),
                            coinColor = rgb(GeneratedGameConfig.COIN_COLOR),
                            obstacleColor = rgb(GeneratedGameConfig.OBSTACLE_COLORS.first())
                        )
                    )
                    topHud = TextView(this).apply {
                        text = "${spec.title}  •  SCORE 0  •  COINS 0"
                        setTextColor(Color.WHITE)
                        textSize = 16f
                        setPadding(24, 20, 24, 20)
                        setBackgroundColor(0x66081120)
                    }
                    surface = object : GLSurfaceView(this) {
                        private var downX = 0f
                        private var downY = 0f
                        override fun onTouchEvent(event: MotionEvent): Boolean {
                            when (event.action) {
                                MotionEvent.ACTION_DOWN -> {
                                    downX = event.x
                                    downY = event.y
                                    return true
                                }
                                MotionEvent.ACTION_UP -> {
                                    val dx = event.x - downX
                                    val dy = event.y - downY
                                    queueEvent {
                                        if (engine.snapshot().isGameOver) engine.reset()
                                        else if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                                            if (dx < 0f) engine.moveLeft() else engine.moveRight()
                                        } else if (dy < 0f && "jump" in GeneratedGameConfig.ACTIONS) engine.jump()
                                        else if (dy >= 0f && "slide" in GeneratedGameConfig.ACTIONS) engine.slide()
                                    }
                                    return true
                                }
                            }
                            return true
                        }
                    }.apply {
                        setEGLContextClientVersion(3)
                        setRenderer(RunnerRenderer(engine) { frame ->
                            runOnUiThread {
                                topHud.text = if (frame.isGameOver) {
                                    "GAME OVER  •  SCORE ${'$'}{frame.score}  •  SWIPE TO RESTART"
                                } else {
                                    "SCORE ${'$'}{frame.score}  •  COINS ${'$'}{frame.coins}  •  SPEED ${'$'}{"%.1f".format(frame.speed)}"
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}
}{frame.score}  •  SWIPE TO RESTART"
                                } else {
                                    "SCORE ${frame.score}  •  COINS ${frame.coins}  •  SPEED ${"%.1f".format(frame.speed)}"
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}
}{frame.score}  •  COINS ${'
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}
}{frame.score}  •  SWIPE TO RESTART"
                                } else {
                                    "SCORE ${frame.score}  •  COINS ${frame.coins}  •  SPEED ${"%.1f".format(frame.speed)}"
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}
}{frame.coins}  •  SPEED ${'
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}
}{frame.score}  •  SWIPE TO RESTART"
                                } else {
                                    "SCORE ${frame.score}  •  COINS ${frame.coins}  •  SPEED ${"%.1f".format(frame.speed)}"
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}
}{"%.1f".format(frame.speed)}"
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}
}{frame.score}  •  SWIPE TO RESTART"
                                } else {
                                    "SCORE ${frame.score}  •  COINS ${frame.coins}  •  SPEED ${"%.1f".format(frame.speed)}"
                                }
                            }
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    }
                    val root = FrameLayout(this)
                    root.addView(surface, FrameLayout.LayoutParams(-1, -1))
                    root.addView(topHud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                    val bottomHud = TextView(this).apply {
                        text = "SWIPE LEFT / RIGHT TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(12, 14, 12, 18)
                        setBackgroundColor(0x66081120)
                    }
                    root.addView(bottomHud, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    setContentView(root)
                }

                private fun rgb(color: Int) = Vec3(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

                override fun onPause() { super.onPause(); surface.onPause() }
                override fun onResume() { super.onResume(); surface.onResume() }
            }
        """)
        copyRuntime("Engine3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt")
        copyRuntime("Scene3D.kt", "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt")
        copyRuntime("GltfImporter.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt")
        copyRuntime("Ktx2BasisTranscoder.kt", "app/src/main/java/com/devimpact/gamestudio/core/Ktx2BasisTranscoder.kt")
        copyRuntime("GltfSkinning.kt", "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt")
        copyRuntime("RunnerRenderer.kt", "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt")
        write("app/src/main/assets/game-spec.txt", """
            Game: ${spec.title}
            Theme: ${spec.theme}
            Lanes: ${spec.laneCount}
            Starting speed: ${spec.startSpeed}
            Player shape: ${spec.player.shape}
            Player color: ${spec.player.color}
            Player height: ${spec.player.height}
            Ground color: ${spec.environment.groundColor}
            Sky color: ${spec.environment.skyColor}
            Environment props: ${spec.environment.props.joinToString(", ")}
            Obstacles: ${spec.obstacles.joinToString(", ") { it.id }}
            Coin color: ${spec.coin.color}
            Coin radius: ${spec.coin.radius}
            Coin value: ${spec.coin.value}
            Actions: ${spec.actions.joinToString(", ")}
        """)
        // Keep the machine-readable export alongside the human-readable specification.
        write("app/src/main/assets/game-spec.json", RunnerSpecCodec.encode(spec))
        write("assets/player.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 160"><rect x="28" y="8" width="72" height="144" rx="30" fill="${spec.player.color}"/></svg>""")
        write("assets/environment.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 256"><rect width="512" height="256" fill="${spec.environment.skyColor}"/><path d="M0 200H512V256H0Z" fill="${spec.environment.groundColor}"/></svg>""")
        spec.obstacles.forEach { o -> write("assets/obstacles/${o.id.replace(Regex("[^a-zA-Z0-9_-]"),"_")}.svg","""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128"><rect x="8" y="8" width="112" height="112" rx="12" fill="${o.color}"/></svg>""") }
        write("README.md","""
            # ${spec.title}
            Android Studio project scaffold generated from an ordinary-language game description.
            Open this folder in Android Studio with JDK 17 and Android SDK 35.
            Build debug APK: gradle :app:assembleDebug
            Build unsigned release AAB: gradle :app:bundleRelease
            Configure a private signing key before publishing.
            Readable game specification: app/src/main/assets/game-spec.txt.
            SVG files in assets are editable concept art, not rigged 3D models.
            The generated app includes the shared simulation and OpenGL ES 3 renderer sources from the Studio runtime.
        """)
        return GenerationReport(root,files)
    }
}

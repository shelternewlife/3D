package com.devimpact.gamestudio.core

import java.io.File

data class GenerationReport(val directory:File,val files:List<File>)

object AndroidProjectGenerator {
    fun generate(spec:RunnerProjectSpec,parent:File):GenerationReport {
        require(spec.validate().isEmpty()){spec.validate().joinToString("\n")}
        val folder=spec.title.lowercase().replace(Regex("[^a-z0-9]+"),"-").trim('-').ifBlank{"runner-game"}
        val root=File(parent,folder)
        val pkg=spec.packageName.replace('.','/')
        val files=mutableListOf<File>()
        fun write(path:String,text:String){val f=File(root,path);f.parentFile?.mkdirs();f.writeText(text.trimIndent()+"\n");files+=f}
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
        """)
        write("app/src/main/AndroidManifest.xml","""
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application android:theme="@android:style/Theme.Material.NoActionBar" android:label="${spec.title.replace("&","&amp;").replace("<","&lt;")}">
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
            import android.opengl.GLES20
            import android.opengl.GLSurfaceView
            import android.os.Bundle
            import android.view.MotionEvent
            import android.widget.TextView
            import javax.microedition.khronos.egl.EGLConfig
            import javax.microedition.khronos.opengles.GL10

            class MainActivity : Activity() {
                private var lane = GeneratedGameConfig.LANES / 2
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    val view = object : GLSurfaceView(this) {
                        private var downX = 0f
                        override fun onTouchEvent(event: MotionEvent): Boolean {
                            if (event.action == MotionEvent.ACTION_DOWN) { downX = event.x; return true }
                            if (event.action == MotionEvent.ACTION_UP) {
                                lane = (lane + if (event.x < downX) -1 else 1).coerceIn(0, GeneratedGameConfig.LANES - 1)
                                return true
                            }
                            return true
                        }
                    }
                    view.setEGLContextClientVersion(2)
                    view.setRenderer(object : GLSurfaceView.Renderer {
                        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                            val c = GeneratedGameConfig.SKY_COLOR
                            GLES20.glClearColor(((c shr 16) and 255)/255f, ((c shr 8) and 255)/255f, (c and 255)/255f, 1f)
                        }
                        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { GLES20.glViewport(0,0,width,height) }
                        override fun onDrawFrame(gl: GL10?) { GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT) }
                    })
                    setContentView(view)
                }
            }
        """)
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
            The generated MainActivity is currently a renderer bootstrap, not the complete endless-runner gameplay implementation.
        """)
        return GenerationReport(root,files)
    }
}

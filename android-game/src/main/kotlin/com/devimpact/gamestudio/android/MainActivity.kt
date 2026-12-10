package com.devimpact.gamestudio.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.net.URLDecoder
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.app.AlertDialog
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.InputDevice
import android.widget.FrameLayout
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.devimpact.gamestudio.core.EndlessRunnerEngine
import com.devimpact.gamestudio.core.EngineSnapshot
import com.devimpact.gamestudio.core.RuntimeHealthRuntime
import com.devimpact.gamestudio.core.RuntimeLogLevel
import com.devimpact.gamestudio.core.GameDataStore
import com.devimpact.gamestudio.core.GameSaveCompatibilityRuntime
import com.devimpact.gamestudio.core.RunnerProgressCodec
import com.devimpact.gamestudio.core.RunnerProgressData
import com.devimpact.gamestudio.core.CharacterClass
import com.devimpact.gamestudio.core.LivingWorldSimulationRuntime
import com.devimpact.gamestudio.core.WorldPosition
import com.devimpact.gamestudio.core.Profession
import com.devimpact.gamestudio.core.VehicleKind
import com.devimpact.gamestudio.core.VehicleState
import com.devimpact.gamestudio.core.SurvivalManagementPuzzleRuntime
import com.devimpact.gamestudio.core.FacilityState
import com.devimpact.gamestudio.core.FacilityKind
import com.devimpact.gamestudio.core.EmployeeState
import com.devimpact.gamestudio.core.EmployeeRole
import com.devimpact.gamestudio.core.SurvivalRiskKind
import com.devimpact.gamestudio.core.SportsAviationSpaceRuntime
import com.devimpact.gamestudio.core.DiveRhythmRuntime
import com.devimpact.gamestudio.core.CombatPlatformerVrRuntime
import com.devimpact.gamestudio.core.DefenseTowerKind
import com.devimpact.gamestudio.core.SportKind
import com.devimpact.gamestudio.core.FlightWeather
import com.devimpact.gamestudio.core.Vec3
import com.devimpact.gamestudio.core.GameObjectSceneDocument
import com.devimpact.gamestudio.core.GameObjectSceneStore
import kotlin.math.abs

class MainActivity : Activity() {
    private lateinit var surface: GLSurfaceView
    private lateinit var hud: TextView
    private val engine = EndlessRunnerEngine()
    private lateinit var runnerRenderer: RunnerRenderer
    private val importRequestCode = 7312
    private val importFolderRequestCode = 7313
    private val sceneImportRequestCode = 7318
    private val sceneExportRequestCode = 7319
    private val characterPackageImportRequestCode = 7320
    private val characterPackageExportRequestCode = 7321
    private lateinit var activeCharacterPackageFile: java.io.File
    @Volatile private var activeImportedSceneDocument: GameObjectSceneDocument? = null
    private lateinit var platformSceneFile: java.io.File
    private val inputScheme get() = BuildConfig.DEVIMPACT_INPUT_SCHEME.lowercase()
    private val inputSensitivity get() = BuildConfig.DEVIMPACT_INPUT_SENSITIVITY.coerceIn(0.01f, 10f)
    private val invertInputY get() = BuildConfig.DEVIMPACT_INPUT_INVERT_Y
    private val gamepadDeadZone get() = BuildConfig.DEVIMPACT_INPUT_DEAD_ZONE.coerceIn(0f, 0.9f)
    private var lastGamepadHorizontal = 0
    private var lastGamepadVertical = 0
    private lateinit var runtimeHealth: RuntimeHealthRuntime
    private lateinit var gameDataStore: GameDataStore
    private lateinit var livingWorld: LivingWorldSimulationRuntime
    private lateinit var livingWorldSaveFile: java.io.File
    private lateinit var survivalRuntime: SurvivalManagementPuzzleRuntime
    private lateinit var survivalSaveFile: java.io.File
    private lateinit var simulationSuite: SportsAviationSpaceRuntime
    private lateinit var simulationSuiteSaveFile: java.io.File
    private lateinit var diveRhythm: DiveRhythmRuntime
    private lateinit var diveRhythmSaveFile: java.io.File
    private val audioPermissionRequestCode = 7317
    private lateinit var combatRuntime: CombatPlatformerVrRuntime
    private lateinit var combatSaveFile: java.io.File
    private lateinit var sensorManager: SensorManager
    private var lastVrTriggerPressed = false
    private val headPoseListener = object : SensorEventListener {
        private val rotation = FloatArray(9)
        private val orientation = FloatArray(3)
        override fun onSensorChanged(event: SensorEvent) {
            if (!::combatRuntime.isInitialized || event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
            SensorManager.getRotationMatrixFromVector(rotation, event.values)
            SensorManager.getOrientation(rotation, orientation)
            combatRuntime.updateHeadPose(orientation[0], orientation[1], orientation[2], true)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    private var lastWorldTickNanos = 0L
    private var lastWorldSaveNanos = 0L
    private var horrorTone: ToneGenerator? = null
    private val worldSaveExecutor = Executors.newSingleThreadExecutor { task -> Thread(task, "living-world-save").apply { isDaemon = true } }
    private val saveCompatibility = GameSaveCompatibilityRuntime(1, listOf(
        com.devimpact.gamestudio.core.SaveMigrationStep(0, 1, "legacy-runner-progress-v0-to-v1") { it }
    ))
    private var bestScore = 0
    private var highestCoins = 0
    private val backupRequestCode = 7314
    private val restoreRequestCode = 7315
    private val diagnosticsExportRequestCode = 7316
    private lateinit var adMob: AdMobController
    private lateinit var bannerSlot: FrameLayout
    private lateinit var nativeAdSlot: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        platformSceneFile = java.io.File(filesDir, "gplatform-scenes/last.scene.json")
        activeCharacterPackageFile = java.io.File(filesDir, "gplatform-characters/active.gcharacter")
        gameDataStore = GameDataStore(java.io.File(filesDir, "game-data"))
        livingWorldSaveFile = java.io.File(filesDir, "game-data/living-world/world.json")
        livingWorld = LivingWorldSimulationRuntime(seed = BuildConfig.VERSION_CODE.toLong())
        if (livingWorldSaveFile.isFile) runCatching { livingWorld.restore(livingWorldSaveFile) }
        survivalSaveFile = java.io.File(filesDir, "game-data/survival-management/state.json")
        survivalRuntime = SurvivalManagementPuzzleRuntime()
        if (survivalSaveFile.isFile) runCatching { survivalRuntime.restore(survivalSaveFile) }
        simulationSuiteSaveFile = java.io.File(filesDir, "game-data/sports-aviation-space/state.json")
        simulationSuite = SportsAviationSpaceRuntime(seed = BuildConfig.VERSION_CODE.toLong() + 991L)
        if (simulationSuiteSaveFile.isFile) runCatching { simulationSuite.restore(simulationSuiteSaveFile) }
        diveRhythmSaveFile = java.io.File(filesDir, "game-data/dive-rhythm/state.json")
        diveRhythm = DiveRhythmRuntime(seed = BuildConfig.VERSION_CODE.toLong() + 1771L)
        if (diveRhythmSaveFile.isFile) runCatching { diveRhythm.restore(diveRhythmSaveFile) }
        combatSaveFile = java.io.File(filesDir, "game-data/combat-platformer-vr/state.json")
        combatRuntime = CombatPlatformerVrRuntime()
        if (combatSaveFile.isFile) runCatching { combatRuntime.restore(combatSaveFile) }
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        if (livingWorld.snapshot().players.none { it.id == "local-player" }) {
            livingWorld.createCharacter("local-player", "Explorer", CharacterClass.SCOUT)
            livingWorld.acceptQuest("local-player", "first-patrol")
            livingWorld.acceptQuest("local-player", "field-supply")
        }
        horrorTone = ToneGenerator(AudioManager.STREAM_MUSIC, 65)
        loadSavedProgress()
        runtimeHealth = RuntimeHealthRuntime(java.io.File(filesDir, "diagnostics"))
        runtimeHealth.installUncaughtExceptionHandler()
        runtimeHealth.setForeground(true)
        runtimeHealth.startFrameStallWatchdog()
        runtimeHealth.startMemoryWatchdog(heapBudgetBytes = Runtime.getRuntime().maxMemory()) { used, budget ->
            runOnUiThread { hudOrNull()?.text = "MEMORY PRESSURE  ${used / (1024 * 1024)} / ${budget / (1024 * 1024)} MB" }
        }
        runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity created.")
        val deviceProfile = AndroidDevicePerformanceProfile.detect(this)
        surface = object : GLSurfaceView(this) {
            private var downX = 0f
            private var downY = 0f

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (inputScheme != "touch") return true
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = event.x - downX
                        val rawDy = event.y - downY
                        val dy = if (invertInputY) -rawDy else rawDy
                        val threshold = (48f / inputSensitivity).coerceIn(8f, 160f)
                        if (abs(dx) < threshold && abs(dy) < threshold) return true
                        queueEvent {
                            if (engine.snapshot().isGameOver) {
                                if (::adMob.isInitialized) runOnUiThread { adMob.showInterstitial() }
                                engine.reset()
                            } else if (abs(dx) > abs(dy)) {
                                if (dx < 0f) engine.moveLeft() else engine.moveRight()
                            } else if (dy < 0f) {
                                engine.jump()
                            } else {
                                engine.slide()
                            }
                        }
                        return true
                    }
                }
                return true
            }

            override fun onGenericMotionEvent(event: MotionEvent): Boolean {
                if (event.action == MotionEvent.ACTION_MOVE && event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
                    this@MainActivity.updateVrControllerFromMotion(event)
                    if (inputScheme == "gamepad") return handleGamepadMotion(event)
                }
                return super.onGenericMotionEvent(event)
            }
        }.apply {
            setEGLContextClientVersion(3)
            isFocusable = true
            isFocusableInTouchMode = true
            runnerRenderer = RunnerRenderer(
                engine,
                onFrame = { frame: EngineSnapshot ->
                    updateSavedProgress(frame)
                    val now = System.nanoTime()
                    val elapsedHours = if (lastWorldTickNanos == 0L) 0.0 else ((now - lastWorldTickNanos).coerceAtLeast(0L) / 3_600_000_000_000.0).coerceAtMost(0.05)
                    lastWorldTickNanos = now
                    if (elapsedHours > 0.0) { livingWorld.advance(elapsedHours); survivalRuntime.advance(elapsedHours) }
                    livingWorld.recordRunnerMetrics("local-player", frame.score, frame.coins)
                    val worldSnapshot = livingWorld.snapshot()
                    runnerRenderer.updateLivingWorld(worldSnapshot)
                    val player = worldSnapshot.players.firstOrNull { it.id == "local-player" }
                    if (lastWorldSaveNanos == 0L || now - lastWorldSaveNanos >= 30_000_000_000L) {
                        lastWorldSaveNanos = now
                        persistLivingWorld()
                        persistSurvivalManagement()
                        persistSimulationSuite()
                    }
                    runOnUiThread {
                        val worldHud = "  •  LV ${player?.level ?: 1}  •  CREDITS ${player?.credits ?: 0}"
                        hud.text = if (frame.isGameOver) {
                            "GAME OVER  •  SCORE ${frame.score}  •  BEST ${bestScore}  •  SWIPE TO RESTART" + worldHud
                        } else {
                            "SCORE ${frame.score}  •  BEST ${bestScore}  •  COINS ${frame.coins}  •  COIN RECORD ${highestCoins}  •  SPEED ${"%.1f".format(frame.speed)}" + worldHud
                        }
                    }
                },
                onFrameTiming = { timestampNanos, frameTimeNanos ->
                    if (frameTimeNanos > 0L) runtimeHealth.recordFrame(timestampNanos, frameTimeNanos)
                }
            )
            setRenderer(runnerRenderer)
            if (platformSceneFile.isFile) {
                runCatching {
                    val restoredScene = GameObjectSceneStore.readDocument(platformSceneFile)
                    runnerRenderer.setEditorSceneDocument(restoredScene)
                    activeImportedSceneDocument = restoredScene
                    hud.text = "RESTORED SHARED SCENE • ${restoredScene.objects.size} OBJECTS"
                }.onFailure {
                    android.util.Log.w("GPlatformScene", "Saved editor scene could not be restored: ${it.message}")
                }
            }
            setShadowMapResolution(deviceProfile.shadowMapResolution)
            setTargetFrameRate(deviceProfile.targetFrameRate)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            requestFocus()
        }

        hud = TextView(this).apply {
            text = "SCORE 0     COINS 0     SWIPE TO MOVE"
            setTextColor(Color.WHITE)
            textSize = if (deviceProfile.screenWidthDp < 360) 13f else if (deviceProfile.screenWidthDp >= 600) 18f else 15f
            setPadding(22, 18, 22, 18)
            setBackgroundColor(0x77081120)
        }
        val controls = TextView(this).apply {
            text = when (inputScheme) {
                "keyboard" -> "KEYBOARD: A / LEFT  •  D / RIGHT  •  W / SPACE TO JUMP  •  S / DOWN TO SLIDE"
                "gamepad" -> "GAMEPAD: LEFT STICK / D-PAD TO MOVE  •  UP TO JUMP  •  DOWN TO SLIDE"
                else -> "SWIPE LEFT / RIGHT TO MOVE     UP TO JUMP     DOWN TO SLIDE"
            }
            setTextColor(Color.WHITE)
            textSize = if (deviceProfile.screenWidthDp < 360) 9f else if (deviceProfile.screenWidthDp >= 600) 13f else 11f
            gravity = Gravity.CENTER
            setPadding(12, 14, 12, 18)
            setBackgroundColor(0x77081120)
        }
        val worldButton = Button(this).apply {
            text = "LIVING WORLD SYSTEMS"
            setOnClickListener { showLivingWorldMenu() }
        }
        val survivalButton = Button(this).apply {
            text = "SURVIVAL • INSTITUTIONS • PUZZLES"
            setOnClickListener { showSurvivalManagementMenu() }
        }
        val sportsButton = Button(this).apply { text = "SPORTS • MATCH SIMULATOR"; setOnClickListener { showSportsMenu() } }
        val aviationButton = Button(this).apply { text = "AIRCRAFT • FLIGHT SIMULATOR"; setOnClickListener { showAviationMenu() } }
        val spaceButton = Button(this).apply { text = "SPACE • ORBITAL EXPLORATION"; setOnClickListener { showSpaceMenu() } }
        val importButton = Button(this).apply {
            text = "IMPORT GLB"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "model/gltf-binary"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("model/gltf-binary", "application/octet-stream", "*/*"))
                }
                startActivityForResult(intent, importRequestCode)
            }
        }
        val importSceneButton = Button(this).apply {
            text = "SCENE IN"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "*/*"))
                }
                startActivityForResult(intent, sceneImportRequestCode)
            }
        }
        val exportSceneButton = Button(this).apply {
            text = "SCENE OUT"
            setOnClickListener {
                if (activeImportedSceneDocument == null) {
                    android.widget.Toast.makeText(this@MainActivity, "Import a GPlatform scene before exporting it.", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                        putExtra(Intent.EXTRA_TITLE, "gplatform-scene.scene.json")
                    }
                    startActivityForResult(intent, sceneExportRequestCode)
                }
            }
        }
        val importCharacterPackageButton = Button(this).apply {
            text = "CHARACTER IN"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/zip", "*/*"))
                }
                startActivityForResult(intent, characterPackageImportRequestCode)
            }
        }
        val exportCharacterPackageButton = Button(this).apply {
            text = "CHARACTER OUT"
            setOnClickListener {
                if (!activeCharacterPackageFile.isFile) {
                    android.widget.Toast.makeText(this@MainActivity, "Import a .gcharacter package first.", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, "character.gcharacter")
                    }
                    startActivityForResult(intent, characterPackageExportRequestCode)
                }
            }
        }
        val backupButton = Button(this).apply {
            text = "BACK UP GAME DATA"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, "GPlatform-game-data-backup.zip")
                }
                startActivityForResult(intent, backupRequestCode)
            }
        }
        val diagnosticsButton = Button(this).apply {
            text = "EXPORT DIAGNOSTICS"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, "GPlatform-runtime-diagnostics.txt")
                }
                startActivityForResult(intent, diagnosticsExportRequestCode)
            }
        }
        val restoreButton = Button(this).apply {
            text = "RESTORE GAME DATA"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream", "*/*"))
                }
                startActivityForResult(intent, restoreRequestCode)
            }
        }
        val importFolderButton = Button(this).apply {
            text = "IMPORT GLTF FOLDER"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                startActivityForResult(intent, importFolderRequestCode)
            }
        }
        bannerSlot = FrameLayout(this).apply { visibility = android.view.View.GONE }
        nativeAdSlot = FrameLayout(this).apply { visibility = android.view.View.GONE }
        val privacyButton = Button(this).apply { text = "PRIVACY OPTIONS"; visibility = if (BuildConfig.ADMOB_ENABLED) android.view.View.VISIBLE else android.view.View.GONE; setOnClickListener { if (::adMob.isInitialized) adMob.showPrivacyOptions() } }
        val rewardedButton = Button(this).apply {
            text = "WATCH REWARDED AD"
            visibility = if (BuildConfig.ADMOB_ENABLED && BuildConfig.ADMOB_REWARDED_ENABLED) android.view.View.VISIBLE else android.view.View.GONE
            setOnClickListener { if (::adMob.isInitialized) adMob.showRewarded { surface.queueEvent { engine.reset() } } }
        }
        val rewardedInterstitialButton = Button(this).apply {
            text = "REWARDED INTERSTITIAL"
            visibility = if (BuildConfig.ADMOB_ENABLED && BuildConfig.ADMOB_REWARDED_INTERSTITIAL_ENABLED) android.view.View.VISIBLE else android.view.View.GONE
            setOnClickListener { if (::adMob.isInitialized) adMob.showRewardedInterstitial { surface.queueEvent { engine.reset() } } }
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                addView(hud, LinearLayout.LayoutParams(0, -2, 1f))
                addView(importButton, LinearLayout.LayoutParams(-2, -2))
                addView(importSceneButton, LinearLayout.LayoutParams(-2, -2))
                addView(exportSceneButton, LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(this@MainActivity).apply {
                addView(importCharacterPackageButton, LinearLayout.LayoutParams(0, -2, 1f))
                addView(exportCharacterPackageButton, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(worldButton, LinearLayout.LayoutParams(-1, -2))
            addView(survivalButton, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(sportsButton, LinearLayout.LayoutParams(0, -2, 1f))
                addView(aviationButton, LinearLayout.LayoutParams(0, -2, 1f))
                addView(spaceButton, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(Button(this@MainActivity).apply {
                text = "DIVING • RHYTHM • CARD BATTLE"
                setOnClickListener { showDiveRhythmMenu() }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(Button(this@MainActivity).apply {
                text = "TOWER DEFENSE • 2D PLATFORMER • VR"
                setOnClickListener { showCombatPlatformerVrMenu() }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(Button(this@MainActivity).apply {
                text = "REALITY STUDIO • AR • CINEMATICS"
                setOnClickListener { startActivity(Intent(this@MainActivity, RealityStudioActivity::class.java)) }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(importFolderButton, LinearLayout.LayoutParams(-1, -2))
            addView(backupButton, LinearLayout.LayoutParams(-1, -2))
            addView(restoreButton, LinearLayout.LayoutParams(-1, -2))
            addView(diagnosticsButton, LinearLayout.LayoutParams(-1, -2))
            addView(privacyButton, LinearLayout.LayoutParams(-1, -2))
            addView(rewardedButton, LinearLayout.LayoutParams(-1, -2))
            addView(rewardedInterstitialButton, LinearLayout.LayoutParams(-1, -2))
            addView(nativeAdSlot, LinearLayout.LayoutParams(-1, -2))
            addView(bannerSlot, LinearLayout.LayoutParams(-1, -2))
        }
        val root = FrameLayout(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        val adaptiveWidth = if (deviceProfile.screenWidthDp >= 600) (560 * resources.displayMetrics.density).toInt() else -1
        root.addView(topBar, FrameLayout.LayoutParams(adaptiveWidth, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(controls, FrameLayout.LayoutParams(adaptiveWidth, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setContentView(root)
        window.decorView.contentDescription = "Performance profile: ${deviceProfile.tier}; layout: ${deviceProfile.layout}"
        adMob = AdMobController(this)
        adMob.attachBanner(bannerSlot)
        adMob.attachNativeSlot(nativeAdSlot)
        adMob.start()
    }



    private fun showSportsMenu() {
        val choices = arrayOf("Start football match", "Start basketball match", "Start tennis match", "Start racing event", "Open latest match")
        AlertDialog.Builder(this).setTitle("Sports and competition").setItems(choices) { _, index ->
            if (index in 0..3) {
                val sport = arrayOf(SportKind.FOOTBALL, SportKind.BASKETBALL, SportKind.TENNIS, SportKind.RACING)[index]
                val match = simulationSuite.startMatch(sport)
                persistSimulationSuite()
                showSportMatch(match.id)
            } else {
                val match = simulationSuite.snapshot().sports.matches.lastOrNull()
                if (match == null) android.widget.Toast.makeText(this, "No match exists yet.", android.widget.Toast.LENGTH_SHORT).show()
                else showSportMatch(match.id)
            }
        }.show()
    }

    private fun showSportMatch(matchId: String) {
        val match = simulationSuite.snapshot().sports.matches.firstOrNull { it.id == matchId } ?: return
        val home = match.home
        val away = match.away
        val score = if (match.sport == SportKind.RACING) "Laps " + home.name + ": " + home.laps + "/" + match.lapTarget + " • " + away.name + ": " + away.laps + "/" + match.lapTarget else home.name + " " + home.score + " — " + away.score + " " + away.name
        val latest = match.events.lastOrNull()?.detail ?: "No events recorded"
        val tennisPoints = if (match.sport == SportKind.TENNIS) "\nPoint score: " + match.pointScoreHome + " — " + match.pointScoreAway else ""
        val actions = when (match.sport) {
            SportKind.FOOTBALL -> arrayOf("Move", "Pass", "Shoot", "Tackle")
            SportKind.BASKETBALL -> if (match.freeThrowTeamId == match.possessionTeamId) arrayOf("Free throw", "Move", "Pass", "Shoot", "Foul") else arrayOf("Move", "Pass", "Shoot", "Foul")
            SportKind.TENNIS -> arrayOf("Serve", "Return")
            SportKind.RACING -> arrayOf("Accelerate / complete lap", "Brake")
        }
        AlertDialog.Builder(this).setTitle(match.sport.name + " • " + match.status.name + " • Period " + match.period + " • " + (match.clockSeconds / 60.0).toInt() + " min")
            .setMessage(score + tennisPoints + "\nReferee: " + match.refereeName + "\nLast event: " + latest)
            .setPositiveButton("PLAY") { _, _ ->
                AlertDialog.Builder(this).setTitle("Choose action").setItems(actions) { _, actionIndex ->
                    val action = when (match.sport) {
                        SportKind.FOOTBALL -> arrayOf("move", "pass", "shoot", "tackle")[actionIndex]
                        SportKind.BASKETBALL -> if (match.freeThrowTeamId == match.possessionTeamId) arrayOf("free-throw", "move", "pass", "shoot", "foul")[actionIndex] else arrayOf("move", "pass", "shoot", "foul")[actionIndex]
                        SportKind.TENNIS -> arrayOf("serve", "return")[actionIndex]
                        SportKind.RACING -> arrayOf("accelerate", "brake")[actionIndex]
                    }
                    val allowedTeam = when (match.sport) {
                        SportKind.FOOTBALL -> when (action) { "move" -> ""; "tackle" -> if (match.possessionTeamId == match.home.id) match.away.id else match.home.id; else -> match.possessionTeamId }
                        SportKind.BASKETBALL -> when (action) { "move" -> ""; "foul" -> if (match.possessionTeamId == match.home.id) match.away.id else match.home.id; "free-throw" -> match.freeThrowTeamId ?: match.possessionTeamId; else -> match.possessionTeamId }
                        SportKind.TENNIS -> if (action == "serve") match.serverTeamId ?: match.home.id else if (match.serverTeamId == match.home.id) match.away.id else match.home.id
                        SportKind.RACING -> ""
                    }
                    val teams = if (allowedTeam.isNotEmpty()) listOf(if (allowedTeam == home.id) home else away) else listOf(home, away)
                    AlertDialog.Builder(this).setTitle("Select team").setItems(teams.map { it.name }.toTypedArray()) { _, teamIndex ->
                        val selectedTeam = teams[teamIndex]
                        AlertDialog.Builder(this).setTitle("Select player / driver").setItems(selectedTeam.players.map { it.name }.toTypedArray()) { _, playerIndex ->
                            val result = simulationSuite.performSportAction(match.id, selectedTeam.id, selectedTeam.players[playerIndex].id, action, 48.0, 0.0)
                            persistSimulationSuite()
                            if (result == null) android.widget.Toast.makeText(this, "Action rejected by match rules.", android.widget.Toast.LENGTH_SHORT).show()
                            else showSportMatch(match.id)
                        }.show()
                    }.show()
                }.show()
            }.setNegativeButton("Close", null).show()
    }

    private fun showAviationMenu() {
        val av = simulationSuite.snapshot().aviation
        val aircraft = av.aircraft
        val options = arrayOf("Flight status and navigation", "Set takeoff power (100%)", "Pitch up", "Pitch down", "Roll left", "Roll right", "Yaw left", "Yaw right", "Simulate 5 seconds", "Autopilot: navigate to next waypoint", "Set clear weather", "Set storm weather", "Reset aircraft")
        val message = "Altitude " + "%.1f".format(aircraft.position.y) + " m • Speed " + "%.1f".format(aircraft.velocity.length()) +
            " m/s • Fuel " + "%.1f".format(aircraft.fuelKg) + " kg\nHeading " + "%.1f".format(aircraft.headingDegrees) +
            "° • Lift " + "%.2f".format(aircraft.liftCoefficient) + "\nWind " + av.weather.wind.length().toInt() +
            " m/s • Visibility " + av.weather.visibilityKm + " km • " + (if (aircraft.crashed) "CRASHED" else if (aircraft.airborne) "AIRBORNE" else "GROUND / TAXI")
        AlertDialog.Builder(this).setTitle("Aircraft flight controls").setMessage(message).setItems(options) { _, index ->
            when (index) {
                0 -> android.widget.Toast.makeText(this, "Next waypoint: " + (av.route.getOrNull(aircraft.waypointIndex)?.name ?: "Route complete") + " • Distance " + aircraft.distanceFlownMeters.toInt() + " m\n" + av.log.takeLast(2).joinToString("\n"), android.widget.Toast.LENGTH_LONG).show()
                1 -> { simulationSuite.setThrottle(1.0); simulationSuite.controlAircraft(0.35, 0.0, 0.0, 1.0) }
                2 -> simulationSuite.controlAircraft(0.25, 0.0, 0.0, 1.0)
                3 -> simulationSuite.controlAircraft(-0.25, 0.0, 0.0, 1.0)
                4 -> simulationSuite.controlAircraft(0.0, -0.35, 0.0, 1.0)
                5 -> simulationSuite.controlAircraft(0.0, 0.35, 0.0, 1.0)
                6 -> simulationSuite.controlAircraft(0.0, 0.0, -0.35, 1.0)
                7 -> simulationSuite.controlAircraft(0.0, 0.0, 0.35, 1.0)
                8 -> repeat(5) { simulationSuite.advanceFlight(1.0) }
                9 -> repeat(5) { simulationSuite.navigateToNextWaypoint(1.0) }
                10 -> simulationSuite.setWeather(FlightWeather())
                11 -> simulationSuite.setWeather(FlightWeather(wind = Vec3(12.0, 0.0, -8.0), airDensity = 1.18, turbulence = 0.75, visibilityKm = 0.6, precipitation = 0.8))
                12 -> simulationSuite.resetAircraft()
            }
            persistSimulationSuite()
            if (index != 0) showAviationMenu()
        }.setNegativeButton("Close", null).show()
    }

    private fun showSpaceMenu() {
        val space = simulationSuite.snapshot().space
        val craft = space.spacecraft
        val bodySummary = space.bodies.filter { it.kind == "PLANET" || it.kind == "MOON" }.joinToString { it.name + if (it.explored) " ✓" else "" }
        val options = arrayOf("Explore docked body", "Launch: radial engine burn", "Advance orbital physics 60 seconds", "List planets and stars", "List galaxies", "Burn toward a celestial body", "Attempt docking with a body")
        val message = "Craft: " + craft.name + " • Fuel " + "%.1f".format(craft.fuelKg) + " kg\nSpeed " +
            "%.1f".format(craft.velocity.length()) + " m/s • Mission distance " + (craft.missionDistanceMeters / 1000.0).toInt() +
            " km\nDocked: " + (craft.dockedBodyId ?: "deep space") + "\nBodies: " + bodySummary
        AlertDialog.Builder(this).setTitle("Space exploration").setMessage(message).setItems(options) { _, index ->
            when (index) {
                0 -> {
                    val ok = simulationSuite.exploreCurrentBody()
                    android.widget.Toast.makeText(this, if (ok) "Surface / orbital survey recorded." else "The spacecraft must be docked to a celestial body.", android.widget.Toast.LENGTH_LONG).show()
                }
                1 -> { simulationSuite.applySpacecraftThrust(Vec3(1.0, 0.0, 0.0), 5.0); repeat(60) { simulationSuite.advanceSpace(1.0) } }
                2 -> repeat(60) { simulationSuite.advanceSpace(1.0) }
                3 -> {
                    val stars = space.bodies.filter { it.kind == "STAR" }.joinToString { it.name }
                    val planets = space.bodies.filter { it.kind == "PLANET" || it.kind == "MOON" }.joinToString { it.name }
                    android.widget.Toast.makeText(this, "Stars: " + stars + "\nPlanets and moons: " + planets, android.widget.Toast.LENGTH_LONG).show()
                }
                4 -> android.widget.Toast.makeText(this, space.galaxies.joinToString("\n") { it.name + " • " + it.morphology + " • " + it.starCount + " stars" }, android.widget.Toast.LENGTH_LONG).show()
                5, 6 -> {
                    val targets = space.bodies.filter { it.kind == "PLANET" || it.kind == "MOON" }
                    AlertDialog.Builder(this).setTitle(if (index == 5) "Choose burn target" else "Choose docking target")
                        .setItems(targets.map { it.name }.toTypedArray()) { _, targetIndex ->
                            val target = targets[targetIndex]
                            val ok = if (index == 5) {
                                val direction = target.position - simulationSuite.snapshot().space.spacecraft.position
                                simulationSuite.applySpacecraftThrust(direction, 10.0)
                                repeat(60) { simulationSuite.advanceSpace(1.0) }
                                true
                            } else simulationSuite.dockSpacecraft(target.id)
                            android.widget.Toast.makeText(this, if (ok) "Orbital action submitted for " + target.name else "Docking conditions not met: position and relative velocity must be within limits.", android.widget.Toast.LENGTH_LONG).show()
                            persistSimulationSuite()
                            showSpaceMenu()
                        }.show()
                    return@setItems
                }
            }
            persistSimulationSuite()
            if (index in 0..2) showSpaceMenu()
        }.setNegativeButton("Close", null).show()
    }



    private fun updateVrControllerFromMotion(event: MotionEvent) {
        if (!::combatRuntime.isInitialized || !combatRuntime.snapshot().vr.enabled) return
        val leftX = event.getAxisValue(MotionEvent.AXIS_X)
        val leftY = event.getAxisValue(MotionEvent.AXIS_Y)
        val rightX = event.getAxisValue(MotionEvent.AXIS_RX)
        val rightY = event.getAxisValue(MotionEvent.AXIS_RY)
        val leftTrigger = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rightTrigger = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        combatRuntime.updateVrController(true, leftX, leftY, 0f, leftTrigger, 0f, emptySet())
        combatRuntime.updateVrController(false, rightX, rightY, 0f, rightTrigger, 0f, emptySet())
        if (rightTrigger > 0.82f && lastVrTriggerPressed.not()) {
            lastVrTriggerPressed = true
            performVrSpatialAction()
        } else if (rightTrigger < 0.2f) lastVrTriggerPressed = false
    }

    private fun performVrSpatialAction() {
        runCatching {
            val targetId = combatRuntime.spatialInteract()
            val snapshot = combatRuntime.snapshot()
            val enemy = snapshot.defense.enemies.firstOrNull { it.id == targetId }
            val tower = snapshot.defense.towers.firstOrNull { it.id == targetId }
            when {
                enemy != null -> combatRuntime.firePlayerWeapon(260f, 180f, enemy.x, enemy.y)
                tower != null -> combatRuntime.upgradeTower(tower.id)
            }
            persistCombatPlatformerVr()
        }.onFailure {
            android.widget.Toast.makeText(this, "Spatial action needs an active head-tracking target and sufficient tower resources.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun showCombatPlatformerVrMenu() {
        val choices = arrayOf("Tower defense battlefield", "2D side-scrolling platformer", "VR head tracking and spatial interaction")
        AlertDialog.Builder(this).setTitle("Combat • platforming • spatial input")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> showTowerDefenseArena()
                    1 -> showPlatformerArena()
                    2 -> showVrSpatialMenu()
                }
            }.show()
    }

    private fun showTowerDefenseArena() {
        if (combatRuntime.snapshot().defense.wave == 0 && combatRuntime.snapshot().defense.towers.isEmpty()) combatRuntime.startDefenseStage(1)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val arena = CombatArcadeView(this, combatRuntime, false)
        layout.addView(arena, LinearLayout.LayoutParams(-1, 0, 1f).apply { height = (resources.displayMetrics.heightPixels * 0.48f).toInt() })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun actionButton(label: String, action: () -> Unit) {
            controls.addView(Button(this@MainActivity).apply { text = label; setOnClickListener {
                runCatching(action).onFailure { android.widget.Toast.makeText(this@MainActivity, it.message ?: "Action unavailable.", android.widget.Toast.LENGTH_SHORT).show() }
                arena.invalidate()
                persistCombatPlatformerVr()
            } }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        actionButton("WAVE") { combatRuntime.startNextWave() }
        actionButton("ARROW") { val d=combatRuntime.snapshot().defense;combatRuntime.buildTower(d.buildPads.indices.first{idx->d.towers.none{t->kotlin.math.hypot(t.x-d.buildPads[idx].x,t.y-d.buildPads[idx].y)<1f}},DefenseTowerKind.ARROW) }
        actionButton("CANNON") { val d=combatRuntime.snapshot().defense;combatRuntime.buildTower(d.buildPads.indices.first{idx->d.towers.none{t->kotlin.math.hypot(t.x-d.buildPads[idx].x,t.y-d.buildPads[idx].y)<1f}},DefenseTowerKind.CANNON) }
        actionButton("UPGRADE") { val t=combatRuntime.snapshot().defense.towers.firstOrNull()?:error("Build a tower first.");combatRuntime.upgradeTower(t.id) }
        actionButton("STAGE+") { val next=(combatRuntime.snapshot().defense.stage+1).coerceAtMost(20);combatRuntime.startDefenseStage(next) }
        layout.addView(controls)
        val dialog = AlertDialog.Builder(this).setTitle("Tower defense • waves • weapons • projectiles")
            .setView(layout).setPositiveButton("Close", null).create()
        dialog.setOnDismissListener { persistCombatPlatformerVr() }
        dialog.show()
    }

    private fun showPlatformerArena() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val arena = CombatArcadeView(this, combatRuntime, true)
        layout.addView(arena, LinearLayout.LayoutParams(-1, 0, 1f).apply { height = (resources.displayMetrics.heightPixels * 0.48f).toInt() })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun holdButton(label: String, axis: Float) = Button(this).apply {
            text = label
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) combatRuntime.setPlatformerInput(axis)
                if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) combatRuntime.setPlatformerInput(0f)
                true
            }
        }
        controls.addView(holdButton("LEFT", -1f), LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(holdButton("RIGHT", 1f), LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(Button(this).apply { text = "JUMP"; setOnClickListener { combatRuntime.jumpPlatformer() } }, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(Button(this).apply { text = "RESTART"; setOnClickListener { combatRuntime.restartPlatformer(combatRuntime.snapshot().platformer.stage);arena.invalidate() } }, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(Button(this).apply { text = "STAGE+"; setOnClickListener { combatRuntime.restartPlatformer((combatRuntime.snapshot().platformer.stage+1).coerceAtMost(20));arena.invalidate() } }, LinearLayout.LayoutParams(0, -2, 1f))
        layout.addView(controls)
        val dialog=AlertDialog.Builder(this).setTitle("2D platformer • physics • collision • side camera").setView(layout).setPositiveButton("Close",null).create()
        dialog.setOnDismissListener { combatRuntime.setPlatformerInput(0f);persistCombatPlatformerVr() }
        dialog.show()
    }

    private fun showVrSpatialMenu() {
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val vr = combatRuntime.snapshot().vr
        val details = "Head sensor: " + (if (sensor != null) "available" else "not available") +
            "\nTracking: " + (if (vr.headTracked) "active" else "inactive") +
            "\nYaw " + "%.1f".format(Math.toDegrees(vr.yaw.toDouble())) + "° • pitch " + "%.1f".format(Math.toDegrees(vr.pitch.toDouble())) +
            "° • roll " + "%.1f".format(Math.toDegrees(vr.roll.toDouble())) + "°" +
            "\nLeft controller " + (if (vr.left.connected) "connected" else "waiting") +
            " • right controller " + (if (vr.right.connected) "connected" else "waiting") +
            "\nGaze target: " + (vr.gazeTargetId ?: "none")
        val choices = arrayOf("Enable spatial mode", "Disable spatial mode", "Gaze-select a battlefield target", "Refresh tracking status")
        AlertDialog.Builder(this).setTitle("VR sensor tracking and spatial input").setMessage(details).setItems(choices) { _, index ->
            when (index) {
                0 -> {
                    combatRuntime.setVrEnabled(true)
                    if (sensor != null) sensorManager.registerListener(headPoseListener, sensor, SensorManager.SENSOR_DELAY_GAME)
                    else android.widget.Toast.makeText(this, "No rotation-vector sensor; head tracking is unavailable on this device.", android.widget.Toast.LENGTH_LONG).show()
                }
                1 -> { combatRuntime.setVrEnabled(false); sensorManager.unregisterListener(headPoseListener) }
                2 -> runCatching { combatRuntime.spatialInteract() }.onSuccess { id ->
                    android.widget.Toast.makeText(this, id?.let { "Gaze selected $it" } ?: "No target in gaze direction.", android.widget.Toast.LENGTH_LONG).show()
                }.onFailure { android.widget.Toast.makeText(this, "Enable spatial mode and head tracking first.", android.widget.Toast.LENGTH_LONG).show() }
                3 -> Unit
            }
            persistCombatPlatformerVr()
            showVrSpatialMenu()
        }.setNegativeButton("Close",null).show()
    }

    private fun persistCombatPlatformerVr() {
        if (!::combatRuntime.isInitialized) return
        worldSaveExecutor.execute { runCatching { combatRuntime.save(combatSaveFile) }
            .onFailure { if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR,"combat-platformer-vr-save",it.message ?: "Save failed.") } }
    }

    private fun showDiveRhythmMenu() {
        val choices = arrayOf("Deep-sea diving systems", "Rhythm stages and card battle")
        AlertDialog.Builder(this).setTitle("Ocean and music systems").setItems(choices) { _, index ->
            if (index == 0) showDiveMenu() else showRhythmMenu()
        }.show()
    }

    private fun showDiveMenu() {
        val d = diveRhythm.snapshot().dive
        val message = "Status: " + if (d.active) "UNDERWATER" else if (d.surfaced) "SURFACED" else "INACTIVE"
        val details = message + "\nDepth " + "%.1f".format(d.depthMeters) + " m / target " + "%.1f".format(d.targetDepthMeters) + " m • pressure " + "%.1f".format(d.ambientPressureBar) +
            " bar\nCylinder " + "%.1f".format(d.cylinderPressureBar) + " bar • gas " + d.remainingGasLiters.toInt() +
            " L • health " + d.health.toInt() + "%\nNitrogen load " + d.nitrogenLoad.toInt() + "% • decompression debt " +
            d.decompressionDebtSeconds.toInt() + " s\nDiscovered species " + d.creatures.count { it.discovered } +
            " • samples " + d.samples.size + " • zones " + d.exploredZones.size
        val choices = arrayOf("Start a new dive", "Descend to 20 m", "Descend to 60 m", "Descend to 180 m",
            "Descend / breathe / simulate 30 seconds", "Sonar scan marine life", "Explore current deep zone",
            "Collect a discovered specimen", "Controlled ascent (one minute)", "Dive log")
        AlertDialog.Builder(this).setTitle("Scuba diving • pressure and life support").setMessage(details).setItems(choices) { _, index ->
            when (index) {
                0 -> diveRhythm.startDive()
                1, 2, 3 -> {
                    val depth = arrayOf(20.0, 60.0, 180.0)[index - 1]
                    runCatching { diveRhythm.setDiveTargetDepth(depth) }.onFailure { android.widget.Toast.makeText(this, "Start a dive first.", android.widget.Toast.LENGTH_SHORT).show() }
                }
                4 -> runCatching { diveRhythm.advanceDive(30.0, 1.25) }.onFailure { android.widget.Toast.makeText(this, "No active dive.", android.widget.Toast.LENGTH_SHORT).show() }
                5 -> {
                    val seen = diveRhythm.scanMarineLife()
                    android.widget.Toast.makeText(this, if (seen.isEmpty()) "No animals detected at this depth or no active dive." else "Sonar: " + seen.joinToString { it.species }, android.widget.Toast.LENGTH_LONG).show()
                }
                6 -> {
                    val ok = runCatching { diveRhythm.exploreDeepZone("abyss-sector-" + (d.depthMeters / 20).toInt()) }.getOrDefault(false)
                    android.widget.Toast.makeText(this, if (ok) "Seafloor survey saved." else "Reach at least 20 m, keep reserve gas, and use a new zone.", android.widget.Toast.LENGTH_LONG).show()
                }
                7 -> {
                    val candidates = d.creatures.filter { it.discovered }.toTypedArray()
                    if (candidates.isEmpty()) android.widget.Toast.makeText(this, "Run a sonar scan first.", android.widget.Toast.LENGTH_SHORT).show()
                    else AlertDialog.Builder(this).setTitle("Collect specimen").setItems(candidates.map { it.species }.toTypedArray()) { _, pick ->
                        val ok = diveRhythm.collectMarineSample(candidates[pick].id)
                        android.widget.Toast.makeText(this, if (ok) "Specimen stored in research log." else "Too far away, reserve gas low, or already sampled.", android.widget.Toast.LENGTH_LONG).show()
                        persistDiveRhythm()
                    }.show()
                }
                8 -> runCatching { diveRhythm.ascendDive(60.0) }.onFailure { android.widget.Toast.makeText(this, "No active dive to ascend.", android.widget.Toast.LENGTH_SHORT).show() }
                9 -> android.widget.Toast.makeText(this, d.log.takeLast(5).joinToString("\n"), android.widget.Toast.LENGTH_LONG).show()
            }
            persistDiveRhythm()
            if (index != 7 && index != 9) showDiveMenu()
        }.setNegativeButton("Close", null).show()
    }

    private fun showRhythmMenu() {
        val r = diveRhythm.snapshot().rhythm
        val next = r.notes.firstOrNull { !it.hit }
        val battle = r.battle
        val message = if (r.activeStage == 0) "No stage started." else
            r.stageName + " • " + r.bpm + " BPM\nScore " + r.score + " • combo " + r.combo + " • best " + r.bestCombo +
            "\nPerfect " + r.perfect + " • Good " + r.good + " • Miss " + r.misses +
            "\nNext beat lane " + (next?.lane?.plus(1) ?: "complete") +
            "\nAudio pitch " + r.detectedNote + " (" + "%.1f".format(r.detectedFrequencyHz) + " Hz) • level " + "%.2f".format(r.detectedAmplitude) +
            "\nMovement sync impulse (" + "%.2f".format(r.movementX) + ", " + "%.2f".format(r.movementY) + ")" +
            "\nCard battle: " + battle.player.score + " vs " + battle.opponent.score + " • HP " + battle.player.health + "/" + battle.opponent.health
        val choices = arrayOf("Start / restart stage", "Hit the beat now", "Analyze microphone tone", "Play a strategy card", "Advance rhythm clock", "Show rules and stage progress")
        AlertDialog.Builder(this).setTitle("Rhythm timing • note analysis • cards").setMessage(message).setItems(choices) { _, index ->
            when (index) {
                0 -> diveRhythm.startRhythmStage(((r.activeStage % 5) + 1).coerceIn(1, 5))
                1 -> {
                    val judgement = runCatching { diveRhythm.hitRhythm() }.getOrNull()
                    if (judgement != null && judgement.name != "MISS") applyRhythmMovement()
                    android.widget.Toast.makeText(this, judgement?.name ?: "Start a stage first.", android.widget.Toast.LENGTH_SHORT).show()
                }
                2 -> startMicrophoneAnalysis()
                3 -> {
                    val cards = battle.hand.filter { battle.player.energy >= it.cost }
                    if (cards.isEmpty() || battle.finished) android.widget.Toast.makeText(this, "Start a stage to reset the card battle.", android.widget.Toast.LENGTH_SHORT).show()
                    else AlertDialog.Builder(this).setTitle("Choose a card • AI responds automatically")
                        .setItems(cards.map { it.name + " — " + it.description }.toTypedArray()) { _, cardIndex ->
                            val result = runCatching { diveRhythm.playRhythmCard(cards[cardIndex].id) }.getOrNull()
                            android.widget.Toast.makeText(this, result?.let { "You " + it.player.score + " • AI " + it.opponent.score + (if (it.finished) " • Winner: " + it.winner else "") } ?: "Card unavailable.", android.widget.Toast.LENGTH_LONG).show()
                            persistDiveRhythm()
                            showRhythmMenu()
                        }.show()
                    return@setItems
                }
                4 -> diveRhythm.advanceRhythmClock()
                5 -> android.widget.Toast.makeText(this, "Rules: hit each beat within ±180 ms; ±55 ms is PERFECT. Cards consume energy, alter score/shields, and the AI chooses a counter-card for up to eight turns. Five stages increase BPM.", android.widget.Toast.LENGTH_LONG).show()
            }
            persistDiveRhythm()
            if (index != 2 && index != 5) showRhythmMenu()
        }.setNegativeButton("Close", null).show()
    }

    private fun applyRhythmMovement() {
        val pulse = diveRhythm.snapshot().rhythm
        surface.queueEvent {
            if (engine.snapshot().isGameOver) return@queueEvent
            if (pulse.movementX <= -0.6) engine.moveLeft()
            else if (pulse.movementX >= 0.6) engine.moveRight()
            if (pulse.movementY >= 0.6) engine.jump()
            else if (pulse.movementY > 0.0) engine.slide()
        }
    }

    private fun startMicrophoneAnalysis() {
        if (android.os.Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), audioPermissionRequestCode)
            return
        }
        Thread({
            var recorder: android.media.AudioRecord? = null
            try {
                val rate = 22050
                val minimum = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                if (minimum <= 0) error("Microphone capture is not supported on this device.")
                recorder = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.MIC, rate,
                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 8192))
                val samples = ShortArray(4096)
                recorder.startRecording()
                val read = recorder.read(samples, 0, samples.size)
                recorder.stop()
                if (read < 256) error("Not enough microphone samples were captured.")
                val result = diveRhythm.analyzeAudio(samples.copyOf(read), rate)
                applyRhythmMovement()
                persistDiveRhythm()
                runOnUiThread { android.widget.Toast.makeText(this, "Dominant tone: " + result.second + " • " + "%.1f".format(result.first) + " Hz", android.widget.Toast.LENGTH_LONG).show() }
            } catch (failure: Exception) {
                runOnUiThread { android.widget.Toast.makeText(this, failure.message ?: "Audio analysis failed.", android.widget.Toast.LENGTH_LONG).show() }
            } finally { runCatching { recorder?.release() } }
        }, "rhythm-microphone-analysis").start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == audioPermissionRequestCode) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) startMicrophoneAnalysis()
            else android.widget.Toast.makeText(this, "Microphone permission is required for live pitch analysis.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun persistDiveRhythm() {
        if (!::diveRhythm.isInitialized) return
        worldSaveExecutor.execute {
            runCatching { diveRhythm.save(diveRhythmSaveFile) }
                .onFailure { if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR, "dive-rhythm-save", it.message ?: "Could not persist diving and rhythm state.") }
        }
    }

    private fun showLivingWorldMenu() {
        val actions = arrayOf(
            "World status", "Change character class", "Accept field patrol", "Search for loot",
            "Equip scout vest", "Choose profession", "Start food production", "Buy food",
            "Sell food", "Start horror chase", "Spawn / drive vehicle", "Use medkit",
            "Escape chase", "Contribute to team mission", "Attack world boss"
        )
        AlertDialog.Builder(this).setTitle("Living World").setItems(actions) { _, index ->
            val playerId = "local-player"
            when (index) {
                0 -> {
                    val state = livingWorld.snapshot()
                    val player = state.players.firstOrNull { it.id == playerId }
                    android.widget.Toast.makeText(this, "World " + state.worldId + " • " + state.players.size + " player records • " + state.citizens.size + " citizens • " + state.weather + " • fear " + (player?.fear ?: 0) + " • market goods " + state.market.size, android.widget.Toast.LENGTH_LONG).show()
                }
                1 -> {
                    val classes = CharacterClass.values()
                    val current = livingWorld.snapshot().players.first { it.id == playerId }.characterClass
                    val next = classes[(classes.indexOf(current) + 1) % classes.size]
                    livingWorld.setCharacterClass(playerId, next)
                    android.widget.Toast.makeText(this, "Character class: " + next.name, android.widget.Toast.LENGTH_SHORT).show()
                }
                2 -> android.widget.Toast.makeText(this, if (livingWorld.acceptQuest(playerId, "first-patrol")) "Field patrol accepted." else "Patrol already active or completed.", android.widget.Toast.LENGTH_SHORT).show()
                3 -> {
                    val item = livingWorld.grantLoot(playerId)
                    android.widget.Toast.makeText(this, "Loot: " + (item?.id ?: "common supplies"), android.widget.Toast.LENGTH_SHORT).show()
                }
                4 -> android.widget.Toast.makeText(this, if (livingWorld.equip(playerId, "scout-vest")) "Scout vest equipped." else "Find a scout vest first.", android.widget.Toast.LENGTH_SHORT).show()
                5 -> {
                    val professions = Profession.values()
                    val current = livingWorld.snapshot().players.first { it.id == playerId }.profession
                    val next = professions[(current?.let { professions.indexOf(it) + 1 } ?: 0) % professions.size]
                    livingWorld.setProfession(playerId, next)
                    android.widget.Toast.makeText(this, "Profession: " + next.name, android.widget.Toast.LENGTH_SHORT).show()
                }
                6 -> {
                    if (livingWorld.snapshot().players.first { it.id == playerId }.profession == null) livingWorld.setProfession(playerId, Profession.FARMER)
                    livingWorld.startProduction(playerId, "food", 10)
                    android.widget.Toast.makeText(this, "Food production started.", android.widget.Toast.LENGTH_SHORT).show()
                }
                7 -> android.widget.Toast.makeText(this, if (livingWorld.buy(playerId, "food", 1)) "Bought food from the shared market." else "Not enough credits or stock.", android.widget.Toast.LENGTH_SHORT).show()
                8 -> android.widget.Toast.makeText(this, if (livingWorld.sell(playerId, "food", 1)) "Sold food to the shared market." else "No food available to sell.", android.widget.Toast.LENGTH_SHORT).show()
                9 -> {
                    livingWorld.triggerHorrorEvent(playerId, 45)
                    livingWorld.spawnThreat(playerId)
                    horrorTone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 500)
                    hud.setTextColor(0xFFFF7777.toInt())
                    hud.setBackgroundColor(0xCC35000A.toInt())
                }
                10 -> {
                    if (livingWorld.snapshot().vehicles.none { it.id == "local-car" }) {
                        livingWorld.addVehicle(VehicleState("local-car", VehicleKind.CAR, playerId, WorldPosition(), speed = 8.0))
                    }
                    livingWorld.setVehicleDestination(playerId, "local-car", WorldPosition(0.0, 0.0, -120.0))
                    android.widget.Toast.makeText(this, "Vehicle route started; fuel and durability are simulated.", android.widget.Toast.LENGTH_SHORT).show()
                }
                11 -> android.widget.Toast.makeText(this, if (livingWorld.healPlayer(playerId, playerId)) "Medkit used." else "No medkit or no health missing.", android.widget.Toast.LENGTH_SHORT).show()
                12 -> {
                    livingWorld.movePlayer(playerId, WorldPosition(50.0, 0.0, 50.0))
                    val escaped = livingWorld.escapeThreat(playerId)
                    if (escaped) { hud.setTextColor(Color.WHITE); hud.setBackgroundColor(0x77081120) }
                    android.widget.Toast.makeText(this, if (escaped) "You escaped the pursuit." else "Move farther from the threat first.", android.widget.Toast.LENGTH_SHORT).show()
                }
                13 -> {
                    if (livingWorld.snapshot().teamMission == null || livingWorld.snapshot().teamMission?.completed == true) livingWorld.createTeamMission("community-repair", "Community repair", 5)
                    livingWorld.contributeToTeamMission(playerId)
                    val mission = livingWorld.snapshot().teamMission
                    android.widget.Toast.makeText(this, "Team mission: " + (mission?.contributions?.values?.sum() ?: 0) + "/" + (mission?.requiredContributions ?: 5), android.widget.Toast.LENGTH_SHORT).show()
                }
                14 -> {
                    if (livingWorld.snapshot().boss == null || livingWorld.snapshot().boss?.defeated == true) livingWorld.spawnBoss("old-guardian", "Old Guardian", 300)
                    livingWorld.damageBoss(playerId, 35)
                    val boss = livingWorld.snapshot().boss
                    android.widget.Toast.makeText(this, "Boss health: " + (boss?.health ?: 0) + "/" + (boss?.maxHealth ?: 0), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            persistLivingWorld()
        }.show()
    }
    private fun persistLivingWorld() {
        if (!::livingWorld.isInitialized) return
        worldSaveExecutor.execute {
            runCatching { livingWorld.save(livingWorldSaveFile) }
                .onFailure { if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR, "world-save", it.message ?: "Could not persist world state.") }
        }
    }


    private fun showSurvivalManagementMenu() {
        val actions = arrayOf(
            "Status and resources", "Build a protected shelter", "Enter the bunker",
            "Trigger a flood emergency", "Respond to active emergency", "Start survival challenge",
            "Create institution", "Build clinic facility", "Hire employee", "Assign employee to facility",
            "Transfer institution budget", "Solve a puzzle", "Apply environmental exposure"
        )
        AlertDialog.Builder(this).setTitle("Survival • Institutions • Puzzles")
            .setItems(actions) { _, index ->
                val playerId = "local-player"
                when (index) {
                    0 -> {
                        val state = survivalRuntime.snapshot()
                        val budget = state.institutions.sumOf { it.budget }
                        val summary = "Food " + state.resources.food + " • Water " + state.resources.water +
                            " • Medicine " + state.resources.medicine + " • Materials " + state.resources.materials +
                            " • Shelters " + state.shelters.size + " • Active risks " + state.risks.count { it.active } +
                            " • Institutions " + state.institutions.size + " • Budget " + budget
                        android.widget.Toast.makeText(this, summary, android.widget.Toast.LENGTH_LONG).show()
                    }
                    1 -> {
                        val built = survivalRuntime.buildShelter("player-shelter", "Field shelter", 4, 65, 20)
                        android.widget.Toast.makeText(this, if (built) "Shelter built; capacity 4 and 65% protection." else "Not enough materials or shelter already exists.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    2 -> android.widget.Toast.makeText(this, if (survivalRuntime.enterShelter(playerId, "old-bunker") || survivalRuntime.enterShelter(playerId, "player-shelter")) "Entered shelter. Occupants consume food and water during simulation." else "No free shelter capacity.", android.widget.Toast.LENGTH_LONG).show()
                    3 -> {
                        val ok = survivalRuntime.triggerRisk("river-flood", SurvivalRiskKind.FLOOD, 60, WorldPosition(5.0, 0.0, 5.0), 45.0)
                        android.widget.Toast.makeText(this, if (ok) "Flood warning active. Emergency deadline started." else "That flood event is already active.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    4 -> {
                        val emergency = survivalRuntime.snapshot().emergencies.lastOrNull { it.status == com.devimpact.gamestudio.core.EmergencyStatus.ACTIVE }
                        val resolved = emergency?.let { survivalRuntime.respondToEmergency(it.id, playerId, 2) } ?: false
                        android.widget.Toast.makeText(this, if (resolved) "Emergency contained; risk removed." else "No active emergency or response power insufficient.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    5 -> {
                        val ok = survivalRuntime.startSurvivalChallenge("three-day-supply", "Supply endurance", 72.0, 10, 10)
                        android.widget.Toast.makeText(this, if (ok) "Survival challenge started. Keep food and water above the required reserve." else "A challenge is already running.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    6 -> {
                        val ok = survivalRuntime.createInstitution("community-services", "Community Services", 10000)
                        android.widget.Toast.makeText(this, if (ok) "Institution created with 10,000 credits." else "Institution already exists.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    7 -> {
                        val ok = survivalRuntime.buildFacility("community-services",
                            FacilityState("community-clinic", "Community Clinic", FacilityKind.CLINIC, capacity = 8, revenuePerHour = 35), 2500)
                        android.widget.Toast.makeText(this, if (ok) "Clinic constructed; it earns revenue while operating." else "Create the institution first or check its budget.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    8 -> {
                        val ok = survivalRuntime.hireEmployee("community-services",
                            EmployeeState("employee-medic-1", "Mira", EmployeeRole.MEDIC, salaryPerHour = 12, skill = 75))
                        android.widget.Toast.makeText(this, if (ok) "Medic hired. Salary is charged by simulated work hours." else "Institution missing, duplicate employee, or insufficient budget.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    9 -> {
                        val ok = survivalRuntime.assignEmployee("community-services", "employee-medic-1", "community-clinic")
                        android.widget.Toast.makeText(this, if (ok) "Medic assigned to clinic." else "Build the clinic and hire the medic first.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    10 -> showNumericInput("Budget transfer", "Enter a positive amount to add or negative to withdraw.") { amount ->
                        val ok = survivalRuntime.transferBudget("community-services", amount)
                        android.widget.Toast.makeText(this, if (ok) "Institution budget updated." else "Institution missing or insufficient budget.", android.widget.Toast.LENGTH_SHORT).show()
                        persistSurvivalManagement()
                    }
                    11 -> showPuzzleSelector()
                    12 -> {
                        val before = survivalRuntime.snapshot().survivalHealth[playerId] ?: 100
                        val health = survivalRuntime.applyRiskExposure(playerId, WorldPosition(5.0, 0.0, 5.0))
                        val damage = before - health
                        if (damage > 0) livingWorld.damagePlayer(playerId, damage)
                        android.widget.Toast.makeText(this, "Survival health " + health + "/100 • character health " +
                            (livingWorld.snapshot().players.first { it.id == playerId }.health) + "/100. Enter a shelter to reduce exposure.", android.widget.Toast.LENGTH_LONG).show()
                        persistLivingWorld()
                    }
                }
                persistSurvivalManagement()
            }.show()
    }

    private fun showNumericInput(title: String, hintText: String, onValue: (Long) -> Unit) {
        val input = android.widget.EditText(this).apply {
            hint = hintText
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("Apply") { _, _ -> input.text.toString().toLongOrNull()?.let(onValue) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showPuzzleSelector() {
        val puzzles = survivalRuntime.snapshot().puzzles
        val labels = puzzles.map { it.kind.name + ": " + it.title + " — " + if (it.solved) "SOLVED" else "attempts " + it.attempts }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Choose an active puzzle").setItems(labels) { _, index ->
            val puzzle = puzzles[index]
            if (puzzle.solved) {
                android.widget.Toast.makeText(this, "Puzzle already solved.", android.widget.Toast.LENGTH_SHORT).show()
            } else if (puzzle.kind == com.devimpact.gamestudio.core.PuzzleKind.INTERACTIVE && survivalRuntime.beginPuzzle(puzzle.id)) {
                fun step(position: Int) {
                    if (position >= 3) {
                        android.widget.Toast.makeText(this, "Interactive circuit solved.", android.widget.Toast.LENGTH_LONG).show()
                        persistSurvivalManagement()
                    } else {
                        AlertDialog.Builder(this).setTitle(puzzle.title)
                            .setMessage("Activate switch " + (position + 1) + " of 3")
                            .setItems(arrayOf("Red", "Blue", "Green")) { _, choice ->
                                val solved = survivalRuntime.performPuzzleStep(puzzle.id, arrayOf("red", "blue", "green")[choice])
                                if (solved) {
                                    android.widget.Toast.makeText(this, "Circuit powered successfully.", android.widget.Toast.LENGTH_LONG).show()
                                    persistSurvivalManagement()
                                } else if (choice == position) step(position + 1)
                                else android.widget.Toast.makeText(this, "Wrong switch order; sequence reset.", android.widget.Toast.LENGTH_SHORT).show()
                            }.show()
                    }
                }
                step(0)
            } else {
                survivalRuntime.beginPuzzle(puzzle.id)
                when (puzzle.kind) {
                    com.devimpact.gamestudio.core.PuzzleKind.LOGIC -> showNumericInput("Sequence lock", "Enter the next number after 2, 4, 8, 16.") { value ->
                        val solved = value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() && survivalRuntime.submitLogicSequence(puzzle.id, value.toInt())
                        android.widget.Toast.makeText(this, if (solved) "Sequence solved." else "Incorrect sequence value.", android.widget.Toast.LENGTH_LONG).show()
                        persistSurvivalManagement()
                    }
                    com.devimpact.gamestudio.core.PuzzleKind.PHYSICS -> {
                        val input = android.widget.EditText(this).apply {
                            hint = "Mass in kg at the 2 m arm"
                            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                        }
                        AlertDialog.Builder(this).setTitle("Lever balance")
                            .setMessage("Balance 2 kg at 3 m against a mass at 2 m. Equal torque is required.")
                            .setView(input).setPositiveButton("Balance") { _, _ ->
                                val mass = input.text.toString().toDoubleOrNull()
                                val solved = mass != null && survivalRuntime.balanceLever(puzzle.id, 2.0, 3.0, mass, 2.0)
                                android.widget.Toast.makeText(this, if (solved) "Lever balanced." else "Torque is not balanced.", android.widget.Toast.LENGTH_LONG).show()
                                persistSurvivalManagement()
                            }.setNegativeButton("Cancel", null).show()
                    }
                    com.devimpact.gamestudio.core.PuzzleKind.SPATIAL -> showNumericInput("Rotate the corridor", "Enter clockwise quarter turns from north (0 to 4).") { turns ->
                        val solved = turns in 0L..4L && survivalRuntime.rotateSpatialPath(puzzle.id, "north", turns.toInt())
                        android.widget.Toast.makeText(this, if (solved) "Path aligned east; door unlocked." else "Path is not aligned with the exit.", android.widget.Toast.LENGTH_LONG).show()
                        persistSurvivalManagement()
                    }
                    com.devimpact.gamestudio.core.PuzzleKind.TEMPORAL -> {
                        val input = android.widget.EditText(this).apply { hint = "Enter OPEN" }
                        AlertDialog.Builder(this).setTitle(puzzle.title)
                            .setMessage(puzzle.prompt + "\nWait approximately four seconds of simulation time before submitting.")
                            .setView(input).setPositiveButton("Submit") { _, _ ->
                                val solved = survivalRuntime.submitPuzzle(puzzle.id, input.text.toString())
                                android.widget.Toast.makeText(this, if (solved) "Timed gate opened." else "Gate is still charging or the code is incorrect.", android.widget.Toast.LENGTH_LONG).show()
                                persistSurvivalManagement()
                            }.setNegativeButton("Cancel", null).show()
                    }
                    com.devimpact.gamestudio.core.PuzzleKind.INTERACTIVE -> Unit
                }
            }
        }.show()
    }

    private fun persistSimulationSuite() {
        if (!::simulationSuite.isInitialized) return
        worldSaveExecutor.execute { runCatching { simulationSuite.save(simulationSuiteSaveFile) }.onFailure { if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR, "simulation-suite-save", it.message ?: "Could not persist simulation suite.") } }
    }

    private fun persistSurvivalManagement() {
        if (!::survivalRuntime.isInitialized) return
        worldSaveExecutor.execute {
            runCatching { survivalRuntime.save(survivalSaveFile) }
                .onFailure { if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR, "survival-save", it.message ?: "Could not persist survival systems.") }
        }
    }

    private fun submitGameAction(action: Int) {
        surface.queueEvent {
            if (engine.snapshot().isGameOver) {
                engine.reset()
            } else {
                when (action) {
                    -1 -> engine.moveLeft()
                    1 -> engine.moveRight()
                    -2 -> engine.jump()
                    2 -> engine.slide()
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount > 0) return true
        if (::combatRuntime.isInitialized && combatRuntime.snapshot().vr.enabled) {
            val buttons = when (keyCode) {
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> setOf("trigger")
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ENTER -> setOf("grip")
                else -> emptySet()
            }
            if (buttons.isNotEmpty()) {
                combatRuntime.updateVrController(false, 0f, 0f, 0f, if ("trigger" in buttons) 1f else 0f, if ("grip" in buttons) 1f else 0f, buttons)
                if ("trigger" in buttons) performVrSpatialAction()
            }
        }
        if (inputScheme != "keyboard" && inputScheme != "gamepad") return super.onKeyDown(keyCode, event)
        val action = when (keyCode) {
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> -1
            KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> 1
            KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_BUTTON_A -> -2
            KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BUTTON_B -> 2
            else -> return super.onKeyDown(keyCode, event)
        }
        submitGameAction(action)
        return true
    }


    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (::combatRuntime.isInitialized && combatRuntime.snapshot().vr.enabled &&
            (keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_BUTTON_B ||
             keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_ENTER)
        ) {
            combatRuntime.updateVrController(false, 0f, 0f, 0f, 0f, 0f, emptySet())
            lastVrTriggerPressed = false
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleGamepadMotion(event: MotionEvent): Boolean {
        val threshold = (gamepadDeadZone / inputSensitivity).coerceIn(0.05f, 0.95f)
        val stickX = event.getAxisValue(MotionEvent.AXIS_X)
        val stickY = event.getAxisValue(MotionEvent.AXIS_Y)
        val horizontalAxis = (if (abs(stickX) > 0.05f) stickX else event.getAxisValue(MotionEvent.AXIS_HAT_X)).coerceIn(-1f, 1f)
        val rawVerticalAxis = (if (abs(stickY) > 0.05f) stickY else event.getAxisValue(MotionEvent.AXIS_HAT_Y)).coerceIn(-1f, 1f)
        val verticalAxis = if (invertInputY) -rawVerticalAxis else rawVerticalAxis
        val horizontal = when {
            horizontalAxis <= -threshold -> -1
            horizontalAxis >= threshold -> 1
            else -> 0
        }
        val vertical = when {
            verticalAxis <= -threshold -> -1
            verticalAxis >= threshold -> 1
            else -> 0
        }
        if (horizontal != lastGamepadHorizontal && horizontal != 0) submitGameAction(horizontal)
        if (vertical != lastGamepadVertical && vertical != 0) submitGameAction(if (vertical < 0) -2 else 2)
        lastGamepadHorizontal = horizontal
        lastGamepadVertical = vertical
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (inputScheme == "gamepad" && event.action == MotionEvent.ACTION_MOVE &&
            event.isFromSource(InputDevice.SOURCE_JOYSTICK)
        ) return handleGamepadMotion(event)
        return super.onGenericMotionEvent(event)
    }

    @Deprecated("Deprecated in Android API; retained for compatibility with the minSdk baseline")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == characterPackageImportRequestCode) {
            val temporaryPackage = java.io.File(cacheDir, "character-import-${System.currentTimeMillis()}.gcharacter")
            Thread({
                try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        temporaryPackage.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Could not read the selected character package.")
                    val loaded = com.devimpact.gamestudio.core.CharacterAssetPackageStore.load(temporaryPackage)
                    val editable = loaded.editableMesh ?: run {
                        val vertices = mutableListOf<com.devimpact.gamestudio.core.Float3>()
                        val indices = mutableListOf<Int>()
                        loaded.model.primitives.forEach { primitive ->
                            val offset = vertices.size
                            primitive.vertices.forEach { vertex ->
                                vertices += com.devimpact.gamestudio.core.Float3(
                                    vertex.position.x.toFloat(), vertex.position.y.toFloat(), vertex.position.z.toFloat()
                                )
                            }
                            primitive.indices.forEach { index -> indices += offset + index }
                        }
                        com.devimpact.gamestudio.core.EditableMesh(vertices, indices)
                    }
                    val scene = com.devimpact.gamestudio.core.GameObjectScene(
                        activeImportedSceneDocument ?: GameObjectSceneDocument()
                    )
                    val character = scene.create(
                        com.devimpact.gamestudio.core.GameObjectType.CHARACTER,
                        loaded.manifest.definition.name
                    )
                    character.transform = character.transform.copy(
                        position = com.devimpact.gamestudio.core.Float3(1.25f, 0f, -5f)
                    )
                    scene.setEditableMesh(character.id, editable)
                    val sourceMaterial = loaded.model.primitives.firstOrNull()?.material
                    if (sourceMaterial != null) {
                        val color = com.devimpact.gamestudio.core.Float3(
                            sourceMaterial.baseColor.x.toFloat().coerceIn(0f, 1f),
                            sourceMaterial.baseColor.y.toFloat().coerceIn(0f, 1f),
                            sourceMaterial.baseColor.z.toFloat().coerceIn(0f, 1f)
                        )
                        character.material = com.devimpact.gamestudio.core.MaterialComponent(
                            color = color,
                            metallic = sourceMaterial.metallic,
                            roughness = sourceMaterial.roughness
                        )
                        character.mesh = character.mesh?.copy(color = color)
                    }
                    val document = scene.document()
                    val conversion = runnerRenderer.setEditorSceneDocument(document)
                    check(conversion.renderedObjectCount > 0) {
                        "The imported character did not produce any renderable scene nodes."
                    }
                    activeImportedSceneDocument = document
                    platformSceneFile.parentFile?.mkdirs()
                    val sceneTemp = java.io.File(platformSceneFile.parentFile, platformSceneFile.name + ".tmp")
                    sceneTemp.writeText(GameObjectSceneStore.encodeDocument(document), Charsets.UTF_8)
                    if (!sceneTemp.renameTo(platformSceneFile)) {
                        sceneTemp.copyTo(platformSceneFile, overwrite = true)
                        sceneTemp.delete()
                    }
                    activeCharacterPackageFile.parentFile?.mkdirs()
                    temporaryPackage.copyTo(activeCharacterPackageFile, overwrite = true)
                    runOnUiThread {
                        hud.text = "CHARACTER IN SCENE • ${loaded.manifest.definition.name} • ${editable.vertices.size} VERTICES"
                        android.widget.Toast.makeText(this, "Character imported into the live 3D scene.", android.widget.Toast.LENGTH_LONG).show()
                    }
                } catch (failure: Exception) {
                    runOnUiThread {
                        android.widget.Toast.makeText(this, failure.message ?: "Character package import failed.", android.widget.Toast.LENGTH_LONG).show()
                    }
                } finally {
                    temporaryPackage.delete()
                }
            }, "character-package-import").start()
            return
        }
        if (requestCode == characterPackageExportRequestCode) {
            try {
                check(activeCharacterPackageFile.isFile) { "No character package is loaded." }
                val verified = com.devimpact.gamestudio.core.CharacterAssetPackageStore.load(activeCharacterPackageFile)
                contentResolver.openOutputStream(uri)?.use { output ->
                    activeCharacterPackageFile.inputStream().use { input -> input.copyTo(output) }
                } ?: error("Could not open the selected character package destination.")
                android.widget.Toast.makeText(this, "Exported ${verified.manifest.definition.name} character package.", android.widget.Toast.LENGTH_LONG).show()
            } catch (failure: Exception) {
                android.widget.Toast.makeText(this, failure.message ?: "Character package export failed.", android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == backupRequestCode) {
            try {
                persistProgress()
                val archive = java.io.File(cacheDir, "game-data-${System.currentTimeMillis()}.zip")
                val result = gameDataStore.createBackup(archive)
                contentResolver.openOutputStream(uri)?.use { output -> archive.inputStream().use { it.copyTo(output) } }
                    ?: error("Could not open the selected backup destination.")
                archive.delete()
                android.widget.Toast.makeText(this, "Backup verified: ${result.fileCount} files, ${result.totalBytes} bytes.", android.widget.Toast.LENGTH_LONG).show()
                runtimeHealth.log(RuntimeLogLevel.INFO, "backup", "Game data backup created with ${result.fileCount} files.")
            } catch (failure: Exception) {
                android.widget.Toast.makeText(this, failure.message ?: "Game data backup failed.", android.widget.Toast.LENGTH_LONG).show()
                if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR, "backup", failure.message ?: "Backup failed.")
            }
            return
        }
        if (requestCode == diagnosticsExportRequestCode) {
            try {
                val export = java.io.File(cacheDir, "runtime-diagnostics-${System.currentTimeMillis()}.txt")
                runtimeHealth.exportDiagnostics(export)
                contentResolver.openOutputStream(uri)?.use { output -> export.inputStream().use { it.copyTo(output) } }
                    ?: error("Could not open the selected diagnostics destination.")
                export.delete()
                android.widget.Toast.makeText(this, "Runtime diagnostics exported.", android.widget.Toast.LENGTH_LONG).show()
            } catch (failure: Exception) {
                android.widget.Toast.makeText(this, failure.message ?: "Diagnostics export failed.", android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == restoreRequestCode) {
            val archive = java.io.File(cacheDir, "restore-${System.currentTimeMillis()}.zip")
            try {
                contentResolver.openInputStream(uri)?.use { input -> archive.outputStream().use { input.copyTo(it) } }
                    ?: error("Could not read the selected backup.")
                val result = gameDataStore.restoreBackup(archive)
                loadSavedProgress()
                android.widget.Toast.makeText(this, "Restored ${result.restoredFiles} files (${result.restoredBytes} bytes).", android.widget.Toast.LENGTH_LONG).show()
                if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.INFO, "backup", "Restored ${result.restoredFiles} game data files.")
            } catch (failure: Exception) {
                android.widget.Toast.makeText(this, failure.message ?: "Game data restore failed.", android.widget.Toast.LENGTH_LONG).show()
                if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR, "restore", failure.message ?: "Restore failed.")
            } finally { archive.delete() }
            return
        }
        if (requestCode == importFolderRequestCode) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                Thread({
                    try {
                        val gltfEntry = findFirstGltfDocument(uri)
                            ?: error("The selected folder does not contain a .gltf file.")
                        val bytes = contentResolver.openInputStream(gltfEntry.first)?.use { it.readBytes() }
                            ?: error("Could not read the selected .gltf document.")
                        runnerRenderer.loadGltf(bytes) { relativePath -> readTreeResource(uri, gltfEntry.second, relativePath) }
                    } catch (failure: Exception) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this, failure.message ?: "glTF folder import failed", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }, "gltf-folder-import").start()
            } catch (failure: Exception) {
                android.widget.Toast.makeText(this, failure.message ?: "Could not access the selected folder", android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == sceneImportRequestCode) {
            try {
                val jsonText = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("Could not read the selected GPlatform scene.")
                Thread({
                    try {
                        val document = GameObjectSceneStore.decodeDocument(jsonText)
                        val report = runnerRenderer.setEditorSceneDocument(document)
                        platformSceneFile.parentFile?.mkdirs()
                        val temporarySceneFile = java.io.File(platformSceneFile.parentFile, platformSceneFile.name + ".tmp")
                        temporarySceneFile.writeText(GameObjectSceneStore.encodeDocument(document), Charsets.UTF_8)
                        if (!temporarySceneFile.renameTo(platformSceneFile)) {
                            temporarySceneFile.copyTo(platformSceneFile, overwrite = true)
                            temporarySceneFile.delete()
                        }
                        activeImportedSceneDocument = document
                        runOnUiThread {
                            val warningCount = report.warnings.size
                            val summary = "Scene loaded: ${report.renderedObjectCount} rendered objects, ${report.skippedObjectIds.size} skipped, $warningCount compatibility warnings."
                            android.widget.Toast.makeText(this, summary, android.widget.Toast.LENGTH_LONG).show()
                        }
                    } catch (failure: Exception) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this, failure.message ?: "GPlatform scene import failed.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }, "gplatform-scene-import").start()
            } catch (failure: Exception) {
                android.widget.Toast.makeText(this, failure.message ?: "Could not open the selected scene.", android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == sceneExportRequestCode) {
            try {
                val document = activeImportedSceneDocument ?: error("No imported scene is available to export.")
                val jsonText = GameObjectSceneStore.encodeDocument(document)
                contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(jsonText) }
                    ?: error("Could not open the selected scene destination.")
                android.widget.Toast.makeText(this, "GPlatform scene exported successfully.", android.widget.Toast.LENGTH_LONG).show()
            } catch (failure: Exception) {
                android.widget.Toast.makeText(this, failure.message ?: "GPlatform scene export failed.", android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode != importRequestCode) return
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read the selected GLB file.")
            Thread({
                try {
                    runnerRenderer.loadGltf(bytes)
                } catch (failure: Exception) {
                    runOnUiThread {
                        android.widget.Toast.makeText(this, failure.message ?: "GLB import failed", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }, "gltf-import").start()
        } catch (failure: Exception) {
            android.widget.Toast.makeText(this, failure.message ?: "GLB import failed", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun findFirstGltfDocument(treeUri: Uri): Pair<Uri, String>? {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        return findGltfInDirectory(treeUri, rootId, 0)
    }

    private fun findGltfInDirectory(treeUri: Uri, directoryId: String, depth: Int): Pair<Uri, String>? {
        if (depth > 12) return null
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directoryId)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2)
                if (name.endsWith(".gltf", ignoreCase = true)) {
                    return DocumentsContract.buildDocumentUriUsingTree(treeUri, id) to directoryId
                }
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val nested = findGltfInDirectory(treeUri, id, depth + 1)
                    if (nested != null) return nested
                }
            }
        }
        return null
    }

    private fun readTreeResource(treeUri: Uri, baseDirectoryId: String, relativePath: String): ByteArray? {
        val decoded = URLDecoder.decode(relativePath.replace("+", "%2B"), "UTF-8")
        if (decoded.startsWith("/") || decoded.contains(":")) return null
        val segments = decoded.split("/").filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty()) return null
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        var parentId = baseDirectoryId
        var found: Uri? = null
        segments.forEachIndexed { index, segment ->
            if (segment == "..") {
                parentId = findParentDirectory(treeUri, rootId, parentId, 0) ?: return null
                found = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
                return@forEachIndexed
            }
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            var childId: String? = null
            contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == segment) {
                        childId = cursor.getString(0)
                        break
                    }
                }
            }
            val id = childId ?: return null
            found = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
            if (index < segments.lastIndex) parentId = id
        }
        return found?.let { documentUri ->
            contentResolver.openInputStream(documentUri)?.use { it.readBytes() }
        }
    }

    private fun findParentDirectory(treeUri: Uri, rootId: String, targetId: String, depth: Int): String? {
        if (depth > 12 || targetId == rootId) return null
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE)
        contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val childId = cursor.getString(0)
                if (childId == targetId) return rootId
                if (cursor.getString(1) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val nested = findParentDirectory(treeUri, childId, targetId, depth + 1)
                    if (nested != null) return nested
                }
            }
        }
        return null
    }

    private fun loadSavedProgress() {
        runCatching {
            val result = gameDataStore.readSave("runner", saveCompatibility)
            val progress = RunnerProgressCodec.decode(result.envelope.payload)
            bestScore = progress.bestScore
            highestCoins = progress.highestCoins
            if (result.migrationSteps.isNotEmpty()) {
                gameDataStore.writeSave("runner", saveCompatibility.encode(RunnerProgressCodec.encode(progress), "1.0.0", System.currentTimeMillis()))
                if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.INFO, "save-migration", "Migrated save from schema ${result.migratedFromSchema}: ${result.migrationSteps.joinToString()}")
            }
        }.onFailure { failure ->
            if (!failure.message.orEmpty().contains("does not exist")) {
                if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.WARNING, "save-load", failure.message ?: "Could not load saved progress.")
            }
        }
    }

    private fun updateSavedProgress(frame: EngineSnapshot) {
        val nextBest = maxOf(bestScore, frame.score)
        val nextCoins = maxOf(highestCoins, frame.coins)
        if (nextBest != bestScore || nextCoins != highestCoins) {
            bestScore = nextBest
            highestCoins = nextCoins
            persistProgress()
        }
    }

    private fun persistProgress() {
        if (!::gameDataStore.isInitialized) return
        runCatching {
            val progress = RunnerProgressData(bestScore, highestCoins, System.currentTimeMillis())
            gameDataStore.writeSave("runner", saveCompatibility.encode(RunnerProgressCodec.encode(progress), "1.0.0", progress.updatedAtMillis))
        }.onFailure { if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.ERROR, "save-write", it.message ?: "Could not persist progress.") }
    }

    private fun hudOrNull(): TextView? = if (::hud.isInitialized) hud else null

    override fun onPause() {
        persistProgress()
        persistLivingWorld()
        persistSurvivalManagement()
        persistSimulationSuite()
        persistDiveRhythm()
        persistCombatPlatformerVr()
        if (::runtimeHealth.isInitialized) {
            runtimeHealth.setForeground(false)
            runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity paused.")
        }
        if (::adMob.isInitialized) adMob.onPause()
        super.onPause()
        surface.onPause()
        if (::sensorManager.isInitialized) sensorManager.unregisterListener(headPoseListener)
    }

    override fun onResume() {
        super.onResume()
        if (::runtimeHealth.isInitialized) {
            runtimeHealth.setForeground(true)
            runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity resumed.")
        }
        surface.onResume()
        if (::combatRuntime.isInitialized && combatRuntime.snapshot().vr.enabled) sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensorManager.registerListener(headPoseListener, it, SensorManager.SENSOR_DELAY_GAME) }
        if (::adMob.isInitialized) { adMob.onActivityResume(); adMob.onResume() }
    }

    override fun onDestroy() {
        persistLivingWorld()
        persistSurvivalManagement()
        persistSimulationSuite()
        persistDiveRhythm()
        persistCombatPlatformerVr()
        horrorTone?.release()
        horrorTone = null
        worldSaveExecutor.shutdown()
        runCatching { worldSaveExecutor.awaitTermination(2, TimeUnit.SECONDS) }
        if (::adMob.isInitialized) adMob.destroy()
        if (::runtimeHealth.isInitialized) {
            runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity destroyed.")
            runtimeHealth.close()
        }
        super.onDestroy()
    }
}

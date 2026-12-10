package com.devimpact.gamestudio.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.net.URLDecoder
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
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
import kotlin.math.abs

class MainActivity : Activity() {
    private lateinit var surface: GLSurfaceView
    private lateinit var hud: TextView
    private val engine = EndlessRunnerEngine()
    private lateinit var runnerRenderer: RunnerRenderer
    private val importRequestCode = 7312
    private val importFolderRequestCode = 7313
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
        gameDataStore = GameDataStore(java.io.File(filesDir, "game-data"))
        livingWorldSaveFile = java.io.File(filesDir, "game-data/living-world/world.json")
        livingWorld = LivingWorldSimulationRuntime(seed = BuildConfig.VERSION_CODE.toLong())
        if (livingWorldSaveFile.isFile) runCatching { livingWorld.restore(livingWorldSaveFile) }
        survivalSaveFile = java.io.File(filesDir, "game-data/survival-management/state.json")
        survivalRuntime = SurvivalManagementPuzzleRuntime()
        if (survivalSaveFile.isFile) runCatching { survivalRuntime.restore(survivalSaveFile) }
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
                if (inputScheme == "gamepad" && event.action == MotionEvent.ACTION_MOVE &&
                    event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                ) return handleGamepadMotion(event)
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
            }, LinearLayout.LayoutParams(-1, -2))
            addView(worldButton, LinearLayout.LayoutParams(-1, -2))
            addView(survivalButton, LinearLayout.LayoutParams(-1, -2))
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
        if (inputScheme != "keyboard" && inputScheme != "gamepad") return super.onKeyDown(keyCode, event)
        if (event.repeatCount > 0) return true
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
        if (::runtimeHealth.isInitialized) {
            runtimeHealth.setForeground(false)
            runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity paused.")
        }
        if (::adMob.isInitialized) adMob.onPause()
        super.onPause()
        surface.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::runtimeHealth.isInitialized) {
            runtimeHealth.setForeground(true)
            runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity resumed.")
        }
        surface.onResume()
        if (::adMob.isInitialized) { adMob.onActivityResume(); adMob.onResume() }
    }

    override fun onDestroy() {
        persistLivingWorld()
        persistSurvivalManagement()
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

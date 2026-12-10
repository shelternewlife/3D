package com.devimpact.gamestudio.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.net.URLDecoder
import android.graphics.Color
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
    private lateinit var adMob: AdMobController
    private lateinit var bannerSlot: FrameLayout
    private lateinit var nativeAdSlot: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runtimeHealth = RuntimeHealthRuntime(java.io.File(filesDir, "diagnostics"))
        runtimeHealth.installUncaughtExceptionHandler()
        runtimeHealth.startMemoryWatchdog(heapBudgetBytes = Runtime.getRuntime().maxMemory()) { used, budget ->
            runOnUiThread { hudOrNull()?.text = "MEMORY PRESSURE  ${used / (1024 * 1024)} / ${budget / (1024 * 1024)} MB" }
        }
        runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity created.")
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
            val deviceProfile = AndroidDevicePerformanceProfile.detect(this)
        runnerRenderer = RunnerRenderer(engine) { frame: EngineSnapshot ->
                runOnUiThread {
                    hud.text = if (frame.isGameOver) {
                        "GAME OVER  •  SCORE ${frame.score}  •  SWIPE TO RESTART"
                    } else {
                        "SCORE ${frame.score}     COINS ${frame.coins}     SPEED ${"%.1f".format(frame.speed)}"
                    }
                }
            }, onFrameTiming = { timestampNanos, frameTimeNanos ->
                if (frameTimeNanos > 0L) runtimeHealth.recordFrame(timestampNanos, frameTimeNanos)
            })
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
            addView(importFolderButton, LinearLayout.LayoutParams(-1, -2))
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

    private fun hudOrNull(): TextView? = if (::hud.isInitialized) hud else null

    override fun onPause() {
        if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity paused.")
        if (::adMob.isInitialized) adMob.onPause()
        super.onPause()
        surface.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::runtimeHealth.isInitialized) runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity resumed.")
        surface.onResume()
        if (::adMob.isInitialized) { adMob.onActivityResume(); adMob.onResume() }
    }

    override fun onDestroy() {
        if (::adMob.isInitialized) adMob.destroy()
        if (::runtimeHealth.isInitialized) {
            runtimeHealth.log(RuntimeLogLevel.INFO, "lifecycle", "Game activity destroyed.")
            runtimeHealth.close()
        }
        super.onDestroy()
    }
}

package com.devimpact.gamestudio.android

import android.app.Activity
import android.graphics.Color
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import com.devimpact.gamestudio.core.EndlessRunnerEngine
import com.devimpact.gamestudio.core.EngineSnapshot
import kotlin.math.abs

class MainActivity : Activity() {
    private lateinit var surface: GLSurfaceView
    private lateinit var hud: TextView
    private val engine = EndlessRunnerEngine()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                        if (engine.snapshot().isGameOver) {
                            engine.reset()
                            hud.text = "SCORE 0     COINS 0"
                        } else {
                            val dx = event.x - downX
                            val dy = event.y - downY
                            if (abs(dx) > abs(dy)) {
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
        }.apply {
            setEGLContextClientVersion(3)
            setRenderer(RunnerRenderer(engine) { frame: EngineSnapshot ->
                runOnUiThread {
                    hud.text = if (frame.isGameOver) {
                        "GAME OVER  •  SCORE ${frame.score}  •  SWIPE TO RESTART"
                    } else {
                        "SCORE ${frame.score}     COINS ${frame.coins}     SPEED ${"%.1f".format(frame.speed)}"
                    }
                }
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }

        hud = TextView(this).apply {
            text = "SCORE 0     COINS 0     SWIPE TO MOVE"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(22, 18, 22, 18)
            setBackgroundColor(0x77081120)
        }
        val controls = TextView(this).apply {
            text = "SWIPE LEFT / RIGHT TO MOVE     UP TO JUMP     DOWN TO SLIDE"
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(12, 14, 12, 18)
            setBackgroundColor(0x77081120)
        }
        val root = FrameLayout(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        root.addView(hud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
    }

    override fun onPause() {
        super.onPause()
        surface.onPause()
    }

    override fun onResume() {
        super.onResume()
        surface.onResume()
    }
}

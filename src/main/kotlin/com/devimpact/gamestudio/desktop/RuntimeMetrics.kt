package com.devimpact.gamestudio.desktop

data class RuntimeMetrics(
    val fps: Float = 0f,
    val frameTimeMs: Float = 0f,
    val elapsedSeconds: Float = 0f,
    val objectCount: Int = 0,
    val activeObjectCount: Int = 0,
    val state: String = "PLAYING",
    val renderer: String = "OpenGL",
    val diagnostics: String = "Waiting for the first rendered frame"
)

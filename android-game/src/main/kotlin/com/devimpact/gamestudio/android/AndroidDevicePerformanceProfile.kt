package com.devimpact.gamestudio.android

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.WindowManager

enum class AndroidPerformanceTier { LOW, BALANCED, HIGH }
enum class AndroidLayoutClass { COMPACT, PHONE, TABLET }

data class AndroidDeviceProfile(
    val tier: AndroidPerformanceTier,
    val layout: AndroidLayoutClass,
    val memoryClassMb: Int,
    val cpuCores: Int,
    val screenWidthDp: Int,
    val screenHeightDp: Int,
    val shadowMapResolution: Int,
    val renderScale: Float,
    val targetFrameRate: Int
) {
    companion object {
        fun detect(activity: Activity): AndroidDeviceProfile {
            val manager = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = manager.memoryClass.coerceAtLeast(128)
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val config = activity.resources.configuration
            val width = config.screenWidthDp.coerceAtLeast(1)
            val height = config.screenHeightDp.coerceAtLeast(1)
            val tier = when {
                memory < 192 || cores <= 4 -> AndroidPerformanceTier.LOW
                memory >= 384 && cores >= 8 -> AndroidPerformanceTier.HIGH
                else -> AndroidPerformanceTier.BALANCED
            }
            val layout = when {
                width < 360 -> AndroidLayoutClass.COMPACT
                width >= 600 -> AndroidLayoutClass.TABLET
                else -> AndroidLayoutClass.PHONE
            }
            val shadow = when (tier) {
                AndroidPerformanceTier.LOW -> 512
                AndroidPerformanceTier.BALANCED -> 1024
                AndroidPerformanceTier.HIGH -> 2048
            }
            val scale = when (tier) {
                AndroidPerformanceTier.LOW -> 0.70f
                AndroidPerformanceTier.BALANCED -> 0.85f
                AndroidPerformanceTier.HIGH -> 1.0f
            }
            return AndroidDeviceProfile(tier, layout, memory, cores, width, height, shadow, scale,
                if (tier == AndroidPerformanceTier.LOW) 30 else 60)
        }
    }
}

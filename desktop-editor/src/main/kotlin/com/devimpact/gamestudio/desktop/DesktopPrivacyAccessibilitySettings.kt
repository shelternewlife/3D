package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.AccessibilityPreferences
import com.devimpact.gamestudio.core.AccessibilityRuntime
import com.devimpact.gamestudio.core.AlternativeControlMode
import com.devimpact.gamestudio.core.ColorVisionMode
import com.devimpact.gamestudio.core.PrivacyPreferences
import com.devimpact.gamestudio.core.UserConsentLedger
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

internal object DesktopPrivacyAccessibilitySettings {
    var revision by mutableIntStateOf(0)
        private set
    val accessibility = AccessibilityRuntime()
    val consentLedger = UserConsentLedger()
    @Volatile var privacy: PrivacyPreferences = PrivacyPreferences()
        private set

    fun apply(values: java.util.Properties) {
        val colorMode = runCatching { ColorVisionMode.valueOf(values.getProperty("accessibility.colorVision", "STANDARD")) }.getOrDefault(ColorVisionMode.STANDARD)
        val controls = runCatching { AlternativeControlMode.valueOf(values.getProperty("accessibility.controls", "STANDARD")) }.getOrDefault(AlternativeControlMode.STANDARD)
        val scale = values.getProperty("accessibility.textScale", "1.0").toFloatOrNull()?.coerceIn(0.75f, 2.5f) ?: 1f
        val sensitivity = values.getProperty("accessibility.sensitivity", "1.0").toFloatOrNull()?.coerceIn(0.1f, 5f) ?: 1f
        accessibility.update(AccessibilityPreferences(
            colorVisionMode = colorMode, textScale = scale,
            localeTag = values.getProperty("accessibility.locale", "en"),
            alternativeControls = controls, sensitivity = sensitivity,
            reduceMotion = values.getProperty("accessibility.reduceMotion", "false").toBoolean()
        ))
        privacy = PrivacyPreferences(
            analytics = values.getProperty("privacy.analytics", "false").toBoolean(),
            crashReports = values.getProperty("privacy.crashReports", "false").toBoolean(),
            diagnosticTelemetry = values.getProperty("privacy.diagnostics", "false").toBoolean(),
            personalization = values.getProperty("privacy.personalization", "false").toBoolean(),
            targetedAdvertising = values.getProperty("privacy.targetedAds", "false").toBoolean()
        )
        revision++
    }

    fun recordExplicitConsent(subjectId: String, values: java.util.Properties, nowMillis: Long = System.currentTimeMillis()) {
        val purposes = mapOf("analytics" to "privacy.analytics", "crash-reports" to "privacy.crashReports",
            "diagnostics" to "privacy.diagnostics", "personalization" to "privacy.personalization",
            "targeted-advertising" to "privacy.targetedAds")
        purposes.forEach { (purpose, key) ->
            consentLedger.record(subjectId, purpose, values.getProperty(key, "false").toBoolean(), nowMillis, "project-privacy-v1")
        }
    }
}

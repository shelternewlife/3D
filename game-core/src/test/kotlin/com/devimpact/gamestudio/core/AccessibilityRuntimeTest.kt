package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class AccessibilityRuntimeTest {
    @Test fun textScaleSensitivityAndReducedMotionAreApplied() {
        val runtime = AccessibilityRuntime(AccessibilityPreferences(textScale = 1.5f, sensitivity = 2f, reduceMotion = true))
        assertEquals(24f, runtime.scaleText(16f), 0.001f)
        assertEquals(1f, runtime.scaleInput(0.8f), 0.001f)
        assertFalse(runtime.shouldAnimate())
    }

    @Test fun colorVisionModesUseDistinctSemanticPalette() {
        val normal = AccessibleColorPalette.forMode(ColorVisionMode.STANDARD)
        val safe = AccessibleColorPalette.forMode(ColorVisionMode.DEUTERANOPIA)
        assertNotEquals(normal.success, safe.success)
        assertNotEquals(safe.success, safe.danger)
    }

    @Test fun visibleTextCatalogFallsBackAndReportsMissingTranslations() {
        val catalog = VisibleTextCatalog(mapOf("en" to mapOf("save" to "Save"), "fr" to mapOf("save" to "Enregistrer")))
        assertEquals("Enregistrer", catalog.resolve("save", "fr-FR"))
        assertEquals("Save", catalog.resolve("save", "de"))
        assertEquals(setOf("cancel"), catalog.missingKeys("fr", setOf("save", "cancel")))
    }

    @Test fun alternativeControlMapperFallsBackToStandardBindings() {
        val mapper = AlternativeControlMapper(mapOf(
            AlternativeControlMode.STANDARD to mapOf("SPACE" to "jump"),
            AlternativeControlMode.LEFT_HANDED to mapOf("BUTTON_1" to "fire")
        ))
        assertEquals("fire", mapper.actionFor(AlternativeControlMode.LEFT_HANDED, "BUTTON_1"))
        assertEquals("jump", mapper.actionFor(AlternativeControlMode.LEFT_HANDED, "SPACE"))
    }
}

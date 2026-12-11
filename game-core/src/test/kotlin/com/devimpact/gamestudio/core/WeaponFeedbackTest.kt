package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WeaponFeedbackTest {
    @Test fun firingProducesMuzzleCasingTracerSoundAndRecoil() {
        val frame = WeaponFeedbackSystem.fromEvents(listOf(
            WeaponEvent(WeaponEventType.FIRED, "rifle-1", "character-1", amount = 0.6f, position = Float3(1f, 2f, 3f), direction = Float3(1f, 0f, 0f))
        ))
        assertTrue(frame.particles.any { it.kind == WeaponFeedbackKind.MUZZLE_FLASH })
        assertTrue(frame.particles.any { it.kind == WeaponFeedbackKind.EJECTED_CASING })
        assertTrue(frame.particles.any { it.kind == WeaponFeedbackKind.TRACER })
        assertTrue(frame.audioCues.contains(WeaponAudioCue.SHOT))
        assertEquals(0.6f, WeaponFeedbackSystem.totalRecoil(frame, "character-1"), 0.0001f)
        assertEquals(90f, frame.particles.first { it.kind == WeaponFeedbackKind.TRACER }.velocity.x, 0.0001f)
        assertEquals(-1f, frame.recoilImpulses.single().direction.x, 0.0001f)
    }

    @Test fun impactAndEmptyMagazineProduceDistinctFeedback() {
        val frame = WeaponFeedbackSystem.fromEvents(listOf(
            WeaponEvent(WeaponEventType.HIT, "rifle-1", "character-1", "target-1", position = Float3(0f, 0f, 4f)),
            WeaponEvent(WeaponEventType.EMPTY, "rifle-1", "character-1")
        ))
        assertTrue(frame.particles.any { it.kind == WeaponFeedbackKind.IMPACT_SPARK })
        assertTrue(frame.particles.any { it.kind == WeaponFeedbackKind.IMPACT_DUST })
        assertTrue(frame.audioCues.containsAll(listOf(WeaponAudioCue.IMPACT, WeaponAudioCue.EMPTY_CLICK)))
    }

    @Test fun particlesAndRecoilDecayOverTimeAndExpire() {
        val initial = WeaponFeedbackSystem.fromEvents(listOf(
            WeaponEvent(WeaponEventType.FIRED, "rifle-1", "character-1", amount = 1f, position = Float3())
        ))
        val middle = WeaponFeedbackSystem.advance(initial, 0.1f)
        assertTrue(middle.particles.size < initial.particles.size)
        assertTrue(WeaponFeedbackSystem.totalRecoil(middle, "character-1") < 1f)
        val expired = WeaponFeedbackSystem.advance(middle, 0.25f)
        assertTrue(expired.particles.none { it.kind == WeaponFeedbackKind.MUZZLE_FLASH })
        assertTrue(expired.recoilImpulses.isEmpty())
    }

    @Test fun weaponOperationExposesFeedbackWithoutManualEventTranslation() {
        val operation = WeaponOperation(
            WeaponBattleState(),
            listOf(WeaponEvent(WeaponEventType.FIRED, "smg-1", "character-1", amount = 0.2f, position = Float3()))
        )
        assertTrue(operation.feedback.audioCues.contains(WeaponAudioCue.SHOT))
        assertEquals(1, operation.feedback.recoilImpulses.size)
    }
}

package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterLifecycleAndFamilyTest {
    @Test fun ageProgressionChangesLifeStageAndVisibleCharacterBody() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Growing")
        val life = CharacterLifecycleSystem.create(scene, character.id, 5f)
        val grown = CharacterLifecycleSystem.setAge(scene, life, 17f)
        assertEquals(HumanLifeStage.ADOLESCENCE, grown.state.stage)
        assertTrue(character.character!!.height > life.birthHeight)
        val adult = CharacterLifecycleSystem.setAge(scene, grown.state, 72f)
        assertEquals(HumanLifeStage.ELDERLY, adult.state.stage)
        assertTrue(adult.profile.postureLeanDegrees > 0f)
        assertTrue(character.character!!.moveSpeed < life.baseMoveSpeed)
    }

    @Test fun agingEmitsStageTransitionEvents() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Age")
        val life = CharacterLifecycleSystem.create(scene, character.id, 17.9f)
        val result = CharacterLifecycleSystem.advance(scene, life, 100f, gameSecondsPerYear = 60f)
        assertTrue(result.events.any { it.to == HumanLifeStage.ADULTHOOD })
    }

    @Test fun romanticCommitmentRequiresAdultCharactersAndMutualConsent() {
        val scene = GameObjectScene()
        val a = scene.create(GameObjectType.CHARACTER, "A")
        val b = scene.create(GameObjectType.CHARACTER, "B")
        val lifeA = CharacterLifecycleSystem.create(scene, a.id, 25f)
        val lifeB = CharacterLifecycleSystem.create(scene, b.id, 24f)
        val social = SocialFamilyLifecycleSystem()
        assertNotNull(runCatching { social.dating(scene, lifeA, lifeB, false) }.exceptionOrNull())
        val dating = social.dating(scene, lifeA, lifeB, true).first
        assertEquals(RomanticStatus.DATING, dating.status)
        val married = social.marry(scene, lifeA, lifeB, true, 90f).first
        assertEquals(RomanticStatus.MARRIED, married.status)
        assertEquals(RomanticStatus.MARRIED, SocialFamilyLifecycleSystem(social.snapshot()).romanticBond(a.id, b.id)!!.status)
    }

    @Test fun minorsCannotEnterRomanticRelationships() {
        val scene = GameObjectScene()
        val a = scene.create(GameObjectType.CHARACTER, "Minor")
        val b = scene.create(GameObjectType.CHARACTER, "Adult")
        val social = SocialFamilyLifecycleSystem()
        assertNotNull(runCatching {
            social.dating(scene, CharacterLifecycleSystem.create(scene, a.id, 16f),
                CharacterLifecycleSystem.create(scene, b.id, 25f), true)
        }.exceptionOrNull())
    }

    @Test fun familyAndFriendshipContinueToUsePersistentSocialGraph() {
        val scene = GameObjectScene()
        val a = scene.create(GameObjectType.CHARACTER, "Parent")
        val b = scene.create(GameObjectType.CHARACTER, "Child")
        val graph = SocialRelationshipSystem()
        graph.setFamilyRelation(scene, a.id, b.id, FamilyRelation.PARENT)
        graph.interact(scene, a.id, b.id, SocialInteraction.help())
        assertEquals(FamilyRelation.CHILD, graph.familyRelation(b.id, a.id))
        assertTrue(graph.relationship(a.id, b.id)!!.trust > 0f)
    }
}

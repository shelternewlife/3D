package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SocialRelationshipSystemTest {
    private fun sceneWithCharacters(): Triple<GameObjectScene, GameObject, GameObject> {
        val scene = GameObjectScene()
        val first = scene.create(GameObjectType.CHARACTER, "First")
        val second = scene.create(GameObjectType.CHARACTER, "Second")
        return Triple(scene, first, second)
    }

    @Test fun positiveAndNegativeInteractionsChangeFriendshipTrustAndHostility() {
        val (scene, first, second) = sceneWithCharacters()
        val social = SocialRelationshipSystem()
        val helped = social.interact(scene, first.id, second.id, SocialInteraction.help())
        assertTrue(helped.bond.friendship > 0f)
        assertTrue(helped.bond.trust > 0f)
        assertTrue(helped.events.any { it.type == "INTERACTION_RECORDED" })
        val betrayal = social.interact(scene, first.id, second.id, SocialInteraction.betrayal())
        assertTrue(betrayal.bond.hostility > 0f)
        assertTrue(betrayal.bond.trust < helped.bond.trust)
    }

    @Test fun friendshipAndEnmityAreQueryableFromEitherCharacter() {
        val (scene, first, second) = sceneWithCharacters()
        val social = SocialRelationshipSystem()
        repeat(5) { social.interact(scene, first.id, second.id, SocialInteraction.help()) }
        assertTrue(social.friends(first.id).contains(second.id))
        assertTrue(social.friends(second.id).contains(first.id))
        repeat(2) { social.interact(scene, first.id, second.id, SocialInteraction.betrayal()) }
        assertTrue(social.enemies(first.id).contains(second.id))
    }

    @Test fun familyRelationsAreSymmetricAndParentChildDirectionIsReversed() {
        val (scene, parent, child) = sceneWithCharacters()
        val social = SocialRelationshipSystem()
        social.setFamilyRelation(scene, parent.id, child.id, FamilyRelation.PARENT)
        assertEquals(FamilyRelation.PARENT, social.familyRelation(parent.id, child.id))
        assertEquals(FamilyRelation.CHILD, social.familyRelation(child.id, parent.id))
        assertTrue(social.familyMembers(parent.id).contains(child.id))
        assertTrue(social.familyMembers(child.id).contains(parent.id))
    }

    @Test fun familyBondCoexistsWithFriendshipAndSurvivesSnapshotRestore() {
        val (scene, a, b) = sceneWithCharacters()
        val social = SocialRelationshipSystem()
        social.setFamilyRelation(scene, a.id, b.id, FamilyRelation.SIBLING)
        repeat(2) { social.interact(scene, a.id, b.id, SocialInteraction.help()) }
        val restored = SocialRelationshipSystem(social.snapshot())
        assertEquals(FamilyRelation.SIBLING, restored.familyRelation(a.id, b.id))
        assertTrue(restored.friends(a.id).contains(b.id))
    }

    @Test fun neglectedFriendshipFadesButFamilyKinshipRemains() {
        val (scene, a, b) = sceneWithCharacters()
        val c = scene.create(GameObjectType.CHARACTER, "Third")
        val social = SocialRelationshipSystem()
        social.setFamilyRelation(scene, a.id, b.id, FamilyRelation.SIBLING)
        repeat(5) { social.interact(scene, a.id, c.id, SocialInteraction.help()) }
        val events = social.advance(86400f, friendshipDecayPerDay = 100f)
        assertTrue(events.any { it.type == "FRIENDSHIP_FADED" })
        assertEquals(FamilyRelation.SIBLING, social.familyRelation(a.id, b.id))
    }

    @Test fun proximityInfluenceCountsNearbyFriendsAndEnemies() {
        val (scene, a, b) = sceneWithCharacters()
        val enemy = scene.create(GameObjectType.CHARACTER, "Enemy")
        b.transform = b.transform.copy(position = Float3(2f, 0f, 0f))
        enemy.transform = enemy.transform.copy(position = Float3(3f, 0f, 0f))
        val social = SocialRelationshipSystem()
        repeat(5) { social.interact(scene, a.id, b.id, SocialInteraction.help()) }
        repeat(3) { social.interact(scene, a.id, enemy.id, SocialInteraction.insult()) }
        social.interact(scene, a.id, enemy.id, SocialInteraction.betrayal())
        val influence = social.influence(scene, a.id, radius = 10f)
        assertTrue(influence.nearbySupport > 0f)
        assertTrue(influence.nearbyEnemies >= 1)
    }

    @Test fun removedCharactersLoseTheirRelationshipRecordsAndInvalidPairsAreRejected() {
        val (scene, a, b) = sceneWithCharacters()
        val social = SocialRelationshipSystem()
        social.interact(scene, a.id, b.id, SocialInteraction.conversation())
        assertEquals(1, social.removeCharacter(a.id))
        assertNull(social.relationship(a.id, b.id))
        assertNotNull(runCatching {
            social.interact(scene, a.id, a.id, SocialInteraction.help())
        }.exceptionOrNull())
    }
}

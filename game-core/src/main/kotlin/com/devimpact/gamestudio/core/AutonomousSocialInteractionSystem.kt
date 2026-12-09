package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class AutonomousSocialSettings(
    val interactionRadius: Float = 3.5f,
    val interactionIntervalSeconds: Float = 18f,
    val friendshipGain: Float = 2.5f,
    val trustGain: Float = 1.2f,
    val invitationFriendshipThreshold: Float = 58f,
    val invitationTrustThreshold: Float = 42f
) {
    init {
        require(interactionRadius.isFinite() && interactionRadius > 0f)
        require(interactionIntervalSeconds.isFinite() && interactionIntervalSeconds >= 1f)
        require(friendshipGain.isFinite() && friendshipGain > 0f)
        require(trustGain.isFinite() && trustGain > 0f)
        require(invitationFriendshipThreshold.isFinite() && invitationFriendshipThreshold in 0f..100f)
        require(invitationTrustThreshold.isFinite() && invitationTrustThreshold in 0f..100f)
    }
}

@Serializable
data class AutonomousSocialSnapshot(
    val pairCooldowns: Map<String, Float> = emptyMap(),
    val pendingRomanceInvitations: Set<String> = emptySet()
)

@Serializable
data class AutonomousSocialEvent(
    val type: String,
    val firstCharacterId: String,
    val secondCharacterId: String,
    val detail: String
)

/**
 * Proximity-driven autonomous social simulation. It creates ordinary conversations and friendship
 * through the existing social graph. Romance is an invitation only: it never fabricates consent.
 */
class AutonomousSocialInteractionSystem(
    private val settings: AutonomousSocialSettings = AutonomousSocialSettings(),
    initial: AutonomousSocialSnapshot = AutonomousSocialSnapshot()
) {
    private val cooldowns = initial.pairCooldowns.toMutableMap()
    private val invitations = initial.pendingRomanceInvitations.toMutableSet()

    fun advance(scene: GameObjectScene, characters: List<CharacterLifeState>,
                relationships: SocialRelationshipSystem, deltaSeconds: Float): List<AutonomousSocialEvent> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..60f)
        cooldowns.keys.toList().forEach { key ->
            cooldowns[key] = (cooldowns.getValue(key) - deltaSeconds).coerceAtLeast(0f)
        }
        val active = characters.filter { state ->
            val obj = scene.find(state.characterId)
            obj != null && obj.active && obj.type == GameObjectType.CHARACTER && obj.character != null
        }
        val events = mutableListOf<AutonomousSocialEvent>()
        for (i in active.indices) for (j in i + 1 until active.size) {
            val a = active[i]; val b = active[j]
            if (a.characterId == b.characterId) continue
            val key = pairKey(a.characterId, b.characterId)
            if ((cooldowns[key] ?: 0f) > 0f) continue
            val first = scene.find(a.characterId) ?: continue
            val second = scene.find(b.characterId) ?: continue
            val dx = first.transform.position.x - second.transform.position.x
            val dy = first.transform.position.y - second.transform.position.y
            val dz = first.transform.position.z - second.transform.position.z
            if (sqrt(dx * dx + dy * dy + dz * dz) > settings.interactionRadius) continue
            val existing = relationships.relationship(a.characterId, b.characterId)
            if (existing?.isEnemy == true) {
                val update = relationships.interact(scene, a.characterId, b.characterId,
                    SocialInteraction("HOSTILE_ENCOUNTER", hostilityDelta = 0.5f))
                events += AutonomousSocialEvent("HOSTILE_ENCOUNTER", update.bond.firstCharacterId,
                    update.bond.secondCharacterId, "Nearby hostile characters registered an encounter.")
            } else {
                val update = relationships.interact(scene, a.characterId, b.characterId,
                    SocialInteraction("AUTONOMOUS_CONVERSATION", friendshipDelta = settings.friendshipGain,
                        trustDelta = settings.trustGain, respectDelta = 0.25f))
                events += AutonomousSocialEvent("CONVERSATION", update.bond.firstCharacterId,
                    update.bond.secondCharacterId, "A proximity-based conversation changed the persistent social bond.")
                if (!existing?.isFriend.orFalse() && update.bond.isFriend) {
                    events += AutonomousSocialEvent("FRIENDSHIP_FORMED", update.bond.firstCharacterId,
                        update.bond.secondCharacterId, "Repeated positive interactions crossed the friendship threshold.")
                }
                val adultPair = a.ageYears >= 18f && b.ageYears >= 18f
                val family = update.bond.familyRelation != null
                val romanceReady = adultPair && !family &&
                    update.bond.friendship >= settings.invitationFriendshipThreshold &&
                    update.bond.trust >= settings.invitationTrustThreshold &&
                    !invitations.contains(key)
                if (romanceReady) {
                    invitations += key
                    events += AutonomousSocialEvent("ROMANCE_INVITATION_AVAILABLE", update.bond.firstCharacterId,
                        update.bond.secondCharacterId, "Mutual-interest threshold reached; explicit consent is required before dating.")
                }
            }
            cooldowns[key] = settings.interactionIntervalSeconds
        }
        return events
    }

    fun acceptRomanceInvitation(scene: GameObjectScene, first: CharacterLifeState, second: CharacterLifeState,
                                 family: SocialFamilyLifecycleSystem, mutualConsent: Boolean,
                                 sharedCommitment: Float = 0f): Pair<RomanticBond, List<SocialFamilyEvent>> {
        val key = pairKey(first.characterId, second.characterId)
        require(key in invitations) { "No autonomous romance invitation is pending for this pair." }
        require(mutualConsent) { "Both characters must explicitly consent." }
        val result = family.dating(scene, first, second, mutualConsent, sharedCommitment)
        invitations.remove(key)
        return result
    }

    fun declineRomanceInvitation(firstId: String, secondId: String): Boolean =
        invitations.remove(pairKey(firstId, secondId))

    fun snapshot() = AutonomousSocialSnapshot(cooldowns.toMap(), invitations.toSet())

    private fun pairKey(a: String, b: String) = if (a < b) "$a|$b" else "$b|$a"
    private fun Boolean?.orFalse() = this ?: false
}

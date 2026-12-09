package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class FamilyRelation {
    PARENT, CHILD, SIBLING, SPOUSE, PARTNER, GRANDPARENT, GRANDCHILD, OTHER_RELATIVE
}

@Serializable
data class SocialBond(
    val firstCharacterId: String,
    val secondCharacterId: String,
    val friendship: Float = 0f,
    val hostility: Float = 0f,
    val trust: Float = 0f,
    val respect: Float = 0f,
    /** Relation of firstCharacterId to secondCharacterId. */
    val familyRelation: FamilyRelation? = null,
    val interactions: Int = 0,
    val secondsSinceInteraction: Float = 0f
) {
    init {
        require(firstCharacterId.isNotBlank() && secondCharacterId.isNotBlank() && firstCharacterId < secondCharacterId)
        require(listOf(friendship, hostility, trust, respect).all { it.isFinite() && it in -100f..100f })
        require(interactions >= 0 && secondsSinceInteraction.isFinite() && secondsSinceInteraction >= 0f)
    }
    val isFriend: Boolean get() = friendship >= 35f && hostility < 40f
    val isEnemy: Boolean get() = hostility >= 55f || friendship <= -55f
    val isFamily: Boolean get() = familyRelation != null
}

@Serializable
data class SocialSystemSnapshot(val bonds: List<SocialBond> = emptyList()) {
    init {
        require(bonds.map { socialKey(it.firstCharacterId, it.secondCharacterId) }.distinct().size == bonds.size)
    }
}

@Serializable
data class SocialInteraction(
    val type: String,
    val friendshipDelta: Float = 0f,
    val hostilityDelta: Float = 0f,
    val trustDelta: Float = 0f,
    val respectDelta: Float = 0f
) {
    init {
        require(type.isNotBlank() && type.length <= 48)
        require(listOf(friendshipDelta, hostilityDelta, trustDelta, respectDelta).all { it.isFinite() })
    }

    companion object {
        fun conversation() = SocialInteraction("CONVERSATION", friendshipDelta = 2f, trustDelta = 1f)
        fun help() = SocialInteraction("HELP", friendshipDelta = 8f, hostilityDelta = -5f, trustDelta = 12f, respectDelta = 5f)
        fun gift() = SocialInteraction("GIFT", friendshipDelta = 6f, trustDelta = 4f)
        fun betrayal() = SocialInteraction("BETRAYAL", friendshipDelta = -25f, hostilityDelta = 30f, trustDelta = -40f, respectDelta = -15f)
        fun insult() = SocialInteraction("INSULT", friendshipDelta = -8f, hostilityDelta = 12f, respectDelta = -5f)
        fun reconcile() = SocialInteraction("RECONCILIATION", friendshipDelta = 12f, hostilityDelta = -18f, trustDelta = 8f)
    }
}

@Serializable
data class SocialEvent(
    val type: String,
    val firstCharacterId: String,
    val secondCharacterId: String,
    val detail: String
)

data class SocialUpdate(val bond: SocialBond, val events: List<SocialEvent>)

data class SocialInfluence(
    val friendship: Float,
    val hostility: Float,
    val trust: Float,
    val nearbySupport: Float,
    val nearbyEnemies: Int
)

/** Persistent pairwise friendship, hostility, trust, respect and family relationships. */
class SocialRelationshipSystem(initial: SocialSystemSnapshot = SocialSystemSnapshot()) {
    private val bonds = linkedMapOf<String, SocialBond>().apply {
        initial.bonds.forEach { put(socialKey(it.firstCharacterId, it.secondCharacterId), it) }
    }

    fun relationship(firstId: String, secondId: String): SocialBond? {
        require(firstId != secondId)
        return bonds[socialKey(firstId, secondId)]
    }

    fun allRelationships(characterId: String): List<SocialBond> =
        bonds.values.filter { it.firstCharacterId == characterId || it.secondCharacterId == characterId }
            .sortedBy { if (it.firstCharacterId == characterId) it.secondCharacterId else it.firstCharacterId }

    fun friends(characterId: String): List<String> = allRelationships(characterId)
        .filter { it.isFriend }.map { other(it, characterId) }

    fun enemies(characterId: String): List<String> = allRelationships(characterId)
        .filter { it.isEnemy }.map { other(it, characterId) }

    fun familyMembers(characterId: String): List<String> = allRelationships(characterId)
        .filter { it.isFamily }.map { other(it, characterId) }

    fun familyRelation(fromId: String, toId: String): FamilyRelation? {
        val bond = relationship(fromId, toId) ?: return null
        val relation = bond.familyRelation ?: return null
        if (bond.firstCharacterId == fromId) return relation
        return when (relation) {
            FamilyRelation.PARENT -> FamilyRelation.CHILD
            FamilyRelation.CHILD -> FamilyRelation.PARENT
            FamilyRelation.GRANDPARENT -> FamilyRelation.GRANDCHILD
            FamilyRelation.GRANDCHILD -> FamilyRelation.GRANDPARENT
            else -> relation
        }
    }

    fun registerCharacter(scene: GameObjectScene, characterId: String) {
        requireCharacter(scene, characterId)
    }

    fun setFamilyRelation(scene: GameObjectScene, firstId: String, secondId: String, relation: FamilyRelation): SocialBond {
        require(firstId != secondId) { "A character cannot be related to itself." }
        requireCharacter(scene, firstId)
        requireCharacter(scene, secondId)
        val (first, second, normalizedRelation) = normalize(firstId, secondId, relation)
        val key = socialKey(first, second)
        val previous = bonds[key]
        require(previous?.familyRelation == null || previous.familyRelation == normalizedRelation) {
            "A different family relationship is already registered for this pair."
        }
        val updated = (previous ?: SocialBond(first, second)).copy(
            familyRelation = normalizedRelation,
            friendship = maxOf(previous?.friendship ?: 0f, 20f),
            trust = maxOf(previous?.trust ?: 0f, 25f)
        )
        bonds[key] = updated
        return updated
    }

    fun removeFamilyRelation(firstId: String, secondId: String): Boolean {
        val key = socialKey(firstId, secondId)
        val bond = bonds[key] ?: return false
        if (bond.familyRelation == null) return false
        val updated = bond.copy(familyRelation = null)
        if (updated.friendship == 0f && updated.hostility == 0f && updated.trust == 0f &&
            updated.respect == 0f && updated.interactions == 0) bonds.remove(key) else bonds[key] = updated
        return true
    }

    fun interact(scene: GameObjectScene, firstId: String, secondId: String, interaction: SocialInteraction): SocialUpdate {
        require(firstId != secondId) { "A character cannot interact socially with itself." }
        requireCharacter(scene, firstId)
        requireCharacter(scene, secondId)
        val (a, b) = ordered(firstId, secondId)
        val key = socialKey(a, b)
        val previous = bonds[key] ?: SocialBond(a, b)
        val next = previous.copy(
            friendship = (previous.friendship + interaction.friendshipDelta).coerceIn(-100f, 100f),
            hostility = (previous.hostility + interaction.hostilityDelta).coerceIn(0f, 100f),
            trust = (previous.trust + interaction.trustDelta).coerceIn(-100f, 100f),
            respect = (previous.respect + interaction.respectDelta).coerceIn(-100f, 100f),
            interactions = previous.interactions + 1,
            secondsSinceInteraction = 0f
        )
        bonds[key] = next
        val events = mutableListOf(SocialEvent("INTERACTION_RECORDED", a, b, interaction.type))
        if (!previous.isFriend && next.isFriend) events += SocialEvent("FRIENDSHIP_FORMED", a, b, "Friendship threshold reached.")
        if (previous.isFriend && !next.isFriend) events += SocialEvent("FRIENDSHIP_LOST", a, b, "Friendship threshold was lost.")
        if (!previous.isEnemy && next.isEnemy) events += SocialEvent("ENMITY_FORMED", a, b, "Hostility threshold reached.")
        if (previous.isEnemy && !next.isEnemy) events += SocialEvent("ENMITY_ENDED", a, b, "Hostility fell below the enemy threshold.")
        return SocialUpdate(next, events)
    }

    /** Time-based relationship cooling: neglected non-family friendships fade gradually. */
    fun advance(deltaSeconds: Float, friendshipDecayPerDay: Float = 1.5f, hostilityDecayPerDay: Float = 0.25f): List<SocialEvent> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        require(friendshipDecayPerDay.isFinite() && friendshipDecayPerDay >= 0f)
        require(hostilityDecayPerDay.isFinite() && hostilityDecayPerDay >= 0f)
        if (deltaSeconds == 0f) return emptyList()
        val events = mutableListOf<SocialEvent>()
        bonds.entries.toList().forEach { (key, old) ->
            val elapsed = old.secondsSinceInteraction + deltaSeconds
            val days = deltaSeconds / 86400f
            val friendship = if (old.familyRelation != null) old.friendship else
                approachZero(old.friendship, friendshipDecayPerDay * days)
            val hostility = approachZero(old.hostility, hostilityDecayPerDay * days)
            val next = old.copy(friendship = friendship, hostility = hostility, secondsSinceInteraction = elapsed)
            bonds[key] = next
            if (old.isFriend && !next.isFriend) events += SocialEvent("FRIENDSHIP_FADED", old.firstCharacterId, old.secondCharacterId, "Friendship faded through neglect.")
            if (old.isEnemy && !next.isEnemy) events += SocialEvent("HOSTILITY_FADED", old.firstCharacterId, old.secondCharacterId, "Hostility faded over time.")
        }
        return events
    }

    /** Calculates real proximity support/enemy presence from active character transforms. */
    fun influence(scene: GameObjectScene, characterId: String, radius: Float = 20f): SocialInfluence {
        require(radius.isFinite() && radius > 0f)
        val character = requireCharacter(scene, characterId)
        val relations = allRelationships(characterId)
        val friends = relations.filter { it.isFriend }
        val enemies = relations.filter { it.isEnemy }
        val nearbyFriends = friends.mapNotNull { bond ->
            val id = other(bond, characterId)
            val candidate = scene.find(id)?.takeIf { it.active && it.type == GameObjectType.CHARACTER } ?: return@mapNotNull null
            val dx = candidate.transform.position.x - character.transform.position.x
            val dy = candidate.transform.position.y - character.transform.position.y
            val dz = candidate.transform.position.z - character.transform.position.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (distance > radius) null else (bond.trust.coerceIn(0f, 100f) / 100f) * (1f - distance / radius)
        }
        val nearbyEnemies = enemies.count { bond ->
            val candidate = scene.find(other(bond, characterId))?.takeIf { it.active && it.type == GameObjectType.CHARACTER } ?: return@count false
            val dx = candidate.transform.position.x - character.transform.position.x
            val dy = candidate.transform.position.y - character.transform.position.y
            val dz = candidate.transform.position.z - character.transform.position.z
            dx * dx + dy * dy + dz * dz <= radius * radius
        }
        val average = if (relations.isEmpty()) 0f else relations.sumOf { it.friendship.toDouble() }.toFloat() / relations.size
        val hostility = if (relations.isEmpty()) 0f else relations.sumOf { it.hostility.toDouble() }.toFloat() / relations.size
        val trust = if (relations.isEmpty()) 0f else relations.sumOf { it.trust.toDouble() }.toFloat() / relations.size
        return SocialInfluence(average, hostility, trust, (nearbyFriends.sum() / 2f).coerceIn(0f, 1f), nearbyEnemies)
    }

    fun removeCharacter(characterId: String): Int {
        val keys = bonds.filterValues { it.firstCharacterId == characterId || it.secondCharacterId == characterId }.keys.toList()
        keys.forEach(bonds::remove)
        return keys.size
    }

    fun snapshot(): SocialSystemSnapshot = SocialSystemSnapshot(bonds.values.toList())

    private fun requireCharacter(scene: GameObjectScene, id: String): GameObject {
        val obj = scene.find(id) ?: error("Character '$id' does not exist in the scene.")
        require(obj.active && obj.type == GameObjectType.CHARACTER && obj.character != null) {
            "Social relationships require active character objects."
        }
        return obj
    }

    private fun normalize(first: String, second: String, relation: FamilyRelation): Triple<String, String, FamilyRelation> {
        if (first < second) return Triple(first, second, relation)
        val inverse = when (relation) {
            FamilyRelation.PARENT -> FamilyRelation.CHILD
            FamilyRelation.CHILD -> FamilyRelation.PARENT
            FamilyRelation.GRANDPARENT -> FamilyRelation.GRANDCHILD
            FamilyRelation.GRANDCHILD -> FamilyRelation.GRANDPARENT
            else -> relation
        }
        return Triple(second, first, inverse)
    }

    private fun ordered(first: String, second: String): Pair<String, String> =
        if (first < second) first to second else second to first

    private fun other(bond: SocialBond, characterId: String): String =
        if (bond.firstCharacterId == characterId) bond.secondCharacterId else bond.firstCharacterId

    private fun approachZero(value: Float, amount: Float): Float =
        if (value > 0f) (value - amount).coerceAtLeast(0f) else (value + amount).coerceAtMost(0f)
}

private fun socialKey(first: String, second: String): String =
    if (first < second) "$first|$second" else "$second|$first"

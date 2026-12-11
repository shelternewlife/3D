package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class RomanticStatus { NONE, DATING, ENGAGED, MARRIED, SEPARATED, DIVORCED }

@Serializable
data class RomanticBond(
    val firstCharacterId: String,
    val secondCharacterId: String,
    val status: RomanticStatus,
    val sinceGameDays: Float = 0f,
    val sharedCommitment: Float = 0f,
    val mutualConsentRecorded: Boolean = true
) {
    init {
        require(firstCharacterId.isNotBlank() && secondCharacterId.isNotBlank() && firstCharacterId < secondCharacterId)
        require(sinceGameDays.isFinite() && sinceGameDays >= 0f)
        require(sharedCommitment.isFinite() && sharedCommitment in 0f..100f)
    }
}

@Serializable
data class SocialFamilySnapshot(val romanticBonds: List<RomanticBond> = emptyList()) {
    init {
        require(romanticBonds.map { it.firstCharacterId + "|" + it.secondCharacterId }.distinct().size == romanticBonds.size)
    }
}

@Serializable
data class SocialFamilyEvent(val type: String, val firstId: String, val secondId: String, val detail: String)

/** Explicit consensual adult romance/marriage layered over the existing friendship, trust and kinship graph. */
class SocialFamilyLifecycleSystem(initial: SocialFamilySnapshot = SocialFamilySnapshot()) {
    private val bonds = linkedMapOf<String, RomanticBond>().apply {
        initial.romanticBonds.forEach { put(key(it.firstCharacterId, it.secondCharacterId), it) }
    }

    fun romanticBond(firstId: String, secondId: String): RomanticBond? {
        require(firstId != secondId)
        return bonds[key(firstId, secondId)]
    }

    fun dating(scene: GameObjectScene, first: CharacterLifeState, second: CharacterLifeState,
               mutualConsent: Boolean, sharedCommitment: Float = 0f): Pair<RomanticBond, List<SocialFamilyEvent>> =
        establish(scene, first, second, RomanticStatus.DATING, mutualConsent, sharedCommitment)

    fun engage(scene: GameObjectScene, first: CharacterLifeState, second: CharacterLifeState,
               mutualConsent: Boolean, sharedCommitment: Float): Pair<RomanticBond, List<SocialFamilyEvent>> =
        establish(scene, first, second, RomanticStatus.ENGAGED, mutualConsent, sharedCommitment)

    fun marry(scene: GameObjectScene, first: CharacterLifeState, second: CharacterLifeState,
              mutualConsent: Boolean, sharedCommitment: Float): Pair<RomanticBond, List<SocialFamilyEvent>> {
        val result = establish(scene, first, second, RomanticStatus.MARRIED, mutualConsent, sharedCommitment)
        return result
    }

    fun separate(firstId: String, secondId: String, divorce: Boolean = false): Pair<RomanticBond?, List<SocialFamilyEvent>> {
        val k = key(firstId, secondId)
        val old = bonds[k] ?: return null to emptyList()
        require(old.status == RomanticStatus.MARRIED || old.status == RomanticStatus.DATING ||
            old.status == RomanticStatus.ENGAGED || old.status == RomanticStatus.SEPARATED)
        val next = old.copy(status = if (divorce) RomanticStatus.DIVORCED else RomanticStatus.SEPARATED)
        bonds[k] = next
        return next to listOf(SocialFamilyEvent(if (divorce) "DIVORCE" else "SEPARATION",
            next.firstCharacterId, next.secondCharacterId, "Relationship status changed to ${next.status}."))
    }

    fun advance(deltaGameDays: Float): List<SocialFamilyEvent> {
        require(deltaGameDays.isFinite() && deltaGameDays in 0f..36500f)
        if (deltaGameDays == 0f) return emptyList()
        bonds.entries.toList().forEach { (k, v) ->
            if (v.status == RomanticStatus.DATING || v.status == RomanticStatus.ENGAGED || v.status == RomanticStatus.MARRIED)
                bonds[k] = v.copy(sinceGameDays = v.sinceGameDays + deltaGameDays)
        }
        return emptyList()
    }

    fun snapshot() = SocialFamilySnapshot(bonds.values.toList())
    fun relationshipsOf(characterId: String) = bonds.values.filter {
        it.firstCharacterId == characterId || it.secondCharacterId == characterId
    }

    private fun establish(scene: GameObjectScene, first: CharacterLifeState, second: CharacterLifeState,
                          status: RomanticStatus, mutualConsent: Boolean, commitment: Float): Pair<RomanticBond, List<SocialFamilyEvent>> {
        require(first.characterId != second.characterId)
        require(first.ageYears >= 18f && second.ageYears >= 18f) { "Romantic relationships require both characters to be adults (18+)." }
        require(mutualConsent) { "Both characters must explicitly consent." }
        require(commitment.isFinite() && commitment in 0f..100f)
        for (id in listOf(first.characterId, second.characterId)) {
            val obj = scene.find(id) ?: error("Character '$id' not found.")
            require(obj.active && obj.type == GameObjectType.CHARACTER && obj.character != null)
        }
        val k = key(first.characterId, second.characterId)
        val previous = bonds[k]
        require(previous == null || previous.status == RomanticStatus.NONE ||
            previous.status == RomanticStatus.SEPARATED || previous.status == RomanticStatus.DIVORCED ||
            previous.status == status) { "An active romantic commitment already exists for this pair." }
        val a = minOf(first.characterId, second.characterId)
        val b = maxOf(first.characterId, second.characterId)
        val next = RomanticBond(a, b, status, previous?.sinceGameDays ?: 0f, commitment, true)
        bonds[k] = next
        val eventType = when (status) {
            RomanticStatus.DATING -> "DATING_STARTED"
            RomanticStatus.ENGAGED -> "ENGAGEMENT"
            RomanticStatus.MARRIED -> "MARRIAGE"
            else -> "ROMANCE_STATUS_CHANGED"
        }
        return next to listOf(SocialFamilyEvent(eventType, a, b, "Mutual consent recorded; status=$status."))
    }

    private fun key(a: String, b: String) = if (a < b) "$a|$b" else "$b|$a"
}

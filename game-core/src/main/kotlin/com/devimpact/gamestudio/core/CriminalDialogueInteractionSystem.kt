package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class CriminalDialogueInteraction(
    val id: String,
    val actorId: String,
    val targetId: String,
    val dialogue: DialogueSessionSnapshot,
    val deceptionId: String? = null,
    val deceptionExposed: Boolean? = null,
    val trustAfter: Float? = null,
    val completed: Boolean = false
) {
    init {
        require(id.isNotBlank() && actorId.isNotBlank() && targetId.isNotBlank())
        require(actorId != targetId)
        require(trustAfter == null || trustAfter.isFinite() && trustAfter in 0f..100f)
    }
}

/**
 * Connects the existing branching DialogueSystem to live character/document interactions.
 * It deliberately delegates document verification and financial consequences to CriminalWorldExpansionSystem.
 */
class CriminalDialogueInteractionSystem(
    private val scene: GameObjectScene,
    private val criminalWorld: CriminalWorldExpansionSystem,
    initial: List<CriminalDialogueInteraction> = emptyList()
) {
    private val interactions = linkedMapOf<String, CriminalDialogueInteraction>()
    private val sessions = linkedMapOf<String, DialogueSystem>()

    init {
        initial.forEach { record ->
            require(record.id !in interactions)
            interactions[record.id] = record
            sessions[record.id] = DialogueSystem(definition(record.id), record.dialogue)
        }
    }

    fun snapshot(): List<CriminalDialogueInteraction> = interactions.values.toList()

    fun interaction(id: String): CriminalDialogueInteraction? = interactions[id]

    fun start(id: String, actorId: String, targetId: String): CriminalDialogueInteraction {
        require(id.isNotBlank() && id !in interactions && actorId != targetId)
        val actor = scene.find(actorId) ?: error("Dialogue actor does not exist.")
        val target = scene.find(targetId) ?: error("Dialogue target does not exist.")
        require(actor.active && actor.character != null && target.active && target.character != null)
        require(criminalWorld.snapshot().documents.any {
            it.bearerId == actorId && it.kind == CriminalDocumentKind.IDENTITY
        }) { "The actor must carry an identity document before this interaction." }
        val runtime = DialogueSystem(definition(id))
        val record = CriminalDialogueInteraction(id, actorId, targetId, runtime.snapshot())
        sessions[id] = runtime
        interactions[id] = record
        return record
    }

    fun currentNode(id: String): DialogueNode =
        sessions[id]?.currentNode() ?: error("Dialogue interaction does not exist.")

    fun availableChoices(id: String): List<DialogueChoice> =
        sessions[id]?.availableChoices() ?: error("Dialogue interaction does not exist.")

    fun choose(id: String, choiceId: String, trust: Float = 50f): CriminalDialogueInteraction {
        require(trust.isFinite() && trust in 0f..100f)
        val record = interactions[id] ?: error("Dialogue interaction does not exist.")
        check(!record.completed) { "Dialogue interaction has already ended." }
        val runtime = sessions[id] ?: error("Dialogue runtime is unavailable.")
        val result = runtime.choose(choiceId)
        var next = record.copy(dialogue = result.snapshot, completed = result.snapshot.completed)
        if (choiceId == "present_identity") {
            val deception = criminalWorld.presentDocument(
                "dialogue-deception:" + id,
                record.actorId,
                record.targetId,
                "IDENTITY_CLAIM",
                trust
            )
            next = next.copy(
                deceptionId = deception.id,
                deceptionExposed = deception.exposed,
                trustAfter = deception.trustAfter
            )
        }
        interactions[id] = next
        return next
    }

    /** Executes the real wallet transfer/report only after the dialogue produced a trusted, unexposed claim. */
    fun completeFinancialDeception(id: String, amountMinor: Long): CriminalDeception {
        val record = interactions[id] ?: error("Dialogue interaction does not exist.")
        check(record.completed) { "The dialogue must be completed first." }
        check("accept_claim" in record.dialogue.selectedChoices && "challenge_claim" !in record.dialogue.selectedChoices) {\n            "The target challenged the identity claim instead of accepting it."\n        }\n        check(record.deceptionId != null && record.deceptionExposed == false && (record.trustAfter ?: 0f) >= 60f) {
            "The target did not accept the identity claim."
        }
        return criminalWorld.executeDocumentFraud(record.deceptionId, amountMinor)
    }

    private fun definition(id: String) = DialogueDefinition(
        id = "criminal-document-dialogue:" + id,
        startNodeId = "opening",
        nodes = listOf(
            DialogueNode(
                "opening", "Target", "The target asks you to identify yourself and explain your business.",
                listOf(
                    DialogueChoice("present_identity", "Present identity document", "response"),
                    DialogueChoice("end_conversation", "End the conversation", "ended")
                )
            ),
            DialogueNode(
                "response", "Target", "The document has been presented. The target considers the claim.",
                listOf(
                    DialogueChoice("accept_claim", "Accept the explanation", "ended"),
                    DialogueChoice("challenge_claim", "Challenge the explanation", "ended")
                )
            ),
            DialogueNode("ended", "Target", "The conversation has ended.", emptyList(), terminal = true)
        )
    )
}

/**
 * Converts a stopped vehicle pursuit into a lawful arrest attempt.
 * A valid judicial warrant, a registered officer, physical proximity and a free custody cell are required.
 */
object CriminalPursuitArrestBridge {
    fun arrest(
        scene: GameObjectScene,
        criminalWorld: CriminalWorldExpansionSystem,
        police: PoliceSystem,
        pursuitId: String,
        warrantId: String,
        officerId: String,
        holdingFacilityId: String,
        interactionRadius: Float = 4f
    ): PoliceCustody {
        val pursuit = criminalWorld.pursuit(pursuitId) ?: error("Pursuit does not exist.")
        require(pursuit.status == CriminalVehiclePursuitStatus.STOPPED) {
            "The suspect vehicle must be stopped before an arrest can be attempted."
        }
        val warrant = police.warrant(warrantId) ?: error("A valid judicial arrest warrant is required.")
        val vehicle = scene.find(pursuit.suspectVehicleId) ?: error("Suspect vehicle is missing.")
        require(vehicle.active && vehicle.vehicle != null)
        val occupants = police.transport.passengers(vehicle.id).map { it.characterId }
        require(warrant.accusedId in occupants) {
            "The warrant's accused person must be an occupant of the stopped suspect vehicle."
        }
        val officer = scene.find(officerId) ?: error("Officer is missing.")
        val suspect = scene.find(warrant.accusedId) ?: error("Accused person is missing.")
        require(officer.active && suspect.active)
        val dx = officer.transform.position.x - suspect.transform.position.x
        val dy = officer.transform.position.y - suspect.transform.position.y
        val dz = officer.transform.position.z - suspect.transform.position.z
        val distance = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
        require(distance <= interactionRadius) {
            "The officer must physically reach the suspect before executing the warrant."
        }
        return police.executeArrest(warrantId, officerId, holdingFacilityId, interactionRadius)
    }
}

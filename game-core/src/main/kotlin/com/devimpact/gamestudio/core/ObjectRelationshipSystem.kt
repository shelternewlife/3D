package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

/**
 * Semantic links between scene objects. This graph is separate from transform parenting:
 * it describes gameplay meaning without changing world transforms.
 */
@Serializable
enum class ObjectRelationType(val directed: Boolean, val acyclic: Boolean = false) {
    ATTACHED_TO(true),
    CONTAINS(true, acyclic = true),
    CONNECTED_TO(false),
    CONSTRAINS(true),
    DEPENDS_ON(true, acyclic = true),
    TARGETS(true),
    OWNS(true),
    CONTROLS(true),
    FOLLOWS(true),
    SUPPORTS(true),
    BLOCKS(true),
    INTERACTS_WITH(false),
    CUSTOM(false)
}

@Serializable
data class ObjectRelationship(
    val sourceObjectId: String,
    val targetObjectId: String,
    val type: ObjectRelationType,
    val strength: Float = 1f,
    val label: String? = null,
    val enabled: Boolean = true
) {
    init {
        require(sourceObjectId.isNotBlank() && targetObjectId.isNotBlank())
        require(sourceObjectId != targetObjectId) { "An object cannot have a relationship with itself." }
        require(strength.isFinite() && strength in 0f..1f)
        require(label == null || label.length <= 96)
    }
}

@Serializable
data class ObjectRelationshipSnapshot(val relationships: List<ObjectRelationship> = emptyList()) {
    init {
        require(relationships.map(::objectRelationshipKey).distinct().size == relationships.size) {
            "A relationship snapshot cannot contain duplicate links."
        }
    }
}

@Serializable
enum class RelationshipDirection { OUTGOING, INCOMING, EITHER }

@Serializable
data class RelatedSceneObject(
    val objectId: String,
    val relationship: ObjectRelationship,
    val direction: RelationshipDirection
)

/**
 * Persistent semantic relationship graph for GameObjectScene objects.
 *
 * It validates endpoints against the scene, maintains directed/undirected links,
 * prevents cycles for containment and dependency graphs, and supports querying,
 * strength updates, removal and snapshot restoration.
 */
class ObjectRelationshipSystem(initial: ObjectRelationshipSnapshot = ObjectRelationshipSnapshot()) {
    private val links = linkedMapOf<String, ObjectRelationship>()

    init {
        initial.relationships.forEach { link ->
            links[objectRelationshipKey(link)] = link
        }
        validateAcyclicGraphs()
    }

    fun allRelationships(): List<ObjectRelationship> =
        links.values.sortedWith(compareBy<ObjectRelationship> { it.type.name }
            .thenBy { it.sourceObjectId }.thenBy { it.targetObjectId })

    fun relationshipsOf(objectId: String): List<ObjectRelationship> {
        require(objectId.isNotBlank())
        return links.values.filter {
            it.sourceObjectId == objectId || it.targetObjectId == objectId
        }.sortedBy { objectRelationshipKey(it) }
    }

    fun outgoing(objectId: String, type: ObjectRelationType? = null): List<ObjectRelationship> {
        require(objectId.isNotBlank())
        return links.values.filter {
            it.sourceObjectId == objectId && (type == null || it.type == type)
        }.sortedBy { it.targetObjectId }
    }

    fun incoming(objectId: String, type: ObjectRelationType? = null): List<ObjectRelationship> {
        require(objectId.isNotBlank())
        return links.values.filter {
            it.targetObjectId == objectId && (type == null || it.type == type)
        }.sortedBy { it.sourceObjectId }
    }

    fun relatedObjects(
        scene: GameObjectScene,
        objectId: String,
        type: ObjectRelationType? = null,
        direction: RelationshipDirection = RelationshipDirection.EITHER,
        includeDisabled: Boolean = false
    ): List<RelatedSceneObject> {
        requireObject(scene, objectId)
        return links.values.asSequence()
            .filter { includeDisabled || it.enabled }
            .filter { type == null || it.type == type }
            .mapNotNull { link ->
                when {
                    link.sourceObjectId == objectId && direction != RelationshipDirection.INCOMING ->
                        Triple(link.targetObjectId, link, RelationshipDirection.OUTGOING)
                    link.targetObjectId == objectId && direction != RelationshipDirection.OUTGOING ->
                        Triple(link.sourceObjectId, link, RelationshipDirection.INCOMING)
                    else -> null
                }
            }
            .filter { (otherId, _, _) -> scene.find(otherId) != null }
            .map { (otherId, link, side) -> RelatedSceneObject(otherId, link, side) }
            .sortedWith(compareBy<RelatedSceneObject> { it.relationship.type.name }.thenBy { it.objectId })
            .toList()
    }

    fun find(
        firstObjectId: String,
        secondObjectId: String,
        type: ObjectRelationType
    ): ObjectRelationship? {
        require(firstObjectId.isNotBlank() && secondObjectId.isNotBlank())
        if (firstObjectId == secondObjectId) return null
        val probe = ObjectRelationship(firstObjectId, secondObjectId, type)
        return links[objectRelationshipKey(probe)]
    }

    fun connect(
        scene: GameObjectScene,
        sourceObjectId: String,
        targetObjectId: String,
        type: ObjectRelationType,
        strength: Float = 1f,
        label: String? = null,
        enabled: Boolean = true
    ): ObjectRelationship {
        requireObject(scene, sourceObjectId)
        requireObject(scene, targetObjectId)
        require(sourceObjectId != targetObjectId) { "An object cannot be linked to itself." }
        val candidate = ObjectRelationship(sourceObjectId, targetObjectId, type, strength, label, enabled)
        val key = objectRelationshipKey(candidate)
        val previous = links[key]
        if (type.acyclic && (previous == null || !previous.enabled) && enabled) {
            require(!wouldCreateCycle(candidate)) {
                "${type.name} relationships cannot create a cycle."
            }
        }
        links[key] = candidate
        return candidate
    }

    fun setEnabled(
        firstObjectId: String,
        secondObjectId: String,
        type: ObjectRelationType,
        enabled: Boolean
    ): Boolean {
        val key = objectRelationshipKey(ObjectRelationship(firstObjectId, secondObjectId, type))
        val old = links[key] ?: return false
        if (old.enabled == enabled) return true
        if (enabled && type.acyclic) {
            require(!wouldCreateCycle(old.copy(enabled = true), excludingKey = key)) {
                "${type.name} relationships cannot create a cycle."
            }
        }
        links[key] = old.copy(enabled = enabled)
        return true
    }

    fun remove(firstObjectId: String, secondObjectId: String, type: ObjectRelationType): Boolean {
        val key = objectRelationshipKey(ObjectRelationship(firstObjectId, secondObjectId, type))
        return links.remove(key) != null
    }

    /** Removes every semantic link referencing an object, e.g. before deleting its scene object. */
    fun removeObject(objectId: String): Int {
        require(objectId.isNotBlank())
        val keys = links.filterValues {
            it.sourceObjectId == objectId || it.targetObjectId == objectId
        }.keys.toList()
        keys.forEach(links::remove)
        return keys.size
    }

    /** Removes links whose endpoint no longer exists in the supplied scene. */
    fun pruneMissingObjects(scene: GameObjectScene): Int {
        val keys = links.filterValues {
            scene.find(it.sourceObjectId) == null || scene.find(it.targetObjectId) == null
        }.keys.toList()
        keys.forEach(links::remove)
        return keys.size
    }

    fun snapshot(): ObjectRelationshipSnapshot = ObjectRelationshipSnapshot(allRelationships())

    private fun requireObject(scene: GameObjectScene, id: String): GameObject =
        scene.find(id) ?: error("Scene object '$id' does not exist.")

    private fun wouldCreateCycle(
        candidate: ObjectRelationship,
        excludingKey: String? = null
    ): Boolean {
        if (!candidate.type.acyclic) return false
        val adjacency = links.values.asSequence()
            .filter { it.enabled && it.type == candidate.type }
            .filter { excludingKey == null || objectRelationshipKey(it) != excludingKey }
            .groupBy({ it.sourceObjectId }, { it.targetObjectId })
        val pending = ArrayDeque<String>()
        val visited = mutableSetOf<String>()
        pending.addLast(candidate.targetObjectId)
        while (pending.isNotEmpty()) {
            val current = pending.removeLast()
            if (current == candidate.sourceObjectId) return true
            if (visited.add(current)) adjacency[current].orEmpty().forEach(pending::addLast)
        }
        return false
    }

    private fun validateAcyclicGraphs() {
        ObjectRelationType.values().filter { it.acyclic }.forEach { type ->
            val edges = links.values.filter { it.enabled && it.type == type }
            edges.forEach { edge ->
                require(!wouldCreateCycle(edge, excludingKey = objectRelationshipKey(edge))) {
                    "Snapshot contains a cyclic ${type.name} relationship graph."
                }
            }
        }
    }

}

private fun objectRelationshipKey(link: ObjectRelationship): String {
    val first: String
    val second: String
    if (link.type.directed || link.sourceObjectId < link.targetObjectId) {
        first = link.sourceObjectId
        second = link.targetObjectId
    } else {
        first = link.targetObjectId
        second = link.sourceObjectId
    }
    return "${link.type.name}|$first|$second"
}

package com.devimpact.gamestudio.core

import kotlin.math.sqrt

/** Shared scalar/vector operations for the Float3 scene math type. */
operator fun Float3.plus(other: Float3) = Float3(x + other.x, y + other.y, z + other.z)
operator fun Float3.minus(other: Float3) = Float3(x - other.x, y - other.y, z - other.z)
operator fun Float3.times(scale: Float) = Float3(x * scale, y * scale, z * scale)
operator fun Float.times(vector: Float3) = vector * this
operator fun Float3.div(scale: Float) = Float3(x / scale, y / scale, z / scale)
fun distanceSquared(a: Float3, b: Float3): Float {
    val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
    return dx * dx + dy * dy + dz * dz
}
fun distance(a: Float3, b: Float3): Float = sqrt(distanceSquared(a, b))
internal fun requireCharacter(scene: GameObjectScene, characterId: String): GameObject {
    val character = scene.find(characterId) ?: error("Character does not exist: $characterId")
    require(character.active && character.type == GameObjectType.CHARACTER && character.character != null) {
        "Object is not an active character: $characterId"
    }
    return character
}

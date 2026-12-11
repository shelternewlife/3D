package com.devimpact.gamestudio.core

/**
 * Serializes the real shared Scene3D graph into the native iOS runtime manifest.
 * The format is intentionally small and dependency-free so commonMain remains portable.
 */
private fun Vec3.isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

fun Scene3D.exportNativeManifestJson(gravity: Vec3 = Vec3(0f, -9.81f, 0f)): String {
    require(gravity.isFinite()) { "Scene gravity must be finite." }
    val allNodes = nodes()
    val usedAssets = allNodes.map { it.assetId }.distinct().map { id ->
        asset(id) ?: error("Scene node references missing asset: $id")
    }
    val parents = mutableMapOf<String, String>()
    fun collectParents(parent: SceneNode) {
        parent.children.forEach { child ->
            parents[child.id] = parent.id
            collectParents(child)
        }
    }
    allNodes.filter { it.id !in parents }.forEach(::collectParents)

    return buildString {
        append("{\"gravity\":")
        appendVector(gravity)
        append(",\"assets\":[")
        usedAssets.forEachIndexed { index, mesh ->
            if (index > 0) append(',')
            append("{\"id\":").appendJsonString(mesh.id)
            append(",\"primitive\":").appendJsonString(mesh.primitive.name.lowercase())
            mesh.sourceFile?.let { append(",\"file\":").appendJsonString(it) }
            append(",\"bounds\":")
            appendVector(mesh.bounds)
            append(",\"material\":{\"baseColor\":")
            appendVector(mesh.material.baseColor)
            append(",\"metallic\":").appendJsonNumber(mesh.material.metallic)
            append(",\"roughness\":").appendJsonNumber(mesh.material.roughness)
            append(",\"emissive\":")
            appendVector(mesh.material.emissive)
            append("}}")
        }
        append("],\"nodes\":[")
        allNodes.forEachIndexed { index, node ->
            if (index > 0) append(',')
            append("{\"id\":").appendJsonString(node.id)
            append(",\"assetId\":").appendJsonString(node.assetId)
            parents[node.id]?.let { append(",\"parentId\":").appendJsonString(it) }
            append(",\"visible\":").append(node.visible)
            append(",\"transform\":{\"position\":")
            appendVector(node.transform.position)
            append(",\"rotationDegrees\":")
            appendVector(node.transform.rotationDegrees)
            append(",\"scale\":")
            appendVector(node.transform.scale)
            append("}")
            node.physics?.let { body ->
                append(",\"physics\":{\"type\":")
                appendJsonString(body.type.name.lowercase())
                append(",\"mass\":").appendJsonNumber(body.mass)
                append(",\"restitution\":").appendJsonNumber(body.restitution)
                append(",\"friction\":").appendJsonNumber(body.friction)
                append(",\"usesGravity\":").append(body.usesGravity)
                append(",\"trigger\":").append(body.isTrigger)
                append("}")
            }
            node.animation?.let { clip ->
                append(",\"animation\":{\"duration\":").appendJsonNumber(clip.durationSeconds)
                append(",\"loop\":").append(clip.loop)
                append(",\"keyframes\":[")
                clip.keyframes.forEachIndexed { frameIndex, frame ->
                    if (frameIndex > 0) append(',')
                    append("{\"time\":").appendJsonNumber(frame.timeSeconds)
                    append(",\"position\":")
                    appendVector(frame.transform.position)
                    append(",\"rotationDegrees\":")
                    appendVector(frame.transform.rotationDegrees)
                    append(",\"scale\":")
                    appendVector(frame.transform.scale)
                    append("}")
                }
                append("]}")
            }
            append("}")
        }
        append("],\"audio\":[")
        audioCues().forEachIndexed { index, cue ->
            if (index > 0) append(',')
            append("{\"id\":").appendJsonString(cue.id)
            append(",\"file\":").appendJsonString(cue.file)
            append(",\"gain\":").appendJsonNumber(cue.gain)
            append(",\"loop\":").append(cue.loop)
            append(",\"positional\":").append(cue.positional)
            append("}")
        }
        append("]}")
    }
}

private fun StringBuilder.appendVector(value: Vec3) {
    append('[')
    appendJsonNumber(value.x)
    append(',')
    appendJsonNumber(value.y)
    append(',')
    appendJsonNumber(value.z)
    append(']')
}

private fun StringBuilder.appendJsonNumber(value: Float) {
    require(value.isFinite()) { "Native scene manifest cannot contain NaN or infinite numbers." }
    append(value.toString())
}

private fun StringBuilder.appendJsonString(value: String) {
    append('"')
    value.forEach { char ->
        when (char) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char.code < 0x20) {
                append("\\u")
                val hex = char.code.toString(16)
                repeat(4 - hex.length) { append('0') }
                append(hex)
            } else append(char)
        }
    }
    append('"')
}

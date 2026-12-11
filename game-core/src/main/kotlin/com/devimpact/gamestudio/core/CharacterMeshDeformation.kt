package com.devimpact.gamestudio.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Topology-preserving shape editing for an existing character EditableMesh.
 *
 * Controls move vertex positions only. Vertex order, triangle indices, polygon boundaries,
 * crease weights and UV channels are copied unchanged, so the result remains compatible
 * with the existing sculpt/retopology and scene persistence pipelines.
 *
 * Coordinates are derived from the supplied mesh bounds; the front of the character is +Z.
 * This is a localized geometric deformation model, not a substitute for anatomical sculpting
 * or a production facial muscle simulation.
 */
enum class CharacterMeshControl {
    JAW_WIDTH,
    CHEEK_FULLNESS,
    CHEEKBONE_PROMINENCE,
    CHIN_PROJECTION,
    CHIN_WIDTH,
    NOSE_WIDTH,
    NOSE_PROJECTION,
    LIP_FULLNESS,
    EYE_SPACING,
    FACE_LENGTH,
    NOSE_BRIDGE_HEIGHT,
    NOSTRIL_WIDTH,
    EYE_SIZE,
    EYE_HEIGHT,
    FOREHEAD_HEIGHT,
    HEAD_WIDTH,
    CHEST_WIDTH,
    CHEST_DEPTH,
    WAIST_WIDTH,
    BELLY_FULLNESS,
    HIP_WIDTH,
    SHOULDER_WIDTH,
    UPPER_ARM_VOLUME,
    THIGH_VOLUME,
    CALF_VOLUME
}

object CharacterMeshDeformation {
    private data class Region(
        val x: Float, val y: Float, val z: Float,
        val rx: Float, val ry: Float, val rz: Float,
        val dx: Float, val dy: Float, val dz: Float,
        val bilateral: Boolean = false
    )

    private val regions = mapOf(
        CharacterMeshControl.JAW_WIDTH to Region(0f, .86f, .91f, .20f, .075f, .20f, .055f, 0f, 0f, true),
        CharacterMeshControl.CHEEK_FULLNESS to Region(0f, .91f, .94f, .24f, .065f, .20f, .025f, 0f, .018f, true),
        CharacterMeshControl.CHEEKBONE_PROMINENCE to Region(0f, .93f, .96f, .25f, .045f, .17f, .035f, .008f, .012f, true),
        CharacterMeshControl.CHIN_PROJECTION to Region(0f, .84f, .98f, .12f, .055f, .16f, 0f, 0f, .045f),
        CharacterMeshControl.CHIN_WIDTH to Region(0f, .84f, .94f, .13f, .05f, .18f, .035f, 0f, 0f, true),
        CharacterMeshControl.NOSE_WIDTH to Region(0f, .91f, .995f, .09f, .075f, .12f, .025f, 0f, 0f, true),
        CharacterMeshControl.NOSE_PROJECTION to Region(0f, .91f, 1f, .055f, .09f, .10f, 0f, 0f, .035f),
        CharacterMeshControl.LIP_FULLNESS to Region(0f, .88f, .99f, .15f, .035f, .12f, 0f, 0f, .018f),
        CharacterMeshControl.EYE_SPACING to Region(0f, .94f, .96f, .32f, .07f, .13f, .025f, 0f, 0f, true),
        CharacterMeshControl.FACE_LENGTH to Region(0f, .885f, .91f, .29f, .105f, .19f, 0f, .025f, 0f),
        CharacterMeshControl.NOSE_BRIDGE_HEIGHT to Region(0f, .94f, .975f, .055f, .085f, .10f, 0f, .025f, 0f),
        CharacterMeshControl.NOSTRIL_WIDTH to Region(0f, .895f, .985f, .085f, .045f, .07f, .018f, 0f, 0f, true),
        CharacterMeshControl.EYE_SIZE to Region(.17f, .94f, .945f, .105f, .055f, .075f, .012f, 0f, .012f, true),
        CharacterMeshControl.EYE_HEIGHT to Region(.17f, .94f, .945f, .11f, .055f, .075f, 0f, .012f, 0f, true),
        CharacterMeshControl.FOREHEAD_HEIGHT to Region(0f, .975f, .88f, .34f, .12f, .22f, 0f, .025f, 0f),
        CharacterMeshControl.HEAD_WIDTH to Region(0f, .92f, .52f, .25f, .25f, .28f, .035f, 0f, 0f, true),
        CharacterMeshControl.CHEST_WIDTH to Region(0f, .66f, .52f, .43f, .12f, .25f, .045f, 0f, 0f, true),
        CharacterMeshControl.CHEST_DEPTH to Region(0f, .66f, .78f, .42f, .14f, .22f, 0f, 0f, .04f),
        CharacterMeshControl.WAIST_WIDTH to Region(0f, .49f, .52f, .34f, .10f, .24f, .045f, 0f, 0f, true),
        CharacterMeshControl.BELLY_FULLNESS to Region(0f, .48f, .83f, .32f, .14f, .20f, 0f, 0f, .045f),
        CharacterMeshControl.HIP_WIDTH to Region(0f, .34f, .52f, .40f, .12f, .25f, .045f, 0f, 0f, true),
        CharacterMeshControl.SHOULDER_WIDTH to Region(0f, .73f, .52f, .48f, .11f, .24f, .05f, 0f, 0f, true),
        CharacterMeshControl.UPPER_ARM_VOLUME to Region(.28f, .61f, .52f, .18f, .22f, .20f, .025f, 0f, 0f, true),
        CharacterMeshControl.THIGH_VOLUME to Region(.14f, .22f, .52f, .20f, .23f, .20f, .03f, 0f, 0f, true),
        CharacterMeshControl.CALF_VOLUME to Region(.15f, .075f, .52f, .15f, .16f, .16f, .022f, 0f, 0f, true)
    )

    /** Applies symmetric controls by default; side may restrict bilateral edits to one mesh half. */
    fun apply(mesh: EditableMesh, controls: Map<CharacterMeshControl, Float>): EditableMesh =
        apply(mesh, controls, "both")

    fun apply(mesh: EditableMesh, controls: Map<CharacterMeshControl, Float>, side: String): EditableMesh {
        require(side in setOf("both", "left", "right")) { "Deformation side must be both, left or right." }
        require(controls.values.all { it.isFinite() && it in -1f..1f }) {
            "Character mesh control values must be finite and between -1 and 1."
        }
        if (controls.isEmpty() || controls.values.all { it == 0f }) return mesh
        val minX = mesh.vertices.minOf { it.x }; val maxX = mesh.vertices.maxOf { it.x }
        val minY = mesh.vertices.minOf { it.y }; val maxY = mesh.vertices.maxOf { it.y }
        val minZ = mesh.vertices.minOf { it.z }; val maxZ = mesh.vertices.maxOf { it.z }
        val sx = (maxX - minX).coerceAtLeast(1e-5f)
        val sy = (maxY - minY).coerceAtLeast(1e-5f)
        val sz = (maxZ - minZ).coerceAtLeast(1e-5f)
        val result = mesh.vertices.map { point ->
            val nx = ((point.x - minX) / sx - .5f) * 2f
            val ny = (point.y - minY) / sy
            val nz = (point.z - minZ) / sz
            var ox = 0f; var oy = 0f; var oz = 0f
            controls.forEach { (control, amount) ->
                if (amount == 0f) return@forEach
                val r = regions.getValue(control)
                val onRequestedSide = side == "both" || (side == "left" && nx < 0f) || (side == "right" && nx >= 0f)
                val localX = if (side == "left") -nx else nx
                val sideDistance = if (r.bilateral) kotlin.math.abs(nx) - r.x else localX - r.x
                val ax = sideDistance / r.rx
                val ay = (ny - r.y) / r.ry
                val az = (nz - r.z) / r.rz
                val weight = if (onRequestedSide) exp(-.5f * (ax * ax + ay * ay + az * az)) else 0f
                val sideSign = if (r.bilateral) if (nx < 0f) -1f else 1f else 1f
                ox += r.dx * sx * sideSign * weight * amount
                oy += r.dy * sy * weight * amount
                oz += r.dz * sz * weight * amount
            }
            Float3(point.x + ox, point.y + oy, point.z + oz)
        }
        // EditableMesh validates finite positions and all index/UV/topology invariants.
        return mesh.copy(vertices = result)
    }

    fun apply(mesh: EditableMesh, control: CharacterMeshControl, amount: Float): EditableMesh =
        apply(mesh, mapOf(control to amount))

    fun supportedControls(): Set<CharacterMeshControl> = regions.keys
}

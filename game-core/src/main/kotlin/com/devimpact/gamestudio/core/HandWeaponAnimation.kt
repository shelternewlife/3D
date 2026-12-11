package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class HandRigBuildResult(val mesh: EditableMesh, val rig: AutoRigComponent)

/**
 * Builds real skinned finger geometry and a timed weapon-reload pose on the character's existing
 * humanoid skeleton. The added geometry is part of the editable bind mesh, not a render-only overlay.
 */
object HandWeaponAnimation {
    private data class FingerSegment(val start: Float3, val end: Float3, val radius: Float)
    private data class MeshAppend(val vertices: List<Float3>, val indices: List<Int>)

    private val digits = listOf("Thumb", "Index", "Middle", "Ring", "Little")

    fun stripGeneratedHandGeometry(mesh: EditableMesh, rig: AutoRigComponent): EditableMesh {
        val vertexStart = rig.generatedHandVertexStart ?: return mesh
        val indexStart = rig.generatedHandIndexStart ?: return mesh
        if (vertexStart !in 4..mesh.vertices.size || indexStart !in 6..mesh.indices.size ||
            indexStart % 3 != 0 || mesh.indices.take(indexStart).any { it >= vertexStart }) return mesh
        return mesh.copy(
            vertices = mesh.vertices.take(vertexStart),
            indices = mesh.indices.take(indexStart),
            uvSets = mesh.uvSets.mapValues { (_, values) -> values.take(vertexStart) },
            cornerUvSets = mesh.cornerUvSets.mapValues { (_, values) -> values.take(indexStart) }
        )
    }

    fun buildRiggedCharacterMesh(source: EditableMesh): HandRigBuildResult {
        val baseRig = AutoRigging.generate(source)
        var rig = baseRig
        val segments = mutableListOf<FingerSegment>()
        val fingerLimits = mutableListOf<BoneJointLimit>()
        val bodyHeight = (source.vertices.maxOf { it.y } - source.vertices.minOf { it.y }).coerceAtLeast(0.05f)

        listOf("L", "R").forEach { side ->
            val handIndex = rig.bones.indexOfFirst { it.name.equals("Hand_$side", true) }
            require(handIndex >= 0) { "The humanoid rig is missing Hand_$side." }
            val hand = rig.bones[handIndex]
            val dx = hand.tail.x - hand.head.x
            val dy = hand.tail.y - hand.head.y
            val dz = hand.tail.z - hand.head.z
            val handLength = sqrt(dx*dx + dy*dy + dz*dz).coerceAtLeast(0.00001f)
            val forward = Float3(dx/handLength, dy/handLength, dz/handLength)
            val palm = Float3(
                hand.tail.x + forward.x*bodyHeight*0.004f,
                hand.tail.y + forward.y*bodyHeight*0.004f,
                hand.tail.z + forward.z*bodyHeight*0.004f
            )
            val lateralOffsets = listOf(-0.43f, -0.18f, 0f, 0.18f, 0.38f)
            digits.forEachIndexed { digitIndex, digit ->
                val thumb = digit == "Thumb"
                val lateral = lateralOffsets[digitIndex] * bodyHeight * 0.035f
                val depth = if (thumb) -bodyHeight*0.012f else (digitIndex-2)*bodyHeight*0.0015f
                val base = Float3(palm.x, palm.y+lateral, palm.z+depth)
                val spread = when (digit) {
                    "Thumb" -> -0.42f
                    "Index" -> 0.16f
                    "Middle" -> 0.07f
                    "Ring" -> -0.06f
                    else -> -0.17f
                }
                val direction = normalize(Float3(
                    forward.x,
                    forward.y + spread*0.20f,
                    forward.z + if (thumb) 0.18f else 0f
                ))
                val lengths = if (thumb) listOf(0.022f,0.017f,0.014f) else listOf(0.030f,0.025f,0.019f)
                var start = base
                var parent = handIndex
                lengths.forEachIndexed { segmentIndex, fraction ->
                    val length = bodyHeight*fraction
                    val end = Float3(
                        start.x+direction.x*length,
                        start.y+direction.y*length,
                        start.z+direction.z*length
                    )
                    val boneName = "Finger_${digit}_${segmentIndex+1}_$side"
                    rig = AutoRigging.addBone(rig,boneName,parent,start,end)
                    val boneIndex = rig.bones.lastIndex
                    fingerLimits += BoneJointLimit(
                        boneIndex,
                        Float3(-18f,-22f,-88f),
                        Float3(18f,22f,18f)
                    )
                    segments += FingerSegment(start,end,bodyHeight*(if(thumb) 0.010f else 0.008f)*(1f-segmentIndex*0.16f))
                    parent = boneIndex
                    start = end
                }
            }
        }

        val append = buildFingerPrisms(segments)
        val vertexStart = source.vertices.size
        val indexStart = source.indices.size
        val mesh = source.copy(
            vertices = source.vertices + append.vertices,
            indices = source.indices + append.indices.map { it+vertexStart },
            uvSets = source.uvSets.mapValues { (_, values) ->
                values + List(append.vertices.size) { 0.5f to 0.5f }
            },
            cornerUvSets = source.cornerUvSets.mapValues { (_, values) ->
                values + List(append.indices.size) { 0.5f to 0.5f }
            }
        )
        val weights = mesh.vertices.map { point -> nearestWeights(point,rig.bones,bodyHeight) }
        rig = rig.copy(
            vertexWeights = weights,
            bindVertexCount = mesh.vertices.size,
            jointLimits = rig.jointLimits + fingerLimits,
            generatedHandVertexStart = vertexStart,
            generatedHandIndexStart = indexStart
        )
        return HandRigBuildResult(mesh,rig)
    }

    /** Produces a reload clip that keeps the firing hand gripping the weapon while the support
     * hand reaches, grasps, manipulates and releases the magazine/energy cell. */
    fun createReloadClip(rig: AutoRigComponent, durationSeconds: Float, clipName: String = "Weapon Reload"): RigAnimationClip {
        require(durationSeconds.isFinite() && durationSeconds in 0.05f..120f)
        val fractions = listOf(0f,0.16f,0.36f,0.62f,0.84f,1f)
        val times = fractions.map { durationSeconds*it }
        val tracks = mutableListOf<BoneAnimationTrack>()

        fun addTrack(name: String, poses: List<Float3>) {
            if (rig.bones.none { it.name.equals(name,true) }) return
            tracks += BoneAnimationTrack(name, times.zip(poses).map { (time,pose) -> BoneAnimationKeyframe(time,pose) })
        }

        addTrack("Shoulder_L",listOf(
            Float3(),Float3(0f,-4f,8f),Float3(0f,-7f,13f),Float3(0f,-5f,10f),Float3(0f,-2f,4f),Float3()
        ))
        addTrack("UpperArm_L",listOf(
            Float3(),Float3(4f,-7f,20f),Float3(10f,-13f,34f),Float3(7f,-9f,26f),Float3(2f,-3f,10f),Float3()
        ))
        addTrack("Forearm_L",listOf(
            Float3(),Float3(0f,0f,-38f),Float3(0f,0f,-82f),Float3(0f,0f,-52f),Float3(0f,0f,-18f),Float3()
        ))
        addTrack("Hand_L",listOf(
            Float3(),Float3(0f,0f,-14f),Float3(0f,0f,-28f),Float3(0f,0f,12f),Float3(0f,0f,5f),Float3()
        ))
        addTrack("Shoulder_R",listOf(Float3(),Float3(0f,1f,-2f),Float3(0f,2f,-3f),Float3(0f,1f,-2f),Float3(),Float3()))
        addTrack("UpperArm_R",listOf(Float3(),Float3(1f,0f,-3f),Float3(2f,0f,-5f),Float3(1f,0f,-3f),Float3(),Float3()))
        addTrack("Forearm_R",listOf(Float3(),Float3(0f,0f,-4f),Float3(0f,0f,-7f),Float3(0f,0f,-4f),Float3(),Float3()))
        addTrack("Hand_R",listOf(Float3(),Float3(0f,0f,-3f),Float3(0f,0f,-5f),Float3(0f,0f,-3f),Float3(),Float3()))

        rig.bones.forEach { bone ->
            val match = Regex("^Finger_(Thumb|Index|Middle|Ring|Little)_([123])_([LR])$").matchEntire(bone.name) ?: return@forEach
            val digit = match.groupValues[1]
            val segment = match.groupValues[2].toInt()
            val side = match.groupValues[3]
            val distalScale = when(segment) { 1 -> 1f; 2 -> 0.82f; else -> 0.66f }
            val baseCurl = if (digit == "Thumb") 34f else 58f
            val poses = if (side == "R") {
                val curl = -baseCurl*distalScale
                List(6) { Float3(0f,0f,curl) }
            } else {
                val values = if (digit == "Thumb") listOf(0f,-12f,-34f,-28f,-12f,0f)
                    else listOf(0f,-18f,-60f,-50f,-20f,0f)
                values.map { Float3(0f,0f,it*distalScale) }
            }
            addTrack(bone.name,poses)
        }
        require(tracks.isNotEmpty()) { "The selected rig has no arm or finger joints for a reload animation." }
        return RigAnimationClip(clipName,durationSeconds,tracks,30)
    }

    fun fingerBoneNames(rig: AutoRigComponent, side: String? = null): List<String> {
        require(side == null || side in setOf("L","R"))
        return rig.bones.map { it.name }.filter { name ->
            name.startsWith("Finger_") && (side == null || name.endsWith("_$side"))
        }
    }

    private fun buildFingerPrisms(segments: List<FingerSegment>): MeshAppend {
        val vertices = mutableListOf<Float3>()
        val indices = mutableListOf<Int>()
        segments.forEach { segment ->
            val axis = normalize(Float3(segment.end.x-segment.start.x,segment.end.y-segment.start.y,segment.end.z-segment.start.z))
            val reference = if(abs(axis.y)<0.88f) Float3(0f,1f,0f) else Float3(0f,0f,1f)
            val side = normalize(cross(axis,reference))
            val up = normalize(cross(axis,side))
            val r = segment.radius
            val base = vertices.size
            listOf(segment.start,segment.end).forEach { center ->
                listOf(
                    Float3(-r,-r),Float3(r,-r),Float3(r,r),Float3(-r,r)
                ).forEach { corner ->
                    vertices += Float3(
                        center.x+side.x*corner.x+up.x*corner.y,
                        center.y+side.y*corner.x+up.y*corner.y,
                        center.z+side.z*corner.x+up.z*corner.y
                    )
                }
            }
            val faces = listOf(
                intArrayOf(0,2,1,0,3,2),intArrayOf(4,5,6,4,6,7),
                intArrayOf(0,1,5,0,5,4),intArrayOf(1,2,6,1,6,5),
                intArrayOf(2,3,7,2,7,6),intArrayOf(3,0,4,3,4,7)
            )
            faces.forEach { face ->
                for (i in face.indices step 3) indices += listOf(base+face[i],base+face[i+1],base+face[i+2])
            }
        }
        return MeshAppend(vertices,indices)
    }

    private fun nearestWeights(point: Float3, bones: List<BonePose>, bodyHeight: Float): List<VertexBoneWeight> {
        val nearest = bones.indices.map { index -> index to segmentDistanceSquared(point,bones[index].head,bones[index].tail) }
            .sortedBy { it.second }.take(3)
        val raw = nearest.map { it.first to (1f/(sqrt(it.second)+bodyHeight*0.035f)) }
        val total = raw.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(0.000001f)
        return raw.map { VertexBoneWeight(it.first,it.second/total) }
    }

    private fun segmentDistanceSquared(point: Float3, start: Float3, end: Float3): Float {
        val dx=end.x-start.x; val dy=end.y-start.y; val dz=end.z-start.z
        val lengthSquared=dx*dx+dy*dy+dz*dz
        val t=if(lengthSquared<=1e-12f) 0f else (((point.x-start.x)*dx+(point.y-start.y)*dy+(point.z-start.z)*dz)/lengthSquared).coerceIn(0f,1f)
        val x=start.x+dx*t; val y=start.y+dy*t; val z=start.z+dz*t
        val px=point.x-x; val py=point.y-y; val pz=point.z-z
        return px*px+py*py+pz*pz
    }

    private fun normalize(value: Float3): Float3 {
        val length=sqrt(value.x*value.x+value.y*value.y+value.z*value.z).coerceAtLeast(1e-8f)
        return Float3(value.x/length,value.y/length,value.z/length)
    }

    private fun cross(a: Float3,b: Float3)=Float3(
        a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x
    )
}

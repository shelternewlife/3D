package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
data class BonePose(val name: String, val parentIndex: Int, val head: Float3, val tail: Float3, val rotationDegrees: Float3 = Float3()) {
    init {
        require(name.isNotBlank() && parentIndex >= -1)
        require(listOf(head.x,head.y,head.z,tail.x,tail.y,tail.z,rotationDegrees.x,rotationDegrees.y,rotationDegrees.z).all { it.isFinite() })
        require(sqrt((tail.x-head.x).pow(2)+(tail.y-head.y).pow(2)+(tail.z-head.z).pow(2)) > 0.00001f)
    }
}
@Serializable
data class VertexBoneWeight(val boneIndex: Int, val weight: Float) {
    init { require(boneIndex >= 0 && weight.isFinite() && weight in 0f..1f) }
}
@Serializable
data class BoneJointLimit(val boneIndex: Int, val minRotationDegrees: Float3, val maxRotationDegrees: Float3) {
    init {
        require(boneIndex >= 0)
        require(listOf(minRotationDegrees.x,minRotationDegrees.y,minRotationDegrees.z,maxRotationDegrees.x,maxRotationDegrees.y,maxRotationDegrees.z).all { it.isFinite() })
        require(minRotationDegrees.x <= maxRotationDegrees.x && minRotationDegrees.y <= maxRotationDegrees.y && minRotationDegrees.z <= maxRotationDegrees.z)
    }
}
data class IkChainTarget(val boneNames: List<String>, val target: Float3, val poleTarget: Float3? = null) {
    init {
        require(boneNames.size >= 2 && boneNames.all { it.isNotBlank() })
        require(listOf(target.x,target.y,target.z).all { it.isFinite() })
        require(poleTarget == null || listOf(poleTarget.x,poleTarget.y,poleTarget.z).all { it.isFinite() })
    }
}
@Serializable
data class AutoRigComponent(
    val bones: List<BonePose>,
    val vertexWeights: List<List<VertexBoneWeight>>,
    val bindVertexCount: Int,
    val jointLimits: List<BoneJointLimit> = emptyList()
) {
    init {
        require(bones.size in 5..128 && bones.indices.all { bones[it].parentIndex < it })
        require(bindVertexCount >= 4 && vertexWeights.size == bindVertexCount)
        require(vertexWeights.all { w -> w.size in 1..4 && w.all { it.boneIndex in bones.indices } && abs(w.sumOf { it.weight.toDouble() }-1.0)<0.002 })
        require(jointLimits.all { it.boneIndex in bones.indices } && jointLimits.map { it.boneIndex }.distinct().size == jointLimits.size)
    }
}

/** Builds a biped skeleton, computes normalized skin weights, and performs linear-blend skinning. */
object AutoRigging {
    fun generate(mesh: EditableMesh): AutoRigComponent {
        val minY=mesh.vertices.minOf { it.y }; val maxY=mesh.vertices.maxOf { it.y }
        val h=(maxY-minY).coerceAtLeast(0.05f)
        val cx=(mesh.vertices.minOf { it.x }+mesh.vertices.maxOf { it.x })*.5f
        val cz=(mesh.vertices.minOf { it.z }+mesh.vertices.maxOf { it.z })*.5f
        val w=((mesh.vertices.maxOf { it.x }-mesh.vertices.minOf { it.x })*.5f).coerceAtLeast(h*.08f)
        fun y(v:Float)=minY+h*v
        val s=w*.42f; val hip=w*.20f; val arm=w*1.12f; val leg=w*.22f
        val bones=listOf(
            BonePose("Root",-1,Float3(cx,y(.48f),cz),Float3(cx,y(.56f),cz)),
            BonePose("Pelvis",0,Float3(cx,y(.48f),cz),Float3(cx,y(.60f),cz)),
            BonePose("Spine",1,Float3(cx,y(.56f),cz),Float3(cx,y(.76f),cz)),
            BonePose("Chest",2,Float3(cx,y(.74f),cz),Float3(cx,y(.86f),cz)),
            BonePose("Neck",3,Float3(cx,y(.85f),cz),Float3(cx,y(.92f),cz)),
            BonePose("Head",4,Float3(cx,y(.91f),cz),Float3(cx,y(1f),cz)),
            BonePose("Shoulder_L",3,Float3(cx,y(.84f),cz),Float3(cx-s,y(.82f),cz)),
            BonePose("UpperArm_L",6,Float3(cx-s,y(.82f),cz),Float3(cx-arm*.72f,y(.68f),cz)),
            BonePose("Forearm_L",7,Float3(cx-arm*.72f,y(.68f),cz),Float3(cx-arm,y(.56f),cz)),
            BonePose("Hand_L",8,Float3(cx-arm,y(.56f),cz),Float3(cx-arm*1.08f,y(.53f),cz)),
            BonePose("Shoulder_R",3,Float3(cx,y(.84f),cz),Float3(cx+s,y(.82f),cz)),
            BonePose("UpperArm_R",10,Float3(cx+s,y(.82f),cz),Float3(cx+arm*.72f,y(.68f),cz)),
            BonePose("Forearm_R",11,Float3(cx+arm*.72f,y(.68f),cz),Float3(cx+arm,y(.56f),cz)),
            BonePose("Hand_R",12,Float3(cx+arm,y(.56f),cz),Float3(cx+arm*1.08f,y(.53f),cz)),
            BonePose("Thigh_L",1,Float3(cx-hip,y(.51f),cz),Float3(cx-leg,y(.27f),cz)),
            BonePose("Shin_L",14,Float3(cx-leg,y(.27f),cz),Float3(cx-leg,y(.06f),cz)),
            BonePose("Foot_L",15,Float3(cx-leg,y(.06f),cz),Float3(cx-leg,y(0f),cz-h*.08f)),
            BonePose("Thigh_R",1,Float3(cx+hip,y(.51f),cz),Float3(cx+leg,y(.27f),cz)),
            BonePose("Shin_R",17,Float3(cx+leg,y(.27f),cz),Float3(cx+leg,y(.06f),cz)),
            BonePose("Foot_R",18,Float3(cx+leg,y(.06f),cz),Float3(cx+leg,y(0f),cz-h*.08f))
        )
        val weights=mesh.vertices.map { p ->
            val nearest=bones.indices.map { it to segmentDistanceSquared(p,bones[it].head,bones[it].tail) }.sortedBy { it.second }.take(3)
            val raw=nearest.map { it.first to (1f/(sqrt(it.second)+h*.035f)) }
            val total=raw.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(.000001f)
            raw.map { VertexBoneWeight(it.first,it.second/total) }
        }
        val limits = bones.mapIndexedNotNull { index, bone ->
            val n=bone.name.lowercase()
            val range=when {
                n.contains("pelvis") -> Float3(-35f,-25f,-30f) to Float3(35f,25f,30f)
                n.contains("spine") -> Float3(-30f,-25f,-25f) to Float3(30f,25f,25f)
                n.contains("chest") -> Float3(-35f,-30f,-30f) to Float3(35f,30f,30f)
                n.contains("neck") -> Float3(-35f,-45f,-35f) to Float3(35f,45f,35f)
                n.contains("head") -> Float3(-45f,-60f,-45f) to Float3(45f,60f,45f)
                n.contains("shoulder") -> Float3(-55f,-65f,-65f) to Float3(55f,65f,65f)
                n.contains("upperarm") -> Float3(-120f,-100f,-120f) to Float3(120f,100f,120f)
                n.contains("forearm") -> Float3(-12f,-12f,-150f) to Float3(12f,12f,8f)
                n.contains("hand") -> Float3(-70f,-45f,-55f) to Float3(70f,45f,55f)
                n.contains("thigh") -> Float3(-100f,-50f,-65f) to Float3(100f,50f,65f)
                n.contains("shin") -> Float3(-10f,-10f,-155f) to Float3(10f,10f,10f)
                n.contains("foot") -> Float3(-45f,-35f,-35f) to Float3(45f,35f,35f)
                else -> null
            }
            range?.let { BoneJointLimit(index,it.first,it.second) }
        }
        return AutoRigComponent(bones,weights,mesh.vertices.size,limits)
    }
    fun posedHead(rig: AutoRigComponent, index: Int): Float3 {
        require(index in rig.bones.indices)
        return transformThroughHierarchy(rig.bones[index].head, rig.bones, index, includeSelf = false)
    }
    fun posedTail(rig: AutoRigComponent, index: Int): Float3 {
        require(index in rig.bones.indices)
        return transformThroughHierarchy(rig.bones[index].tail, rig.bones, index, includeSelf = true)
    }
    private fun transformThroughHierarchy(point: Float3, bones: List<BonePose>, index: Int, includeSelf: Boolean): Float3 {
        val chain = mutableListOf<Int>()
        var current = if (includeSelf) index else bones[index].parentIndex
        while (current >= 0) { chain.add(current); current = bones[current].parentIndex }
        chain.reverse()
        fun apply(value: Float3, count: Int): Float3 {
            var result = value
            for (position in 0 until count) {
                val bone = bones[chain[position]]
                val pivot = apply(bone.head, position)
                val relative = Float3(result.x-pivot.x,result.y-pivot.y,result.z-pivot.z)
                val rotated = rotate(relative,bone.rotationDegrees)
                result = Float3(pivot.x+rotated.x,pivot.y+rotated.y,pivot.z+rotated.z)
            }
            return result
        }
        return apply(point, chain.size)
    }

    fun jointLimit(rig: AutoRigComponent, boneIndex: Int): BoneJointLimit? =
        rig.jointLimits.firstOrNull { it.boneIndex == boneIndex }

    fun setJointLimit(rig: AutoRigComponent, boneIndex: Int, limit: BoneJointLimit?): AutoRigComponent {
        require(boneIndex in rig.bones.indices && (limit == null || limit.boneIndex == boneIndex))
        val updated = rig.jointLimits.filterNot { it.boneIndex == boneIndex }
        return rig.copy(jointLimits = if (limit == null) updated else updated + limit)
    }

    private fun clampJointRotation(rig: AutoRigComponent, index: Int, value: Float3): Float3 {
        val limit = jointLimit(rig,index) ?: return value
        return Float3(value.x.coerceIn(limit.minRotationDegrees.x,limit.maxRotationDegrees.x),
            value.y.coerceIn(limit.minRotationDegrees.y,limit.maxRotationDegrees.y),
            value.z.coerceIn(limit.minRotationDegrees.z,limit.maxRotationDegrees.z))
    }

    fun setBoneRotation(rig:AutoRigComponent,index:Int,rotation:Float3):AutoRigComponent {
        require(index in rig.bones.indices && listOf(rotation.x,rotation.y,rotation.z).all { it.isFinite() })
        val constrained = clampJointRotation(rig,index,rotation)
        return rig.copy(bones=rig.bones.toMutableList().also { it[index]=it[index].copy(rotationDegrees=constrained) })
    }

    /** CCD solver for any connected chain, with per-joint limits and a pole vector. */
    fun solveChainIk(source: AutoRigComponent, chainIndices: List<Int>, target: Float3, iterations: Int = 48, poleTarget: Float3? = null): AutoRigComponent {
        require(chainIndices.size in 2..source.bones.size && chainIndices.distinct().size == chainIndices.size)
        require(chainIndices.all { it in source.bones.indices })
        require(chainIndices.zipWithNext().all { (a,b) -> source.bones[b].parentIndex == a }) { "IK chain must be a direct parent-child sequence." }
        require(listOf(target.x,target.y,target.z).all { it.isFinite() })
        require(poleTarget == null || listOf(poleTarget.x,poleTarget.y,poleTarget.z).all { it.isFinite() })
        require(iterations in 1..128)
        var rig=source
        val endIndex=chainIndices.last()
        repeat(iterations) {
            for (jointIndex in chainIndices.dropLast(1).asReversed()) {
                val pivot=posedHead(rig,jointIndex)
                val end=posedTail(rig,endIndex)
                val from=subtract(end,pivot); val to=subtract(target,pivot)
                if(dot3(from,from)>1e-10f && dot3(to,to)>1e-10f) {
                    val delta=shortestArc(from,to)
                    val current=fromEuler(rig.bones[jointIndex].rotationDegrees)
                    rig=setBoneRotation(rig,jointIndex,toEuler(multiply(delta,current)))
                }
            }
            if(poleTarget!=null && chainIndices.size>=3) {
                val rootIndex=chainIndices.first(); val middleIndex=chainIndices[1]
                val root=posedHead(rig,rootIndex); val end=posedTail(rig,endIndex); val middle=posedTail(rig,middleIndex)
                val axis=normalize3(subtract(end,root))
                val middleOffset=subtract(middle,root); val poleOffset=subtract(poleTarget,root)
                val middlePlane=subtract(middleOffset,scale3(axis,dot3(middleOffset,axis)))
                val polePlane=subtract(poleOffset,scale3(axis,dot3(poleOffset,axis)))
                if(dot3(middlePlane,middlePlane)>1e-9f && dot3(polePlane,polePlane)>1e-9f) {
                    val a=normalize3(middlePlane); val b=normalize3(polePlane)
                    val angle=atan2(dot3(axis,cross3(a,b)).toDouble(),dot3(a,b).coerceIn(-1f,1f).toDouble()).toFloat()
                    if(abs(angle)>0.0001f) {
                        val current=fromEuler(rig.bones[rootIndex].rotationDegrees)
                        rig=setBoneRotation(rig,rootIndex,toEuler(multiply(axisAngle(axis,angle),current)))
                    }
                }
            }
            val error=subtract(posedTail(rig,endIndex),target)
            if(dot3(error,error)<1e-8f) return rig
        }
        return rig
    }

    /** Iteratively solves two or three connected end-effector goals against one shared rig. */
    fun solveMultiTargetIk(source: AutoRigComponent, targets: List<IkChainTarget>, passes: Int = 8): AutoRigComponent {
        require(targets.size in 2..3) { "Multi-target IK accepts two or three targets." }
        require(passes in 1..32)
        val resolved=targets.map { request ->
            val indices=request.boneNames.map { name -> source.bones.indexOfFirst { it.name.equals(name,true) } }
            require(indices.all { it>=0 }) { "A requested IK chain bone does not exist." }
            require(indices.zipWithNext().all { (a,b) -> source.bones[b].parentIndex==a }) { "Each IK chain must be connected." }
            request to indices
        }
        var rig=source
        repeat(passes) {
            resolved.forEach { (request,indices) ->
                rig=solveChainIk(rig,indices,request.target,16,request.poleTarget)
            }
        }
        return rig
    }

    /** Compatibility wrapper for existing two-segment limb controls. */
    fun solveTwoBoneIk(source: AutoRigComponent, rootIndex: Int, middleIndex: Int, endEffectorIndex: Int, target: Float3, iterations: Int = 32, poleTarget: Float3? = null): AutoRigComponent {
        require(rootIndex in source.bones.indices && middleIndex in source.bones.indices && endEffectorIndex in source.bones.indices)
        require(source.bones[middleIndex].parentIndex==rootIndex && source.bones[endEffectorIndex].parentIndex==middleIndex) {
            "IK requires a direct root, middle, and end-effector bone chain."
        }
        return solveChainIk(source,listOf(rootIndex,middleIndex,endEffectorIndex),target,iterations,poleTarget)
    }

    private data class Quaternion(val x: Float, val y: Float, val z: Float, val w: Float)

    private fun dot3(a: Float3, b: Float3) = a.x*b.x + a.y*b.y + a.z*b.z
    private fun subtract(a: Float3, b: Float3) = Float3(a.x-b.x, a.y-b.y, a.z-b.z)
    private fun scale3(a: Float3, scale: Float) = Float3(a.x*scale, a.y*scale, a.z*scale)
    private fun cross3(a: Float3, b: Float3) = Float3(a.y*b.z-a.z*b.y, a.z*b.x-a.x*b.z, a.x*b.y-a.y*b.x)
    private fun normalize3(v: Float3): Float3 {
        val length = sqrt(dot3(v, v)).coerceAtLeast(1e-8f)
        return scale3(v, 1f/length)
    }
    private fun multiply(a: Quaternion, b: Quaternion) = Quaternion(
        a.w*b.x + a.x*b.w + a.y*b.z - a.z*b.y,
        a.w*b.y - a.x*b.z + a.y*b.w + a.z*b.x,
        a.w*b.z + a.x*b.y - a.y*b.x + a.z*b.w,
        a.w*b.w - a.x*b.x - a.y*b.y - a.z*b.z
    )
    private fun axisAngle(axis: Float3, angle: Float): Quaternion {
        val half = angle * 0.5f
        val s = sin(half)
        return Quaternion(axis.x*s, axis.y*s, axis.z*s, cos(half))
    }
    private fun shortestArc(from: Float3, to: Float3): Quaternion {
        val a = normalize3(from)
        val b = normalize3(to)
        val axis = cross3(a, b)
        val axisLength = sqrt(dot3(axis, axis))
        val cosine = dot3(a, b).coerceIn(-1f, 1f)
        if (axisLength < 1e-6f) {
            if (cosine > 0f) return Quaternion(0f, 0f, 0f, 1f)
            val fallback = if (abs(a.x) < 0.8f) Float3(1f, 0f, 0f) else Float3(0f, 1f, 0f)
            return axisAngle(normalize3(cross3(a, fallback)), Math.PI.toFloat())
        }
        return axisAngle(scale3(axis, 1f/axisLength), atan2(axisLength.toDouble(), cosine.toDouble()).toFloat())
    }
    private fun fromEuler(rotation: Float3): Quaternion {
        val x = Math.toRadians(rotation.x.toDouble()).toFloat() * 0.5f
        val y = Math.toRadians(rotation.y.toDouble()).toFloat() * 0.5f
        val z = Math.toRadians(rotation.z.toDouble()).toFloat() * 0.5f
        val qx = Quaternion(sin(x), 0f, 0f, cos(x))
        val qy = Quaternion(0f, sin(y), 0f, cos(y))
        val qz = Quaternion(0f, 0f, sin(z), cos(z))
        return multiply(multiply(qx, qy), qz)
    }
    /** Extracts Euler angles for the renderer's Rx * Ry * Rz rotation order. */
    private fun toEuler(q: Quaternion): Float3 {
        val xx=q.x*q.x; val yy=q.y*q.y; val zz=q.z*q.z
        val xy=q.x*q.y; val xz=q.x*q.z; val yz=q.y*q.z
        val wx=q.w*q.x; val wy=q.w*q.y; val wz=q.w*q.z
        val r00=1f-2f*(yy+zz)
        val r01=2f*(xy-wz)
        val r02=2f*(xz+wy)
        val r12=2f*(yz-wx)
        val r22=1f-2f*(xx+yy)
        val y=asin(r02.coerceIn(-1f,1f))
        val cy=cos(y)
        val x: Float
        val z: Float
        if (abs(cy)>1e-5f) {
            x=atan2(-r12,r22)
            z=atan2(-r01,r00)
        } else {
            x=0f
            z=atan2(2f*(xy+wz),1f-2f*(xx+zz))
        }
        val degrees=180f/Math.PI.toFloat()
        return Float3(x*degrees,y*degrees,z*degrees)
    }
    fun deform(mesh:EditableMesh,rig:AutoRigComponent):EditableMesh {
        require(mesh.vertices.size==rig.bindVertexCount) { "Mesh topology changed after rigging. Regenerate automatic weights." }
        val vertices=mesh.vertices.mapIndexed { i,p ->
            val delta=rig.vertexWeights[i].fold(Float3()) { sum,influence ->
                val transformed = transformThroughHierarchy(p, rig.bones, influence.boneIndex, includeSelf = true)
                Float3(sum.x+(transformed.x-p.x)*influence.weight,sum.y+(transformed.y-p.y)*influence.weight,sum.z+(transformed.z-p.z)*influence.weight)
            }
            Float3(p.x+delta.x,p.y+delta.y,p.z+delta.z)
        }
        return mesh.copy(vertices=vertices)
    }
    fun addBone(rig: AutoRigComponent, name: String, parentIndex: Int, head: Float3, tail: Float3): AutoRigComponent {
        require(name.isNotBlank() && name.length <= 64)
        require(rig.bones.size < 128)
        require(parentIndex in rig.bones.indices)
        val bone = BonePose(name.trim(), parentIndex, head, tail)
        return rig.copy(bones = rig.bones + bone)
    }

    fun removeBone(rig: AutoRigComponent, index: Int): AutoRigComponent {
        require(index in rig.bones.indices && index != 0) { "The root bone cannot be removed." }
        require(rig.bones.size > 5) { "A rig must retain at least five bones." }
        val removedParent = rig.bones[index].parentIndex
        val kept = rig.bones.filterIndexed { i, _ -> i != index }.mapIndexed { newIndex, bone ->
            val oldIndex = if (newIndex < index) newIndex else newIndex + 1
            val parent = when {
                bone.parentIndex == index -> removedParent
                bone.parentIndex > index -> bone.parentIndex - 1
                else -> bone.parentIndex
            }
            bone.copy(parentIndex = if (parent >= oldIndex) 0 else parent)
        }
        val weights = rig.vertexWeights.map { influences ->
            val remapped = influences.mapNotNull { influence ->
                when {
                    influence.boneIndex == index -> null
                    else -> VertexBoneWeight(if (influence.boneIndex > index) influence.boneIndex - 1 else influence.boneIndex, influence.weight)
                }
            }
            if (remapped.isEmpty()) listOf(VertexBoneWeight(0, 1f))
            else {
                val total = remapped.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(0.000001f)
                remapped.map { it.copy(weight = it.weight / total) }
            }
        }
        val remappedLimits = rig.jointLimits.mapNotNull { limit ->
            if (limit.boneIndex == index) null
            else limit.copy(boneIndex = if (limit.boneIndex > index) limit.boneIndex - 1 else limit.boneIndex)
        }
        return AutoRigComponent(kept, weights, rig.bindVertexCount, remappedLimits)
    }

    fun reparentBone(rig: AutoRigComponent, index: Int, newParentIndex: Int): AutoRigComponent {
        require(index in rig.bones.indices && index != 0)
        require(newParentIndex in rig.bones.indices && newParentIndex != index)
        var cursor = newParentIndex
        while (cursor >= 0) {
            require(cursor != index) { "A bone cannot be parented to itself or one of its descendants." }
            cursor = rig.bones[cursor].parentIndex
        }
        require(newParentIndex < index) { "Parent must precede the child in the serialized bone order." }
        return rig.copy(bones = rig.bones.toMutableList().also { it[index] = it[index].copy(parentIndex = newParentIndex) })
    }

    fun translateBone(rig: AutoRigComponent, index: Int, delta: Float3): AutoRigComponent {
        require(index in rig.bones.indices)
        require(listOf(delta.x, delta.y, delta.z).all { it.isFinite() })
        val moved = rig.bones.mapIndexed { boneIndex, bone ->
            var parent = bone.parentIndex
            var descendant = boneIndex == index
            while (!descendant && parent >= 0) {
                if (parent == index) descendant = true else parent = rig.bones[parent].parentIndex
            }
            if (descendant) bone.copy(head = add(bone.head, delta), tail = add(bone.tail, delta)) else bone
        }
        return rig.copy(bones = moved)
    }

    private fun add(a: Float3, b: Float3) = Float3(a.x+b.x, a.y+b.y, a.z+b.z)
    private fun segmentDistanceSquared(p:Float3,a:Float3,b:Float3):Float {
        val x=b.x-a.x;val y=b.y-a.y;val z=b.z-a.z;val d=(x*x+y*y+z*z).coerceAtLeast(.000001f)
        val t=(((p.x-a.x)*x+(p.y-a.y)*y+(p.z-a.z)*z)/d).coerceIn(0f,1f)
        val dx=p.x-a.x-x*t;val dy=p.y-a.y-y*t;val dz=p.z-a.z-z*t
        return dx*dx+dy*dy+dz*dz
    }
    private fun rotate(p:Float3,r:Float3):Float3 {
        val x=Math.toRadians(r.x.toDouble());val y=Math.toRadians(r.y.toDouble());val z=Math.toRadians(r.z.toDouble())
        val cz=cos(z).toFloat();val sz=sin(z).toFloat();val a=Float3(p.x*cz-p.y*sz,p.x*sz+p.y*cz,p.z)
        val cy=cos(y).toFloat();val sy=sin(y).toFloat();val b=Float3(a.x*cy+a.z*sy,a.y,-a.x*sy+a.z*cy)
        val cx=cos(x).toFloat();val sx=sin(x).toFloat()
        return Float3(b.x,b.y*cx-b.z*sx,b.y*sx+b.z*cx)
    }
}

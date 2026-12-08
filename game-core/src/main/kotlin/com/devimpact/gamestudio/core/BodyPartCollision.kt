package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

@Serializable
data class BodyPartCollisionSettings(
    val enabled: Boolean = true,
    val iterations: Int = 6,
    val radiusScale: Float = 1f,
    val collisionMargin: Float = 0.004f,
    val correctionStrength: Float = 0.82f,
    val maximumCorrectionPerPass: Float = 0.09f,
    val minimumRadius: Float = 0.012f,
    val maximumContacts: Int = 64
) {
    init {
        require(iterations in 1..16)
        require(radiusScale.isFinite() && radiusScale in 0.25f..2f)
        require(collisionMargin.isFinite() && collisionMargin in 0f..0.05f)
        require(correctionStrength.isFinite() && correctionStrength in 0.05f..1f)
        require(maximumCorrectionPerPass.isFinite() && maximumCorrectionPerPass in 0.005f..0.25f)
        require(minimumRadius.isFinite() && minimumRadius in 0.002f..0.1f)
        require(maximumContacts in 1..256)
    }
}

@Serializable
data class BodyPartCollisionContact(
    val firstBone: String,
    val secondBone: String,
    val penetration: Float,
    val normal: Float3
) {
    init {
        require(firstBone.isNotBlank() && secondBone.isNotBlank())
        require(penetration.isFinite() && penetration >= 0f)
        require(listOf(normal.x,normal.y,normal.z).all { it.isFinite() })
    }
}

@Serializable
data class BodyPartCollisionState(
    val contacts: List<BodyPartCollisionContact> = emptyList(),
    val maximumPenetration: Float = 0f,
    val correctedPairs: Int = 0,
    val solverIterations: Int = 0
) {
    init {
        require(maximumPenetration.isFinite() && maximumPenetration >= 0f)
        require(correctedPairs >= 0 && solverIterations >= 0)
    }
}

data class BodyPartCollisionResult(
    val rig: AutoRigComponent,
    val state: BodyPartCollisionState
)

/**
 * Self-collision for a skinned humanoid rig. Each non-adjacent bone is represented by a
 * capsule; overlapping limb capsules are separated by constrained two-joint IK, preserving
 * connected joints and the original skin weights rather than merely hiding intersections.
 */
object BodyPartCollisionSolver {
    private data class Capsule(val index: Int, val a: Float3, val b: Float3, val radius: Float)
    private data class Closest(val a: Float3, val b: Float3, val distance: Float)

    fun solve(
        source: AutoRigComponent,
        settings: BodyPartCollisionSettings = BodyPartCollisionSettings()
    ): BodyPartCollisionResult {
        if (!settings.enabled) return BodyPartCollisionResult(source, BodyPartCollisionState())
        var rig = source
        val height = (source.bones.maxOf { max(it.head.y,it.tail.y) } -
            source.bones.minOf { min(it.head.y,it.tail.y) }).coerceAtLeast(0.05f)
        var correctedPairs = 0
        var performedIterations = 0
        for (iteration in 0 until settings.iterations) {
            performedIterations++
            var changed = false
            val capsules = buildCapsules(rig,height,settings)
            for (i in capsules.indices) for (j in i+1 until capsules.size) {
                val first = capsules[i]
                val second = capsules[j]
                if (areAdjacent(rig,first.index,second.index)) continue
                val closest = closestPoints(first.a,first.b,second.a,second.b)
                val required = first.radius + second.radius + settings.collisionMargin
                val penetration = required - closest.distance
                if (penetration <= 0.0005f) continue
                val normal = if (closest.distance > 0.00001f) {
                    scale(subtract(closest.a,closest.b),1f/closest.distance)
                } else fallbackNormal(first,second)
                val firstMobility = mobility(rig.bones[first.index].name)
                val secondMobility = mobility(rig.bones[second.index].name)
                val totalMobility = (firstMobility+secondMobility).coerceAtLeast(1f)
                val firstShare = firstMobility/totalMobility
                val secondShare = secondMobility/totalMobility
                val correction = min(
                    penetration*settings.correctionStrength,
                    settings.maximumCorrectionPerPass
                )
                val before = rig
                if (firstMobility > 0f && firstShare > 0f) {
                    rig = moveBoneTip(rig,first.index,scale(normal,correction*firstShare))
                }
                if (secondMobility > 0f && secondShare > 0f) {
                    rig = moveBoneTip(rig,second.index,scale(normal,-correction*secondShare))
                }
                if (rig.bones != before.bones) {
                    changed = true
                    correctedPairs++
                }
            }
            if (!changed) break
        }
        val finalCapsules = buildCapsules(rig,height,settings)
        val contacts = mutableListOf<BodyPartCollisionContact>()
        var maxPenetration = 0f
        for (i in finalCapsules.indices) for (j in i+1 until finalCapsules.size) {
            val a=finalCapsules[i]; val b=finalCapsules[j]
            if (areAdjacent(rig,a.index,b.index)) continue
            val closest=closestPoints(a.a,a.b,b.a,b.b)
            val penetration=a.radius+b.radius+settings.collisionMargin-closest.distance
            if (penetration>0.0005f) {
                maxPenetration=max(maxPenetration,penetration)
                if (contacts.size<settings.maximumContacts) {
                    val normal=if(closest.distance>0.00001f) scale(subtract(closest.a,closest.b),1f/closest.distance) else fallbackNormal(a,b)
                    contacts.add(BodyPartCollisionContact(
                        rig.bones[a.index].name,rig.bones[b.index].name,penetration,normal
                    ))
                }
            }
        }
        return BodyPartCollisionResult(rig,BodyPartCollisionState(
            contacts=contacts,maximumPenetration=maxPenetration,
            correctedPairs=correctedPairs,solverIterations=performedIterations
        ))
    }

    private fun buildCapsules(rig: AutoRigComponent,height: Float,settings: BodyPartCollisionSettings): List<Capsule> =
        rig.bones.mapIndexedNotNull { index,bone ->
            val name=bone.name.lowercase()
            if (name=="root" || name.contains("finger") || name.contains("toe")) return@mapIndexedNotNull null
            val head=AutoRigging.posedHead(rig,index)
            val tail=AutoRigging.posedTail(rig,index)
            val length=distance(head,tail)
            val factor=when {
                name.contains("head") -> 0.085f
                name.contains("neck") -> 0.048f
                name.contains("pelvis") || name.contains("hip") -> 0.105f
                name.contains("spine") || name.contains("chest") -> 0.095f
                name.contains("shoulder") -> 0.052f
                name.contains("upperarm") || name.contains("forearm") -> 0.042f
                name.contains("hand") -> 0.038f
                name.contains("thigh") -> 0.068f
                name.contains("shin") -> 0.052f
                name.contains("foot") -> 0.048f
                else -> 0.035f
            }
            val radius=max(settings.minimumRadius,height*factor)*settings.radiusScale
            Capsule(index,head,tail,max(radius,length*0.12f*settings.radiusScale))
        }

    private fun areAdjacent(rig: AutoRigComponent,a: Int,b: Int): Boolean {
        val first=rig.bones[a]; val second=rig.bones[b]
        if(first.parentIndex==b || second.parentIndex==a) return true
        fun ancestorDistance(descendant:Int,ancestor:Int):Int {
            var cursor=rig.bones[descendant].parentIndex
            var distance=1
            while(cursor>=0) {
                if(cursor==ancestor) return distance
                cursor=rig.bones[cursor].parentIndex
                distance++
            }
            return -1
        }
        val hierarchyDistance=max(ancestorDistance(a,b),ancestorDistance(b,a))
        if(hierarchyDistance !in 1..2) return false
        val firstName=first.name.lowercase(); val secondName=second.name.lowercase()
        val sameSide=firstName.endsWith("_l") && secondName.endsWith("_l") ||
            firstName.endsWith("_r") && secondName.endsWith("_r")
        val limbTokens=listOf("shoulder","upperarm","forearm","hand","thigh","shin","foot")
        val sameLimbBranch=sameSide && limbTokens.any { firstName.contains(it) } &&
            limbTokens.any { secondName.contains(it) }
        val coreTokens=listOf("pelvis","spine","chest","neck","head")
        val bothCore=coreTokens.any { firstName.contains(it) } && coreTokens.any { secondName.contains(it) }
        return sameLimbBranch || bothCore
    }

    private fun mobility(name: String): Float {
        val n=name.lowercase()
        return when {
            n.contains("hand") || n.contains("foot") -> 4f
            n.contains("forearm") || n.contains("shin") -> 3.5f
            n.contains("upperarm") || n.contains("thigh") -> 3f
            n.contains("shoulder") || n.contains("head") -> 1.5f
            n.contains("neck") -> 0.8f
            n.contains("pelvis") -> 0f
            n.contains("spine") || n.contains("chest") -> 0.25f
            else -> 1f
        }
    }

    private fun moveBoneTip(rig: AutoRigComponent,index: Int,delta: Float3): AutoRigComponent {
        val parent=rig.bones[index].parentIndex
        if(parent<0 || rig.bones[parent].name.equals("Root",true)) return rig
        val target=add(AutoRigging.posedTail(rig,index),delta)
        return AutoRigging.solveChainIk(rig,listOf(parent,index),target,iterations=8)
    }

    private fun closestPoints(p1:Float3,q1:Float3,p2:Float3,q2:Float3):Closest {
        val d1=subtract(q1,p1); val d2=subtract(q2,p2); val r=subtract(p1,p2)
        val a=dot(d1,d1); val e=dot(d2,d2); val f=dot(d2,r)
        var s:Float; var t:Float
        if(a<=1e-8f && e<=1e-8f) return Closest(p1,p2,distance(p1,p2))
        if(a<=1e-8f) { s=0f; t=(f/e).coerceIn(0f,1f) }
        else {
            val c=dot(d1,r)
            if(e<=1e-8f) { t=0f; s=(-c/a).coerceIn(0f,1f) }
            else {
                val b=dot(d1,d2); val denom=a*e-b*b
                s=if(abs(denom)>1e-8f) ((b*f-c*e)/denom).coerceIn(0f,1f) else 0f
                t=(b*s+f)/e
                if(t<0f) { t=0f; s=(-c/a).coerceIn(0f,1f) }
                else if(t>1f) { t=1f; s=((b-c)/a).coerceIn(0f,1f) }
            }
        }
        val pa=add(p1,scale(d1,s)); val pb=add(p2,scale(d2,t))
        return Closest(pa,pb,distance(pa,pb))
    }

    private fun fallbackNormal(a:Capsule,b:Capsule):Float3 {
        val midA=scale(add(a.a,a.b),0.5f); val midB=scale(add(b.a,b.b),0.5f)
        val delta=subtract(midA,midB)
        if(dot(delta,delta)>1e-8f) return normalize(delta)
        return if(a.index%2==0) Float3(1f,0f,0f) else Float3(0f,0f,1f)
    }
    private fun add(a:Float3,b:Float3)=Float3(a.x+b.x,a.y+b.y,a.z+b.z)
    private fun subtract(a:Float3,b:Float3)=Float3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun scale(a:Float3,s:Float)=Float3(a.x*s,a.y*s,a.z*s)
    private fun dot(a:Float3,b:Float3)=a.x*b.x+a.y*b.y+a.z*b.z
    private fun distance(a:Float3,b:Float3)=sqrt(dot(subtract(a,b),subtract(a,b)))
    private fun normalize(a:Float3):Float3 { val d=sqrt(dot(a,a)).coerceAtLeast(1e-6f); return scale(a,1f/d) }
}

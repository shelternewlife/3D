package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlinx.serialization.Serializable

@Serializable
data class BodyPhysicsConstraintSettings(
    val enabled: Boolean = true,
    val angularStiffness: Float = 120f,
    val angularDamping: Float = 18f,
    val maximumAngularSpeedDegrees: Float = 1080f,
    val maximumAngularStepDegrees: Float = 45f,
    val enforceJointLimits: Boolean = true
) {
    init {
        require(angularStiffness.isFinite() && angularStiffness in 1f..500f)
        require(angularDamping.isFinite() && angularDamping in 0f..80f)
        require(maximumAngularSpeedDegrees.isFinite() && maximumAngularSpeedDegrees in 30f..3600f)
        require(maximumAngularStepDegrees.isFinite() && maximumAngularStepDegrees in 0.5f..180f)
    }
}

@Serializable
data class BodyPhysicsConstraintState(
    val previousRotations: List<Float3> = emptyList(),
    val angularVelocities: List<Float3> = emptyList(),
    val constrainedJoints: Int = 0,
    val maximumLimitViolationDegrees: Float = 0f,
    val maximumAngularSpeedViolationDegreesPerSecond: Float = 0f,
    val solverPasses: Int = 0,
    val initialized: Boolean = false
) {
    init {
        require(constrainedJoints >= 0 && solverPasses >= 0)
        require(maximumLimitViolationDegrees.isFinite() && maximumLimitViolationDegrees >= 0f)
        require(maximumAngularSpeedViolationDegreesPerSecond.isFinite() && maximumAngularSpeedViolationDegreesPerSecond >= 0f)
        require(previousRotations.all { listOf(it.x,it.y,it.z).all { value -> value.isFinite() } })
        require(angularVelocities.all { listOf(it.x,it.y,it.z).all(Float::isFinite) })
        require(previousRotations.size == angularVelocities.size || previousRotations.isEmpty() || angularVelocities.isEmpty())
    }
}

data class BodyPhysicsConstraintResult(
    val rig: AutoRigComponent,
    val state: BodyPhysicsConstraintState
)

/**
 * Projects animated joint rotations into anatomical limits and integrates bounded,
 * damped angular motion. Bone segment lengths remain rigid because the solver changes
 * rotations only; it never scales or edits bind-pose vertices or skin weights.
 */
object BodyPhysicsConstraintSolver {
    fun solve(
        source: AutoRigComponent,
        settings: BodyPhysicsConstraintSettings = BodyPhysicsConstraintSettings(),
        previous: BodyPhysicsConstraintState = BodyPhysicsConstraintState(),
        deltaSeconds: Float
    ): BodyPhysicsConstraintResult {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        if (!settings.enabled) return BodyPhysicsConstraintResult(source, BodyPhysicsConstraintState())
        val dt = deltaSeconds.coerceAtMost(0.1f)
        val canIntegrate = previous.initialized &&
            previous.previousRotations.size == source.bones.size &&
            previous.angularVelocities.size == source.bones.size && dt > 1e-6f
        var rig = source
        var constrained = 0
        var maxLimitViolation = 0f
        var maxSpeedViolation = 0f
        val nextRotations = MutableList(source.bones.size) { Float3() }
        val nextVelocities = MutableList(source.bones.size) { Float3() }
        val response = if (dt > 0f) 1f-exp(-settings.angularStiffness*dt) else 1f
        val damping = if (dt > 0f) exp(-settings.angularDamping*dt) else 0f

        source.bones.indices.forEach { index ->
            val desired = source.bones[index].rotationDegrees
            val limit = if (settings.enforceJointLimits) {
                AutoRigging.jointLimit(source,index) ?: anatomicalLimit(source.bones[index].name,index)
            } else null
            val limited = if (limit == null) desired else Float3(
                desired.x.coerceIn(limit.minRotationDegrees.x,limit.maxRotationDegrees.x),
                desired.y.coerceIn(limit.minRotationDegrees.y,limit.maxRotationDegrees.y),
                desired.z.coerceIn(limit.minRotationDegrees.z,limit.maxRotationDegrees.z)
            )
            val violation = maxOf(abs(desired.x-limited.x),abs(desired.y-limited.y),abs(desired.z-limited.z))
            maxLimitViolation=max(maxLimitViolation,violation)
            val previousRotation = if (canIntegrate) previous.previousRotations[index] else limited
            val previousVelocity = if (canIntegrate) previous.angularVelocities[index] else Float3()
            fun integrate(target:Float,old:Float,oldVelocity:Float):Pair<Float,Float> {
                if (!canIntegrate) return target to 0f
                val delta=shortestAngle(target-old)
                val desiredVelocity=delta/dt
                var velocity=(oldVelocity+(desiredVelocity-oldVelocity)*response)*damping
                val speed=abs(velocity)
                if(speed>settings.maximumAngularSpeedDegrees) {
                    maxSpeedViolation=max(maxSpeedViolation,speed-settings.maximumAngularSpeedDegrees)
                    velocity=velocity.coerceIn(-settings.maximumAngularSpeedDegrees,settings.maximumAngularSpeedDegrees)
                }
                var step=(velocity*dt).coerceIn(-settings.maximumAngularStepDegrees,settings.maximumAngularStepDegrees)
                if(abs(step)>=abs(delta) || step*delta<=0f) {
                    step=delta
                    velocity=0f
                }
                return (old+step) to velocity
            }
            val x=integrate(limited.x,previousRotation.x,previousVelocity.x)
            val y=integrate(limited.y,previousRotation.y,previousVelocity.y)
            val z=integrate(limited.z,previousRotation.z,previousVelocity.z)
            var resolved=Float3(x.first,y.first,z.first)
            if(limit!=null) resolved=Float3(
                resolved.x.coerceIn(limit.minRotationDegrees.x,limit.maxRotationDegrees.x),
                resolved.y.coerceIn(limit.minRotationDegrees.y,limit.maxRotationDegrees.y),
                resolved.z.coerceIn(limit.minRotationDegrees.z,limit.maxRotationDegrees.z)
            )
            nextRotations[index]=resolved
            nextVelocities[index]=Float3(x.second,y.second,z.second)
            if (violation>1e-4f || resolved!=desired) constrained++
            rig=AutoRigging.setBoneRotation(rig,index,resolved)
        }
        return BodyPhysicsConstraintResult(rig,BodyPhysicsConstraintState(
            previousRotations=nextRotations,
            angularVelocities=nextVelocities,
            constrainedJoints=constrained,
            maximumLimitViolationDegrees=maxLimitViolation,
            maximumAngularSpeedViolationDegreesPerSecond=maxSpeedViolation,
            solverPasses=1,
            initialized=true
        ))
    }


    private fun anatomicalLimit(name:String,index:Int):BoneJointLimit? {
        val n=name.lowercase().replace("_","").replace("-","").replace(" ","")
        val range=when {
            n.contains("pelvis") || n.contains("hip") -> Float3(-35f,-25f,-30f) to Float3(35f,25f,30f)
            n.contains("spine") -> Float3(-30f,-25f,-25f) to Float3(30f,25f,25f)
            n.contains("chest") -> Float3(-35f,-30f,-30f) to Float3(35f,30f,30f)
            n.contains("neck") -> Float3(-35f,-45f,-35f) to Float3(35f,45f,35f)
            n.contains("head") -> Float3(-45f,-60f,-45f) to Float3(45f,60f,45f)
            n.contains("shoulder") -> Float3(-55f,-65f,-65f) to Float3(55f,65f,65f)
            n.contains("upperarm") -> Float3(-120f,-100f,-120f) to Float3(120f,100f,120f)
            n.contains("forearm") -> Float3(-12f,-12f,-150f) to Float3(12f,12f,8f)
            n.contains("hand") || n.contains("wrist") -> Float3(-70f,-45f,-55f) to Float3(70f,45f,55f)
            n.contains("thigh") -> Float3(-100f,-50f,-65f) to Float3(100f,50f,65f)
            n.contains("shin") -> Float3(-10f,-10f,-155f) to Float3(10f,10f,10f)
            n.contains("foot") -> Float3(-45f,-35f,-35f) to Float3(45f,35f,35f)
            else -> return null
        }
        return BoneJointLimit(index,range.first,range.second)
    }

    private fun shortestAngle(value:Float):Float {
        var result=(value+180f)%360f
        if(result<0f) result+=360f
        return result-180f
    }
}

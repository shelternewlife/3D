package com.devimpact.gamestudio.core

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

@Serializable
data class SecondaryMotionSettings(
    val enabled: Boolean = true,
    val stiffness: Float = 48f,
    val damping: Float = 8.5f,
    val mass: Float = 0.35f,
    val gravity: Float3 = Float3(0f,-0.65f,0f),
    val maximumDisplacement: Float = 0.22f,
    val collisionRadius: Float = 0.025f,
    val substepSeconds: Float = 1f/120f
) {
    init {
        require(stiffness.isFinite() && stiffness in 1f..300f)
        require(damping.isFinite() && damping in 0.1f..60f)
        require(mass.isFinite() && mass in 0.02f..10f)
        require(listOf(gravity.x,gravity.y,gravity.z).all { it.isFinite() })
        require(maximumDisplacement.isFinite() && maximumDisplacement in 0.005f..1.5f)
        require(collisionRadius.isFinite() && collisionRadius in 0.001f..0.25f)
        require(substepSeconds.isFinite() && substepSeconds in 1f/1000f..1f/30f)
    }
}

@Serializable
data class SecondaryMotionState(
    val position: Float3,
    val velocity: Float3 = Float3(),
    val target: Float3 = position,
    val collisionCount: Int = 0,
    val simulatedTimeSeconds: Float = 0f
) {
    init {
        require(listOf(position.x,position.y,position.z,velocity.x,velocity.y,velocity.z,
            target.x,target.y,target.z,simulatedTimeSeconds).all { it.isFinite() })
        require(collisionCount >= 0 && simulatedTimeSeconds >= 0f)
    }
}

data class SecondaryMotionCapsule(
    val boneName: String,
    val start: Float3,
    val end: Float3,
    val radius: Float
) {
    init {
        require(boneName.isNotBlank() && radius.isFinite() && radius > 0f)
        require(listOf(start.x,start.y,start.z,end.x,end.y,end.z).all { it.isFinite() })
    }
}

/** Damped spring dynamics for bone-attached straps and accessories, with skeletal capsule collision. */
class SecondaryMotionRuntime(
    initialPosition: Float3,
    var settings: SecondaryMotionSettings = SecondaryMotionSettings()
) {
    var state: SecondaryMotionState = SecondaryMotionState(initialPosition)
        private set

    fun reset(target: Float3 = state.target) {
        state = SecondaryMotionState(position=target,target=target,simulatedTimeSeconds=state.simulatedTimeSeconds)
    }

    fun advance(
        target: Float3,
        deltaSeconds: Float,
        obstacles: List<SecondaryMotionCapsule> = emptyList()
    ): SecondaryMotionState {
        if (!settings.enabled || !deltaSeconds.isFinite() || deltaSeconds <= 0f) {
            state = state.copy(target=target)
            return state
        }
        val dt = deltaSeconds.coerceAtMost(0.25f)
        val steps = ceil(dt/settings.substepSeconds).toInt().coerceIn(1,64)
        val step = dt/steps
        var position=state.position
        var velocity=state.velocity
        var contacts=0
        repeat(steps) {
            val displacement=subtract(target,position)
            val acceleration=add(
                scale(displacement,settings.stiffness/settings.mass),
                add(scale(velocity,-settings.damping/settings.mass),settings.gravity)
            )
            velocity=add(velocity,scale(acceleration,step))
            position=add(position,scale(velocity,step))
            val fromTarget=subtract(position,target)
            val distance=length(fromTarget)
            if(distance>settings.maximumDisplacement) {
                position=add(target,scale(fromTarget,settings.maximumDisplacement/distance))
                val outward=dot(velocity,fromTarget)/max(distance,1e-6f)
                if(outward>0f) velocity=subtract(velocity,scale(fromTarget,outward/distance))
            }
            obstacles.forEach { obstacle ->
                val closest=closestPoint(position,obstacle.start,obstacle.end)
                val delta=subtract(position,closest)
                val distanceToBody=length(delta)
                val minimum=obstacle.radius+settings.collisionRadius
                if(distanceToBody<minimum) {
                    val normal=if(distanceToBody>1e-6f) scale(delta,1f/distanceToBody) else Float3(0f,0f,1f)
                    position=add(closest,scale(normal,minimum))
                    val inward=dot(velocity,normal)
                    if(inward<0f) velocity=subtract(velocity,scale(normal,inward))
                    contacts++
                }
            }
        }
        state=SecondaryMotionState(
            position=position,velocity=velocity,target=target,
            collisionCount=contacts,simulatedTimeSeconds=state.simulatedTimeSeconds+dt
        )
        return state
    }

    private fun closestPoint(point:Float3,a:Float3,b:Float3):Float3 {
        val ab=subtract(b,a)
        val denominator=dot(ab,ab)
        val t=if(denominator<=1e-9f) 0f else (dot(subtract(point,a),ab)/denominator).coerceIn(0f,1f)
        return add(a,scale(ab,t))
    }
    private fun add(a:Float3,b:Float3)=Float3(a.x+b.x,a.y+b.y,a.z+b.z)
    private fun subtract(a:Float3,b:Float3)=Float3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun scale(a:Float3,s:Float)=Float3(a.x*s,a.y*s,a.z*s)
    private fun dot(a:Float3,b:Float3)=a.x*b.x+a.y*b.y+a.z*b.z
    private fun length(a:Float3)=sqrt(dot(a,a))
}

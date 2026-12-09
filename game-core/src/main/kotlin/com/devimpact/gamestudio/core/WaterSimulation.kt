package com.devimpact.gamestudio.core

import kotlin.math.*

/** Tunable parameters for the deterministic CPU water solver and its render surface output. */
data class WaterSimulationSettings(
    val gridResolution: Int = 48,
    val shorelineFoamDepth: Float = 1.6f,
    val crestFoamThreshold: Float = 0.62f,
    val foamPersistenceSeconds: Float = 2.4f,
    val rippleLifetimeSeconds: Float = 5f,
    val rippleSpeed: Float = 3.2f,
    val waterDensity: Float = 1000f,
    val gravity: Float = 9.81f,
    val dragCoefficient: Float = 1.1f
) {
    init {
        require(gridResolution in 4..256)
        require(shorelineFoamDepth.isFinite() && shorelineFoamDepth in 0.05f..30f)
        require(crestFoamThreshold.isFinite() && crestFoamThreshold in 0f..1f)
        require(foamPersistenceSeconds.isFinite() && foamPersistenceSeconds in 0.1f..30f)
        require(rippleLifetimeSeconds.isFinite() && rippleLifetimeSeconds in 0.25f..30f)
        require(rippleSpeed.isFinite() && rippleSpeed in 0.1f..30f)
        require(waterDensity.isFinite() && waterDensity in 100f..2000f)
        require(gravity.isFinite() && gravity in 0.1f..30f)
        require(dragCoefficient.isFinite() && dragCoefficient in 0f..20f)
    }
}

data class WaterRippleImpulse(
    val id: Long,
    val x: Float,
    val z: Float,
    val radius: Float,
    val amplitude: Float,
    val startTimeSeconds: Float
) {
    init {
        require(listOf(x,z,radius,amplitude,startTimeSeconds).all(Float::isFinite))
        require(radius > 0f && amplitude.isFinite() && startTimeSeconds >= 0f)
    }
}

data class WaterSurfaceSample(
    val height: Float,
    val normal: Float3,
    val foam: Float,
    val verticalVelocity: Float,
    val waterDepth: Float
)

data class WaterBodyState(
    val id: String,
    val center: Float3,
    val halfExtents: Float3,
    val velocity: Float3,
    val massKilograms: Float
) {
    init {
        require(id.isNotBlank())
        require(listOf(center.x,center.y,center.z,halfExtents.x,halfExtents.y,halfExtents.z,
            velocity.x,velocity.y,velocity.z,massKilograms).all(Float::isFinite))
        require(halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f && massKilograms > 0f)
    }
}

data class WaterBodyResponse(
    val submergedFraction: Float,
    val buoyancyForceNewtons: Float,
    val dragForce: Float3,
    val waterlineHeight: Float,
    val contactPoint: Float3
)

data class WaterSurfaceFrame(
    val timeSeconds: Float,
    val vertices: List<Float3>,
    val normals: List<Float3>,
    val foam: List<Float>,
    val indices: List<Int>
) {
    init {
        require(vertices.size == normals.size && vertices.size == foam.size)
        require(foam.all { it.isFinite() && it in 0f..1f })
        require(indices.all { it in vertices.indices })
    }
}

/**
 * Stateful water interaction solver. It evaluates the base Gerstner-like wave field,
 * radial body-impact ripples, finite-difference normals, crest/shore foam and buoyancy/drag.
 * Terrain height is injected by the caller so ocean and pond simulations share the same solver.
 */
class WaterSimulationRuntime(
    private val worldSettings: EnvironmentWorldSettings,
    private val simulationSettings: WaterSimulationSettings = WaterSimulationSettings(),
    private val terrainHeightAt: (Float, Float) -> Float = { _, _ -> worldSettings.seaLevel - 2f }
) {
    private val impulses = ArrayList<WaterRippleImpulse>()
    private var nextImpulseId = 1L
    var elapsedSeconds: Float = 0f
        private set

    val activeRippleCount: Int get() = impulses.size

    fun advance(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        elapsedSeconds += deltaSeconds.coerceAtMost(10f)
        impulses.removeAll { elapsedSeconds - it.startTimeSeconds >= simulationSettings.rippleLifetimeSeconds }
    }

    /** Adds a physical disturbance from a body impact, splash, projectile or scripted event. */
    fun addImpulse(x: Float, z: Float, radius: Float, amplitude: Float): Long {
        require(listOf(x,z,radius,amplitude).all(Float::isFinite) && radius > 0f)
        val impulse = WaterRippleImpulse(nextImpulseId++,x,z,radius,amplitude,elapsedSeconds)
        impulses += impulse
        return impulse.id
    }

    /** Converts a body's entry/impact into a radial wave; shallow impacts generate stronger splash. */
    fun interactWithBody(body: WaterBodyState, createImpactRipple: Boolean = true): WaterBodyResponse {
        val waterline = sample(body.center.x,body.center.z).height
        val bottom = body.center.y - body.halfExtents.y
        val top = body.center.y + body.halfExtents.y
        val submerged = ((waterline-bottom)/(top-bottom)).coerceIn(0f,1f)
        val volume = 8f*body.halfExtents.x*body.halfExtents.y*body.halfExtents.z
        val buoyancy = simulationSettings.waterDensity*simulationSettings.gravity*volume*submerged
        val relativeSpeed = sqrt(body.velocity.x*body.velocity.x + body.velocity.y*body.velocity.y + body.velocity.z*body.velocity.z)
        val dragScale = 0.5f*simulationSettings.waterDensity*simulationSettings.dragCoefficient*volume*submerged*relativeSpeed
        val drag = if (relativeSpeed > 1e-5f) Float3(
            -body.velocity.x/relativeSpeed*dragScale,
            -body.velocity.y/relativeSpeed*dragScale,
            -body.velocity.z/relativeSpeed*dragScale
        ) else Float3(0f,0f,0f)
        if (createImpactRipple && submerged > 0f && abs(body.velocity.y) > 0.15f) {
            val impact = (abs(body.velocity.y)*0.12f*submerged).coerceIn(0.04f,1.8f)
            addImpulse(body.center.x,body.center.z,max(body.halfExtents.x,body.halfExtents.z)*2.2f,impact)
        }
        return WaterBodyResponse(submerged,buoyancy,drag,waterline,Float3(body.center.x,waterline,body.center.z))
    }

    fun sample(x: Float, z: Float): WaterSurfaceSample {
        require(x.isFinite() && z.isFinite())
        val epsilon = 0.12f
        val height = heightAt(x,z)
        val dx = (heightAt(x+epsilon,z)-heightAt(x-epsilon,z))/(2f*epsilon)
        val dz = (heightAt(x,z+epsilon)-heightAt(x,z-epsilon))/(2f*epsilon)
        val normalLength = sqrt(dx*dx+1f+dz*dz)
        val normal = Float3(-dx/normalLength,1f/normalLength,-dz/normalLength)
        val previous = heightAt(x,z,max(0f,elapsedSeconds-0.04f))
        val next = heightAt(x,z,elapsedSeconds+0.04f)
        val verticalVelocity = (next-previous)/0.08f
        val depth = (height-terrainHeightAt(x,z)).coerceAtLeast(0f)
        val shoreFoam = 1f-smoothstep(0f,simulationSettings.shorelineFoamDepth,depth)
        val slope = sqrt(dx*dx+dz*dz)
        val crestFoam = smoothstep(simulationSettings.crestFoamThreshold,1.8f,slope*2.2f+abs(verticalVelocity)*0.08f)
        val foam = max(shoreFoam,crestFoam).coerceIn(0f,1f)
        return WaterSurfaceSample(height,normal,foam,verticalVelocity,depth)
    }

    /** Produces a real displaced grid for a renderer; vertex positions, normals and foam are per-vertex. */
    fun buildSurfaceFrame(width: Float, depth: Float): WaterSurfaceFrame {
        require(width.isFinite() && width > 0f && depth.isFinite() && depth > 0f)
        val n = simulationSettings.gridResolution
        val vertices = ArrayList<Float3>((n+1)*(n+1))
        val normals = ArrayList<Float3>((n+1)*(n+1))
        val foam = ArrayList<Float>((n+1)*(n+1))
        val indices = ArrayList<Int>(n*n*6)
        for (zIndex in 0..n) for (xIndex in 0..n) {
            val x = (xIndex.toFloat()/n-0.5f)*width
            val z = (zIndex.toFloat()/n-0.5f)*depth
            val point = sample(x,z)
            vertices += Float3(x,point.height,z)
            normals += point.normal
            foam += point.foam
        }
        for (zIndex in 0 until n) for (xIndex in 0 until n) {
            val a = zIndex*(n+1)+xIndex
            val b = a+1
            val c = a+n+1
            val d = c+1
            indices.addAll(listOf(a,c,b,b,c,d))
        }
        return WaterSurfaceFrame(elapsedSeconds,vertices,normals,foam,indices)
    }

    private fun heightAt(x: Float,z: Float,time: Float = elapsedSeconds): Float {
        var height = EnvironmentWorldSystem.waterHeight(worldSettings,x,z,time)
        for (impulse in impulses) {
            val age = time-impulse.startTimeSeconds
            if (age < 0f || age >= simulationSettings.rippleLifetimeSeconds) continue
            val dx=x-impulse.x
            val dz=z-impulse.z
            val distance=sqrt(dx*dx+dz*dz)
            val envelope=exp(-age/simulationSettings.foamPersistenceSeconds)*(1f-smoothstep(0f,impulse.radius*1.8f,distance))
            val phase=(distance-simulationSettings.rippleSpeed*age)*2.4f
            height += sin(phase)*impulse.amplitude*envelope
        }
        return height
    }

    private fun smoothstep(edge0: Float,edge1: Float,value: Float): Float {
        val t=((value-edge0)/(edge1-edge0)).coerceIn(0f,1f)
        return t*t*(3f-2f*t)
    }
}

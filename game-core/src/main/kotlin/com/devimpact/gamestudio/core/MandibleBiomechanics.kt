package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

/**
 * Deterministic, real-time mandible kinematics and muscle-force approximation.
 *
 * The solver models bilateral condylar hinge/glide motion and applies the resulting
 * rigid lower-jaw motion to a bound lower-face region. It is not a medical TMJ model,
 * FEM tissue simulation, or a separately segmented mandible mesh.
 */
@Serializable
data class MandibleMuscleAttachment(
    val id: String,
    val origin: Float3,
    val insertion: Float3,
    val maximumForce: Float,
    val activation: Float = 0f
) {
    init {
        require(id.isNotBlank())
        require(listOf(origin.x, origin.y, origin.z, insertion.x, insertion.y, insertion.z, maximumForce, activation).all(Float::isFinite))
        require(maximumForce >= 0f && activation in 0f..1f)
        require(distance(origin, insertion) > 1e-6f)
    }

    companion object {
        private fun distance(a: Float3, b: Float3): Float {
            val x=a.x-b.x; val y=a.y-b.y; val z=a.z-b.z
            return sqrt(x*x+y*y+z*z)
        }
    }
}

@Serializable
data class MandibleRig(
    val bindVertexCount: Int,
    val leftCondylarCenter: Float3,
    val rightCondylarCenter: Float3,
    val hingePivot: Float3,
    val jawRegionWeights: List<Float>,
    val muscles: List<MandibleMuscleAttachment>,
    val maximumOpeningRadians: Float = 0.62f,
    val maximumProtrusion: Float,
    val maximumLateralExcursion: Float
) {
    init {
        require(bindVertexCount >= 4 && jawRegionWeights.size == bindVertexCount)
        require(jawRegionWeights.all { it.isFinite() && it in 0f..1f })
        require(muscles.map { it.id }.distinct().size == muscles.size)
        require(maximumOpeningRadians.isFinite() && maximumOpeningRadians in 0.1f..1.2f)
        require(maximumProtrusion.isFinite() && maximumProtrusion >= 0f)
        require(maximumLateralExcursion.isFinite() && maximumLateralExcursion >= 0f)
    }
}

@Serializable
data class MandibleControls(
    val opening: Float = 0f,
    val protrusion: Float = 0f,
    val lateralExcursion: Float = 0f
) {
    init {
        require(opening.isFinite() && opening in 0f..1f)
        require(protrusion.isFinite() && protrusion in -1f..1f)
        require(lateralExcursion.isFinite() && lateralExcursion in -1f..1f)
    }
}

@Serializable
data class MandibleAuthoringState(
    val rig: MandibleRig,
    val bindMesh: EditableMesh,
    val controls: MandibleControls = MandibleControls(),
    val muscleActivations: Map<String, Float> = emptyMap(),
    val muscleDriven: Boolean = false
) {
    init { require(bindMesh.vertices.size == rig.bindVertexCount) }
}

@Serializable
data class MandibleMuscleResult(
    val id: String,
    val force: Float3,
    val torqueAroundHinge: Float
)

@Serializable
data class MandibleSimulationResult(
    val mesh: EditableMesh,
    val openingRadians: Float,
    val condylarTranslationLeft: Float3,
    val condylarTranslationRight: Float3,
    val muscleResults: List<MandibleMuscleResult>,
    val netHingeTorque: Float,
    val usedMuscleDrivenMode: Boolean
)

object MandibleBiomechanics {
    private const val MASS = "masseter"
    private const val TEMPORALIS = "temporalis"
    private const val MEDIAL_PTERYGOID = "medial_pterygoid"
    private const val LATERAL_PTERYGOID = "lateral_pterygoid"
    private const val DIGASTRIC = "digastric"

    /** Creates bilateral TMJ landmarks and bind weights from the actual head mesh bounds. */
    fun generate(mesh: EditableMesh): MandibleRig {
        require(mesh.vertices.size >= 4) { "Mandible binding requires at least four vertices." }
        val minX=mesh.vertices.minOf { it.x }; val maxX=mesh.vertices.maxOf { it.x }
        val minY=mesh.vertices.minOf { it.y }; val maxY=mesh.vertices.maxOf { it.y }
        val minZ=mesh.vertices.minOf { it.z }; val maxZ=mesh.vertices.maxOf { it.z }
        val width=(maxX-minX).coerceAtLeast(1e-5f)
        val height=(maxY-minY).coerceAtLeast(1e-5f)
        val depth=(maxZ-minZ).coerceAtLeast(1e-5f)
        val cx=(minX+maxX)*0.5f
        val cy=minY+height*0.90f
        val cz=minZ+depth*0.50f
        val left=Float3(cx-width*0.19f, minY+height*0.48f, cz-depth*0.04f)
        val right=Float3(cx+width*0.19f, minY+height*0.48f, cz-depth*0.04f)
        val pivot=Float3(cx, (left.y+right.y)*0.5f, (left.z+right.z)*0.5f)
        val weights=mesh.vertices.map { v ->
            val normalizedY=(v.y-minY)/height
            val lower=smoothstep(0.79f,0.84f,normalizedY)*(1f-smoothstep(0.91f,0.96f,normalizedY))
            val lateral=1f-0.12f*(abs(v.x-cx)/(width*0.5f)).coerceIn(0f,1f)
            val frontFactor=if(v.z >= minZ+depth*0.20f) 1f else 0.78f
            (lower*lateral*frontFactor).coerceIn(0f,1f)
        }
        fun point(nx:Float, ny:Float, nz:Float)=Float3(cx+nx*width,minY+ny*height,minZ+nz*depth)
        val muscles=listOf(
            MandibleMuscleAttachment(MASS,point(-0.25f,0.97f,0.48f),point(-0.18f,0.84f,0.54f),1f),
            MandibleMuscleAttachment(TEMPORALIS,point(-0.16f,0.99f,0.36f),point(-0.12f,0.91f,0.47f),0.9f),
            MandibleMuscleAttachment(MEDIAL_PTERYGOID,point(0.22f,0.91f,0.42f),point(0.17f,0.84f,0.48f),0.75f),
            MandibleMuscleAttachment(LATERAL_PTERYGOID,point(0.10f,0.93f,0.66f),point(0.19f,0.91f,0.46f),0.65f),
            MandibleMuscleAttachment(DIGASTRIC,point(0f,0.75f,0.42f),point(0f,0.84f,0.51f),0.45f)
        )
        return MandibleRig(mesh.vertices.size,left,right,pivot,weights,muscles,
            maximumOpeningRadians=0.62f,maximumProtrusion=depth*0.075f,maximumLateralExcursion=width*0.035f)
    }

    /**
     * Evaluates either authored kinematic controls or muscle activation. Muscle forces
     * are calculated along attachment lines and their moment about the bilateral hinge
     * axis is reported; muscle-driven mode maps the resulting activation balance to a
     * bounded target pose (not a full inertial/finite-element simulation).
     */
    fun simulate(
        bindMesh: EditableMesh,
        rig: MandibleRig,
        controls: MandibleControls,
        muscleActivations: Map<String,Float> = emptyMap(),
        muscleDriven: Boolean = false
    ): MandibleSimulationResult {
        require(bindMesh.vertices.size==rig.bindVertexCount) { "Mandible bind data does not match mesh topology." }
        require(muscleActivations.values.all { it.isFinite() && it in 0f..1f })
        val muscles=rig.muscles.map { m -> m.copy(activation=muscleActivations[m.id] ?: m.activation) }
        val pivot=rig.hingePivot
        val results=muscles.map { muscle ->
            val dx=muscle.origin.x-muscle.insertion.x
            val dy=muscle.origin.y-muscle.insertion.y
            val dz=muscle.origin.z-muscle.insertion.z
            val length=sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(1e-6f)
            val magnitude=muscle.maximumForce*muscle.activation
            val fx=dx/length*magnitude
            val fy=dy/length*magnitude
            val fz=dz/length*magnitude
            val rx=muscle.insertion.x-pivot.x
            val ry=muscle.insertion.y-pivot.y
            val rz=muscle.insertion.z-pivot.z
            // Projection of r x F onto the transverse (X) hinge axis.
            val torque=ry*fz-rz*fy
            MandibleMuscleResult(muscle.id,Float3(fx,fy,fz),torque)
        }
        val netTorque=results.sumOf { it.torqueAroundHinge.toDouble() }.toFloat()
        val opening=if(muscleDriven) {
            val a=muscles.associate { it.id to it.activation }
            val closing=(a[MASS] ?: 0f)*0.42f+(a[TEMPORALIS] ?: 0f)*0.34f+(a[MEDIAL_PTERYGOID] ?: 0f)*0.24f
            val openingDrive=(a[DIGASTRIC] ?: 0f)*0.62f+(a[LATERAL_PTERYGOID] ?: 0f)*0.38f
            ((openingDrive-closing+0.5f)*rig.maximumOpeningRadians).coerceIn(0f,rig.maximumOpeningRadians)
        } else controls.opening*rig.maximumOpeningRadians
        val protrusion=controls.protrusion*rig.maximumProtrusion
        val lateral=controls.lateralExcursion*rig.maximumLateralExcursion
        val leftTranslation=Float3(lateral*0.35f,0f,protrusion+lateral*0.12f)
        val rightTranslation=Float3(lateral*0.35f,0f,protrusion-lateral*0.12f)
        val translation=Float3(lateral,0f,protrusion)
        val c=cos(opening); val s=sin(opening)
        val vertices=bindMesh.vertices.mapIndexed { index,v ->
            val w=rig.jawRegionWeights[index]
            if(w<=1e-6f) v else {
                val y=v.y-pivot.y
                val z=v.z-pivot.z
                val rotatedY=pivot.y+y*c-z*s
                val rotatedZ=pivot.z+y*s+z*c
                Float3(
                    v.x+translation.x*w,
                    v.y+(rotatedY-v.y)*w+translation.y*w,
                    v.z+(rotatedZ-v.z)*w+translation.z*w
                )
            }
        }
        return MandibleSimulationResult(
            bindMesh.copy(vertices=vertices),opening,leftTranslation,rightTranslation,
            results,netTorque,muscleDriven
        )
    }

    fun neutralActivations(rig: MandibleRig): Map<String,Float> = rig.muscles.associate { it.id to 0f }

    private fun smoothstep(edge0:Float,edge1:Float,value:Float):Float {
        val t=((value-edge0)/(edge1-edge0)).coerceIn(0f,1f)
        return t*t*(3f-2f*t)
    }
}

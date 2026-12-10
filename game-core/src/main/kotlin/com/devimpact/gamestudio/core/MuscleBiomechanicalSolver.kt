package com.devimpact.gamestudio.core

/**
 * Inputs sampled for one musculotendon unit after the animation pose has been evaluated.
 * Fiber/tendon lengths and velocities are world- or character-space measurements converted
 * to the same unit system as AnatomicalMuscleDefinition.
 */
data class MuscleKinematicSample(
    val fiberLength: Float,
    val fiberVelocity: Float,
    val tendonLength: Float,
    val tendonVelocity: Float,
    val signedMomentArmByJoint: Map<String, Float> = emptyMap()
) {
    init {
        require(fiberLength.isFinite() && fiberLength > 1e-6f)
        require(fiberVelocity.isFinite())
        require(tendonLength.isFinite() && tendonLength > 1e-6f)
        require(tendonVelocity.isFinite())
        require(signedMomentArmByJoint.keys.all { it.isNotBlank() })
        require(signedMomentArmByJoint.values.all { it.isFinite() })
    }
}

data class MuscleBiomechanicalFrameResult(
    val mesh: EditableMesh,
    val activationStates: Map<String, MuscleActivationState>,
    val forceResults: Map<String, HillMuscleForceResult>,
    /** Joint ID to summed signed torque contribution, in N·m. */
    val jointTorques: Map<String, Float>,
    val deformationReport: MuscleSimulationReport
)

/**
 * CPU bridge from temporal activation and Hill musculotendon forces to the existing
 * topology-preserving EditableMesh deformation pass. Joint torques are reported for a
 * downstream articulated-body solver; this function does not integrate skeleton joints.
 */
object MuscleBiomechanicalSolver {
    fun step(
        bindMesh: EditableMesh,
        surfaceMuscles: List<MuscleAttachment>,
        anatomy: Map<String, AnatomicalMuscleDefinition>,
        previousActivationStates: Map<String, MuscleActivationState>,
        neuralExcitation: Map<String, Float>,
        kinematics: Map<String, MuscleKinematicSample>,
        deltaTimeSeconds: Float,
        settings: MuscleSimulationSettings = MuscleSimulationSettings()
    ): MuscleBiomechanicalFrameResult {
        require(deltaTimeSeconds.isFinite() && deltaTimeSeconds >= 0f)
        require(surfaceMuscles.map { it.id }.distinct().size == surfaceMuscles.size)
        val surfaceById = surfaceMuscles.associateBy { it.id }
        require(anatomy.keys.all { it in surfaceById }) { "Every anatomical muscle must have a matching surface influence." }
        require(surfaceById.keys.containsAll(anatomy.keys))
        require(neuralExcitation.keys.all { it in anatomy })
        require(kinematics.keys.containsAll(anatomy.keys)) { "Missing musculotendon kinematic samples." }
        require(previousActivationStates.keys.all { it in anatomy })

        val nextStates = LinkedHashMap<String, MuscleActivationState>()
        val forces = LinkedHashMap<String, HillMuscleForceResult>()
        val torques = LinkedHashMap<String, Float>()
        val forceDrivenSurface = surfaceMuscles.map { it.copy(activation = 0f) }.toMutableList()

        anatomy.forEach { (id, definition) ->
            require(definition.id == id) { "Anatomical definition key must match its muscle id." }
            val state = MuscleActivationDynamics.step(
                previousActivationStates[id] ?: MuscleActivationState(),
                neuralExcitation[id] ?: 0f,
                deltaTimeSeconds
            )
            nextStates[id] = state
            val sample = kinematics.getValue(id)
            val force = HillTypeMuscleModel.evaluate(
                definition,
                HillMuscleInput(state.activation, sample.fiberLength, sample.fiberVelocity,
                    sample.tendonLength, sample.tendonVelocity)
            )
            forces[id] = force
            sample.signedMomentArmByJoint.forEach { (joint, momentArm) ->
                torques[joint] = (torques[joint] ?: 0f) +
                    MuscleJointBiomechanics.torque(force.resultantMuscleForce, momentArm)
            }

            val maximum = definition.effectiveMaximumIsometricForce
            val forceActivation = (force.resultantMuscleForce / maximum).coerceIn(0f, 1f)
            val surfaceIndex = forceDrivenSurface.indexOfFirst { it.id == id }
            if (surfaceIndex >= 0) {
                forceDrivenSurface[surfaceIndex] = surfaceById.getValue(id).copy(activation = forceActivation)
            }
        }

        val deformation = MuscleSimulationEngine.simulate(bindMesh, forceDrivenSurface, settings)
        return MuscleBiomechanicalFrameResult(
            deformation.mesh, nextStates, forces, torques, deformation.report
        )
    }
}

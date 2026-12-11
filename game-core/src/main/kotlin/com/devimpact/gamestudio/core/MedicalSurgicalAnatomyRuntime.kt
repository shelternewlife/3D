package com.devimpact.gamestudio.core

/**
 * Scene-level surgical anatomy presentation and procedure interaction.
 * Procedural organ meshes are gameplay anatomy proxies, not clinical-grade anatomical models.
 */
class MedicalSurgicalAnatomyRuntime {
    private data class Visual(val rootId: String, val organId: String, val incisionId: String, val instrumentId: String, val durationSeconds: Float)
    private val visuals = linkedMapOf<String, Visual>()

    fun begin(scene: GameObjectScene, procedure: OrganProcedure): List<String> {
        require(scene.find(procedure.patientId)?.active == true) { "Patient scene object is unavailable." }
        require(procedure.id !in visuals) { "Surgical visualization already exists." }
        val root = scene.create(GameObjectType.EMPTY_PARENT, "Surgical Anatomy ${procedure.id}", procedure.patientId)
        val organ = scene.create(GameObjectType.SPHERE, "${procedure.organ.name} organ", root.id)
        organ.editableMesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 18)
        organ.mesh = MeshComponent(GameObjectType.SPHERE, organColor(procedure.organ))
        organ.material = MaterialComponent(organColor(procedure.organ), roughness = 0.38f)
        organ.transform = ObjectTransform(organPosition(procedure.organ), scale = organScale(procedure.organ))

        val incision = scene.create(GameObjectType.CUBE, "Surgical incision", root.id)
        incision.material = MaterialComponent(Float3(0.72f, 0.12f, 0.16f), roughness = 0.72f)
        incision.transform = ObjectTransform(Float3(0f, 1.05f, 0.19f), scale = Float3(0.16f, 0.018f, 0.012f))

        val instrument = scene.create(GameObjectType.CYLINDER, "Surgical instrument", root.id)
        instrument.material = MaterialComponent(Float3(0.72f, 0.76f, 0.8f), metallic = 0.82f, roughness = 0.2f)
        instrument.transform = ObjectTransform(Float3(-0.22f, 1.18f, 0.24f), Float3(0f, 0f, 28f), Float3(0.018f, 0.22f, 0.018f))
        visuals[procedure.id] = Visual(root.id, organ.id, incision.id, instrument.id, procedure.remainingSeconds)
        return listOf(root.id, organ.id, incision.id, instrument.id)
    }

    fun advance(scene: GameObjectScene, procedure: OrganProcedure) {
        val visual = visuals[procedure.id] ?: return
        val progress = if (visual.durationSeconds <= 0f) 1f
            else ((visual.durationSeconds - procedure.remainingSeconds) / visual.durationSeconds).coerceIn(0f, 1f)
        scene.find(visual.instrumentId)?.let { instrument ->
            instrument.transform = instrument.transform.copy(
                position = Float3(-0.22f + progress * 0.44f, 1.18f, 0.24f)
            )
        }
        scene.find(visual.incisionId)?.let { incision ->
            incision.transform = incision.transform.copy(
                scale = Float3(0.16f + progress * 0.12f, 0.018f, 0.012f)
            )
        }
        if (procedure.status == OrganProcedureStatus.COMPLETED) {
            scene.find(visual.organId)?.let {
                it.material = MaterialComponent(Float3(0.72f, 0.24f, 0.28f), roughness = 0.38f)
            }
            scene.find(visual.incisionId)?.let {
                it.material = MaterialComponent(Float3(0.28f, 0.18f, 0.16f), roughness = 0.8f)
            }
            scene.remove(visual.instrumentId)
            visuals.remove(procedure.id)
        } else if (procedure.status == OrganProcedureStatus.FAILED) {
            scene.find(visual.organId)?.let {
                it.material = MaterialComponent(Float3(0.35f, 0.08f, 0.1f), roughness = 0.5f)
            }
            scene.remove(visual.instrumentId)
            visuals.remove(procedure.id)
        }
    }

    fun cancel(scene: GameObjectScene, procedureId: String) {
        visuals.remove(procedureId)?.let { scene.remove(it.rootId) }
    }

    private fun organColor(organ: MedicalOrgan) = when (organ) {
        MedicalOrgan.HEART -> Float3(0.72f, 0.12f, 0.18f)
        MedicalOrgan.LUNGS -> Float3(0.9f, 0.48f, 0.55f)
        MedicalOrgan.LIVER -> Float3(0.48f, 0.18f, 0.12f)
        MedicalOrgan.KIDNEYS -> Float3(0.55f, 0.2f, 0.24f)
        MedicalOrgan.BRAIN -> Float3(0.82f, 0.58f, 0.65f)
    }

    private fun organPosition(organ: MedicalOrgan) = when (organ) {
        MedicalOrgan.HEART -> Float3(-0.055f, 1.15f, 0.12f)
        MedicalOrgan.LUNGS -> Float3(0f, 1.22f, -0.02f)
        MedicalOrgan.LIVER -> Float3(0.11f, 0.98f, 0.02f)
        MedicalOrgan.KIDNEYS -> Float3(0f, 0.91f, -0.09f)
        MedicalOrgan.BRAIN -> Float3(0f, 1.62f, 0f)
    }

    private fun organScale(organ: MedicalOrgan) = when (organ) {
        MedicalOrgan.HEART -> Float3(0.13f, 0.16f, 0.1f)
        MedicalOrgan.LUNGS -> Float3(0.22f, 0.2f, 0.09f)
        MedicalOrgan.LIVER -> Float3(0.22f, 0.13f, 0.11f)
        MedicalOrgan.KIDNEYS -> Float3(0.17f, 0.11f, 0.08f)
        MedicalOrgan.BRAIN -> Float3(0.16f, 0.13f, 0.14f)
    }
}

package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt
import kotlin.math.pow

@Serializable
data class FieldStealthComponent(
    val visualSignature: Float = 1f,
    val thermalSignature: Float = 1f,
    val radarSignature: Float = 1f,
    val noiseSignature: Float = 1f,
    val movementNoise: Float = 1f,
    val camouflageColor: Float3 = Float3(0.24f, 0.31f, 0.18f),
    val camouflageCoverage: Float = 0f
) {
    init {
        require(listOf(visualSignature, thermalSignature, radarSignature, noiseSignature, movementNoise).all { it.isFinite() && it in 0f..2f })
        require(listOf(camouflageColor.x, camouflageColor.y, camouflageColor.z).all { it.isFinite() && it in 0f..1f })
        require(camouflageCoverage.isFinite() && camouflageCoverage in 0f..1f)
    }
}

@Serializable
enum class FieldSignalKind { RADIO, RADAR, JAMMER, DISTRESS }

@Serializable
data class FieldSignalComponent(
    val kind: FieldSignalKind,
    val frequencyMHz: Float,
    val transmitPower: Float = 1f,
    val effectiveRange: Float = 500f,
    val bandwidthMHz: Float = 1f,
    val active: Boolean = true,
    val encrypted: Boolean = false
) {
    init {
        require(frequencyMHz.isFinite() && frequencyMHz in 1f..6000f)
        require(transmitPower.isFinite() && transmitPower in 0f..100f)
        require(effectiveRange.isFinite() && effectiveRange in 1f..10000f)
        require(bandwidthMHz.isFinite() && bandwidthMHz in 0.01f..100f)
    }
}

@Serializable
data class FieldIntegrityComponent(val maximum: Float = 100f, val current: Float = maximum) {
    init { require(maximum.isFinite() && maximum > 0f && current.isFinite() && current in 0f..maximum) }
}

@Serializable
data class FieldSignalContact(
    val emitterId: String,
    val emitterName: String,
    val kind: FieldSignalKind,
    val frequencyMHz: Float,
    val distance: Float,
    val receivedStrength: Float,
    val confidence: Float,
    val encrypted: Boolean
)

@Serializable
data class FieldAlarmState(
    val objectId: String,
    val active: Boolean,
    val level: Int,
    val elapsedSeconds: Float = 0f,
    val lastCause: String = ""
) {
    init { require(objectId.isNotBlank() && level in 0..3 && elapsedSeconds.isFinite() && elapsedSeconds >= 0f) }
}

@Serializable
data class FieldOperationsSnapshot(
    val alarms: List<FieldAlarmState> = emptyList(),
    val signalContacts: List<FieldSignalContact> = emptyList(),
    val materialStock: Float = 0f
) {
    init { require(alarms.map { it.objectId }.distinct().size == alarms.size && materialStock.isFinite() && materialStock >= 0f) }
}

data class FieldEnemyContact(
    val objectId: String,
    val distance: Float,
    val visualConfidence: Float,
    val thermalConfidence: Float,
    val radarConfidence: Float,
    val detectedBy: Set<String>
)

/** Scene-backed stealth, signal intelligence, alarms and resource-consuming field work. */
class FieldOperationsSystem(initial: FieldOperationsSnapshot = FieldOperationsSnapshot()) {
    private val alarms = linkedMapOf<String, FieldAlarmState>().apply { initial.alarms.forEach { put(it.objectId, it) } }
    private var contacts: List<FieldSignalContact> = initial.signalContacts
    private var materialStock: Float = initial.materialStock

    fun snapshot() = FieldOperationsSnapshot(alarms.values.toList(), contacts, materialStock)

    fun addRepairMaterials(amount: Float): Float {
        require(amount.isFinite() && amount > 0f)
        materialStock += amount
        return materialStock
    }

    fun availableRepairMaterials(): Float = materialStock

    fun setStealth(scene: GameObjectScene, objectId: String, profile: FieldStealthComponent) {
        val actor = scene.find(objectId) ?: error("Scene object not found.")
        actor.fieldStealth = profile
    }

    /** Applies a persistent material blend as well as changing the sensor signature. */
    fun applyVisualCamouflage(scene: GameObjectScene, objectId: String, profile: FieldStealthComponent): FieldStealthComponent {
        val actor = scene.find(objectId) ?: error("Camouflage target not found.")
        require(actor.mesh != null || actor.meshRenderer != null || actor.editableMesh != null) { "Camouflage requires a renderable object." }
        val p = actor.transform.position
        val nearestTerrain = scene.all().filter { it.active && it.type == GameObjectType.TERRAIN && it.material != null }
            .minByOrNull { terrain ->
                val dx = terrain.transform.position.x - p.x
                val dy = terrain.transform.position.y - p.y
                val dz = terrain.transform.position.z - p.z
                dx * dx + dy * dy + dz * dz
            }
        val environmentColor = nearestTerrain?.material?.color ?: profile.camouflageColor
        val effectiveProfile = profile.copy(camouflageColor = environmentColor)
        val base = actor.material ?: MaterialComponent(Float3(0.5f, 0.5f, 0.5f))
        val amount = effectiveProfile.camouflageCoverage
        actor.material = base.copy(color = Float3(
            base.color.x * (1f - amount) + environmentColor.x * amount,
            base.color.y * (1f - amount) + environmentColor.y * amount,
            base.color.z * (1f - amount) + environmentColor.z * amount
        ), roughness = maxOf(base.roughness, 0.92f))
        actor.fieldStealth = effectiveProfile.copy(
            visualSignature = (effectiveProfile.visualSignature * (1f - amount * 0.58f)).coerceIn(0f, 2f)
        )
        scene.all().filter { it.parentId == objectId && (it.mesh != null || it.meshRenderer != null || it.editableMesh != null) }.forEach { child ->
            val material = child.material ?: return@forEach
            child.material = material.copy(color = Float3(
                material.color.x * (1f - amount) + environmentColor.x * amount,
                material.color.y * (1f - amount) + environmentColor.y * amount,
                material.color.z * (1f - amount) + environmentColor.z * amount
            ), roughness = maxOf(material.roughness, 0.92f))
        }
        return actor.fieldStealth!!
    }

    fun setSignal(scene: GameObjectScene, objectId: String, signal: FieldSignalComponent?) {
        val actor = scene.find(objectId) ?: error("Signal source not found.")
        actor.fieldSignal = signal
    }

    fun detectEnemies(
        scene: GameObjectScene,
        teams: TeamSystem,
        observerId: String,
        maximumRange: Float,
        ambientLight: Float = 1f
    ): List<FieldEnemyContact> {
        require(maximumRange.isFinite() && maximumRange in 1f..5000f)
        require(ambientLight.isFinite() && ambientLight in 0f..1f)
        val observer = scene.find(observerId) ?: error("Observer not found.")
        require(observer.active)
        val origin = observer.transform.position
        return scene.all().asSequence()
            .filter { it.active && it.id != observerId && it.character != null && teams.areHostile(observerId, it.id) }
            .mapNotNull { target ->
                val p = target.transform.position
                val dx = p.x - origin.x; val dy = p.y - origin.y; val dz = p.z - origin.z
                val distance = sqrt(dx * dx + dy * dy + dz * dz)
                if (distance > maximumRange || distance <= 0.001f || blocked(scene, origin, p, observerId, target.id)) return@mapNotNull null
                val stealth = target.fieldStealth ?: FieldStealthComponent()
                val posture = target.infantryEquipment?.items?.firstOrNull { it.kind == InfantryEquipmentKind.CAMOUFLAGE }?.visionMultiplier ?: 1f
                val rangeFactor = (1f - distance / maximumRange).coerceIn(0f, 1f)
                val visual = (rangeFactor * ambientLight.coerceAtLeast(0.08f) * stealth.visualSignature / posture.coerceAtLeast(0.5f)).coerceIn(0f, 1f)
                val thermal = (rangeFactor * stealth.thermalSignature).coerceIn(0f, 1f)
                val radar = (rangeFactor * stealth.radarSignature).coerceIn(0f, 1f)
                val methods = buildSet {
                    if (visual >= 0.12f) add("VISUAL")
                    if (thermal >= 0.2f) add("THERMAL")
                    if (radar >= 0.2f) add("RADAR")
                }
                if (methods.isEmpty()) null else FieldEnemyContact(target.id, distance, visual, thermal, radar, methods)
            }.sortedBy { it.distance }.toList()
    }

    fun scanSignals(
        scene: GameObjectScene,
        observerId: String,
        tunedFrequencyMHz: Float,
        bandwidthMHz: Float = 2f,
        maximumRange: Float = 3000f
    ): List<FieldSignalContact> {
        require(tunedFrequencyMHz.isFinite() && tunedFrequencyMHz in 1f..6000f)
        require(bandwidthMHz.isFinite() && bandwidthMHz in 0.01f..100f)
        require(maximumRange.isFinite() && maximumRange in 1f..10000f)
        val observer = scene.find(observerId) ?: error("Receiver not found.")
        val origin = observer.transform.position
        val emitters = scene.all().mapNotNull { emitter ->
            emitter.fieldSignal?.takeIf { it.active && emitter.id != observerId }?.let { emitter to it }
        }
        val jammers = emitters.filter { it.second.kind == FieldSignalKind.JAMMER }
        val found = emitters.asSequence().filter { it.second.kind != FieldSignalKind.JAMMER }.mapNotNull { (emitter, signal) ->
            val delta = signal.frequencyMHz - tunedFrequencyMHz
            val overlap = ((bandwidthMHz + signal.bandwidthMHz) * 0.5f - kotlin.math.abs(delta)).coerceAtLeast(0f)
            if (overlap <= 0f) return@mapNotNull null
            val p = emitter.transform.position
            val dx = p.x - origin.x; val dy = p.y - origin.y; val dz = p.z - origin.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (distance > minOf(maximumRange, signal.effectiveRange) || distance <= 0.001f) return@mapNotNull null
            val obstruction = obstructionCount(scene, origin, p, observerId, emitter.id)
            // Friis free-space path loss: frequency MHz converted to GHz, distance to km.
            val distanceKm = (distance / 1000f).coerceAtLeast(0.001f)
            val frequencyGHz = (signal.frequencyMHz / 1000f).coerceAtLeast(0.001f)
            val pathLossDb = 92.45f + 20f * kotlin.math.log10(distanceKm) + 20f * kotlin.math.log10(frequencyGHz)
            val receivedDbm = 10f * kotlin.math.log10(signal.transmitPower.coerceAtLeast(0.0001f)) + 30f -
                pathLossDb - obstruction * 12f
            val signalMilliwatts = 10f.pow(receivedDbm / 10f)
            val jammerMilliwatts = jammers.sumOf { (jammer, jammerSignal) ->
                val overlapWithSignal = ((signal.bandwidthMHz + jammerSignal.bandwidthMHz) * 0.5f -
                    kotlin.math.abs(signal.frequencyMHz - jammerSignal.frequencyMHz)).coerceAtLeast(0f)
                if (overlapWithSignal <= 0f) return@sumOf 0.0
                val jp = jammer.transform.position
                val jx = jp.x - p.x; val jy = jp.y - p.y; val jz = jp.z - p.z
                val jammerDistance = sqrt(jx*jx + jy*jy + jz*jz)
                if (jammerDistance > jammerSignal.effectiveRange) return@sumOf 0.0
                val jammerDistanceKm = (jammerDistance / 1000f).coerceAtLeast(0.001f)
                val jammerLoss = 92.45f + 20f * kotlin.math.log10(jammerDistanceKm) +
                    20f * kotlin.math.log10((jammerSignal.frequencyMHz / 1000f).coerceAtLeast(0.001f))
                val jammerDbm = 10f * kotlin.math.log10(jammerSignal.transmitPower.coerceAtLeast(0.0001f)) + 30f -
                    jammerLoss - obstructionCount(scene, jp, p, jammer.id, emitter.id) * 12f
                10.0.pow(jammerDbm / 10.0) * (overlapWithSignal / jammerSignal.bandwidthMHz.coerceAtLeast(0.01f))
            }.toFloat()
            val noiseDbm = -174f + 10f * kotlin.math.log10((bandwidthMHz * 1_000_000f).coerceAtLeast(1f)) + 6f
            val noiseMilliwatts = 10f.pow(noiseDbm / 10f)
            val sinr = signalMilliwatts / (noiseMilliwatts + jammerMilliwatts).coerceAtLeast(1e-12f)
            val quality = (sinr / (sinr + 1f)).coerceIn(0f, 1f)
            val strength = ((receivedDbm + 120f) / 120f).coerceIn(0f, 1f)
            if (quality < 0.015f || strength < 0.005f) null else FieldSignalContact(
                emitter.id, emitter.name, signal.kind, signal.frequencyMHz, distance, strength, quality, signal.encrypted
            )
        }.sortedByDescending { it.receivedStrength }.toList()
        contacts = found
        return found
    }

    fun triggerAlarm(scene: GameObjectScene, objectId: String, level: Int, cause: String): FieldAlarmState {
        require(level in 1..3 && cause.isNotBlank())
        val alarm = scene.find(objectId) ?: error("Alarm object not found.")
        require(alarm.light != null || alarm.audioSource != null) { "Alarm needs a Light or Audio Source component." }
        alarm.light?.let { light ->
            val color = when (level) { 1 -> Float3(1f, 0.78f, 0.08f); 2 -> Float3(1f, 0.28f, 0.02f); else -> Float3(1f, 0.02f, 0.02f) }
            alarm.light = light.copy(kind = "POINT", color = color, intensity = 3f + level * 2f, enabled = true)
        }
        alarm.audioSource?.let { alarm.audioSource = it.copy(enabled = true, playOnStart = true) }
        return FieldAlarmState(objectId, true, level, 0f, cause).also { alarms[objectId] = it }
    }

    fun silenceAlarm(scene: GameObjectScene, objectId: String): FieldAlarmState {
        val alarm = scene.find(objectId) ?: error("Alarm object not found.")
        alarm.light?.let { alarm.light = it.copy(enabled = false, intensity = 0f) }
        alarm.audioSource?.let { alarm.audioSource = it.copy(enabled = false, playOnStart = false) }
        return FieldAlarmState(objectId, false, 0, 0f, "SILENCED").also { alarms[objectId] = it }
    }

    fun buildFieldStructure(scene: GameObjectScene, name: String, position: Float3, kind: String, durability: Float = 160f): GameObject {
        require(name.isNotBlank() && kind in setOf("BARRIER", "WATCH_POST", "WORKBENCH", "STORAGE"))
        require(durability.isFinite() && durability > 0f)
        val (type, scale, color) = when (kind) {
            "BARRIER" -> Triple(GameObjectType.CUBE, Float3(2.4f, 1.1f, 0.45f), Float3(0.32f, 0.36f, 0.3f))
            "WATCH_POST" -> Triple(GameObjectType.CUBE, Float3(1.5f, 3.2f, 1.5f), Float3(0.25f, 0.3f, 0.24f))
            "WORKBENCH" -> Triple(GameObjectType.CUBE, Float3(1.8f, 0.9f, 0.8f), Float3(0.42f, 0.28f, 0.16f))
            else -> Triple(GameObjectType.CUBE, Float3(1.4f, 1.2f, 1.2f), Float3(0.3f, 0.34f, 0.38f))
        }
        return scene.create(type, name).also {
            it.transform = ObjectTransform(position = position, scale = scale)
            it.material = MaterialComponent(color, roughness = 0.88f)
            it.collider = ColliderComponent(ColliderShape.BOX, radius = 0.5f, height = scale.y * 2f)
            it.fieldIntegrity = FieldIntegrityComponent(durability)
        }
    }

    fun damageStructure(scene: GameObjectScene, objectId: String, damage: Float): FieldIntegrityComponent {
        require(damage.isFinite() && damage > 0f)
        val target = scene.find(objectId) ?: error("Structure not found.")
        val integrity = target.fieldIntegrity ?: error("Object is not a repairable field structure.")
        return integrity.copy(current = (integrity.current - damage).coerceAtLeast(0f)).also {
            target.fieldIntegrity = it
            if (it.current <= 0f) target.collider = target.collider?.copy(enabled = false)
        }
    }

    fun repairStructure(scene: GameObjectScene, objectId: String, maximumMaterialUnits: Float = 10f, unitsPerHealth: Float = 0.1f): Pair<FieldIntegrityComponent, Float> {
        require(maximumMaterialUnits.isFinite() && maximumMaterialUnits > 0f && unitsPerHealth.isFinite() && unitsPerHealth > 0f)
        val target = scene.find(objectId) ?: error("Structure not found.")
        val integrity = target.fieldIntegrity ?: error("Object is not a repairable field structure.")
        val restored = minOf(integrity.maximum - integrity.current, maximumMaterialUnits / unitsPerHealth, materialStock / unitsPerHealth)
        require(restored > 0f) { "Not enough repair materials or structure is already at full integrity." }
        val used = restored * unitsPerHealth
        val next = integrity.copy(current = integrity.current + restored)
        target.fieldIntegrity = next
        materialStock = (materialStock - used).coerceAtLeast(0f)
        if (next.current > 0f) target.collider = target.collider?.copy(enabled = true)
        return next to used
    }

    private fun blocked(scene: GameObjectScene, a: Float3, b: Float3, firstId: String, secondId: String) =
        obstructionCount(scene, a, b, firstId, secondId) > 0

    private fun obstructionCount(scene: GameObjectScene, a: Float3, b: Float3, firstId: String, secondId: String): Int {
        val dx = b.x-a.x; val dy=b.y-a.y; val dz=b.z-a.z
        val length2=dx*dx+dy*dy+dz*dz
        if (length2 < 0.0001f) return 0
        return scene.all().count { o ->
            if (!o.active || o.id==firstId || o.id==secondId || o.parentId==firstId || o.parentId==secondId) return@count false
            val collider=o.collider?.takeIf { it.enabled && !it.isTrigger } ?: return@count false
            val t=(((o.transform.position.x-a.x)*dx+(o.transform.position.y-a.y)*dy+(o.transform.position.z-a.z)*dz)/length2).coerceIn(0f,1f)
            if (t<=0.02f || t>=0.98f) return@count false
            val px=a.x+dx*t; val py=a.y+dy*t; val pz=a.z+dz*t
            val radius=when(collider.shape) {
                ColliderShape.SPHERE -> collider.radius
                ColliderShape.CAPSULE -> collider.radius+collider.height*0.5f
                ColliderShape.BOX -> sqrt(o.transform.scale.x*o.transform.scale.x+o.transform.scale.y*o.transform.scale.y+o.transform.scale.z*o.transform.scale.z)*0.5f
            }
            val x=o.transform.position.x-px; val y=o.transform.position.y-py; val z=o.transform.position.z-pz
            x*x+y*y+z*z<=radius*radius
        }
    }
}

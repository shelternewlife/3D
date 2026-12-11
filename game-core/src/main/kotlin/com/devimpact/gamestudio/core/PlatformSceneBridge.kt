package com.devimpact.gamestudio.core

/**
 * Converts the editor's versioned scene document into the platform-neutral Scene3D
 * representation consumed by the Android GLES renderer and desktop preview adapters.
 *
 * The current Scene3D bridge transfers primitive and indexed EditableMesh geometry,
 * materials, visibility and flattened world transforms. Custom shaders, lights and
 * cameras remain in the source document and are reported as unsupported.
 */
data class PlatformSceneConversionResult(
    val scene: Scene3D,
    val renderedObjectCount: Int,
    val skippedObjectIds: List<String>,
    val warnings: List<String>
)

object PlatformSceneBridge {
    fun convert(document: GameObjectSceneDocument): PlatformSceneConversionResult {
        // Reuse GameObjectScene's graph validation before converting references.
        val validated = GameObjectScene(document)
        val objects = validated.all().associateBy { it.id }
        val warnings = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val output = Scene3D()
        val assetIds = mutableSetOf<String>()

        fun primitiveFor(obj: GameObject): MeshPrimitive? {
            val type = obj.meshFilter?.primitive ?: obj.mesh?.primitive ?: obj.type
            return when (type) {
                GameObjectType.CUBE -> MeshPrimitive.CUBE
                GameObjectType.SPHERE -> MeshPrimitive.SPHERE
                GameObjectType.PLANE, GameObjectType.TERRAIN -> MeshPrimitive.PLANE
                GameObjectType.CYLINDER -> MeshPrimitive.CYLINDER
                GameObjectType.CAPSULE, GameObjectType.CHARACTER -> MeshPrimitive.CAPSULE
                else -> null
            }
        }

        fun rotate(value: Vec3, degrees: Vec3): Vec3 {
            val x = Math.toRadians(degrees.x.toDouble())
            val y = Math.toRadians(degrees.y.toDouble())
            val z = Math.toRadians(degrees.z.toDouble())
            val cx = kotlin.math.cos(x).toFloat(); val sx = kotlin.math.sin(x).toFloat()
            val cy = kotlin.math.cos(y).toFloat(); val sy = kotlin.math.sin(y).toFloat()
            val cz = kotlin.math.cos(z).toFloat(); val sz = kotlin.math.sin(z).toFloat()
            val afterX = Vec3(value.x, value.y * cx - value.z * sx, value.y * sx + value.z * cx)
            val afterY = Vec3(afterX.x * cy + afterX.z * sy, afterX.y, -afterX.x * sy + afterX.z * cy)
            return Vec3(afterY.x * cz - afterY.y * sz, afterY.x * sz + afterY.y * cz, afterY.z)
        }

        fun isEffectivelyVisible(obj: GameObject, visiting: MutableSet<String> = mutableSetOf()): Boolean {
            require(visiting.add(obj.id)) { "Scene hierarchy cycle detected at ${obj.id}." }
            if (!obj.active || obj.meshRenderer?.enabled == false || obj.meshFilter?.visible == false) return false
            val parent = obj.parentId?.let(objects::get) ?: return true
            return isEffectivelyVisible(parent, visiting)
        }

        fun worldTransform(obj: GameObject, visiting: MutableSet<String> = mutableSetOf()): Transform3D {
            require(visiting.add(obj.id)) { "Scene hierarchy cycle detected at ${obj.id}." }
            val local = obj.transform
            val parent = obj.parentId?.let(objects::get)
            if (parent == null) return Transform3D(
                Vec3(local.position.x, local.position.y, local.position.z),
                Vec3(local.rotationDegrees.x, local.rotationDegrees.y, local.rotationDegrees.z),
                Vec3(local.scale.x, local.scale.y, local.scale.z)
            )
            val parentWorld = worldTransform(parent, visiting)
            val scaled = Vec3(
                local.position.x * parentWorld.scale.x,
                local.position.y * parentWorld.scale.y,
                local.position.z * parentWorld.scale.z
            )
            val translated = parentWorld.position + rotate(scaled, parentWorld.rotationDegrees)
            return Transform3D(
                translated,
                parentWorld.rotationDegrees + Vec3(local.rotationDegrees.x, local.rotationDegrees.y, local.rotationDegrees.z),
                Vec3(parentWorld.scale.x * local.scale.x, parentWorld.scale.y * local.scale.y, parentWorld.scale.z * local.scale.z)
            )
        }

        objects.values.forEach { obj ->
            if (!isEffectivelyVisible(obj)) return@forEach
            val primitive = primitiveFor(obj)
            if (primitive == null) {
                if (obj.type !in setOf(GameObjectType.EMPTY, GameObjectType.EMPTY_PARENT, GameObjectType.CAMERA, GameObjectType.LIGHT, GameObjectType.PARTICLE_SYSTEM)) {
                    skipped += obj.id
                    warnings += "${obj.name}: mesh type ${obj.type} is not supported by the primitive Scene3D bridge."
                }
                return@forEach
            }
            val sourceColor = obj.material?.color ?: obj.mesh?.color ?: Float3(0.42f, 0.62f, 0.88f)
            val color = Vec3(sourceColor.x, sourceColor.y, sourceColor.z)
            val sourceEmissive = obj.material?.emissive ?: Float3()
            val material = Material3D(
                name = obj.name.ifBlank { obj.id },
                baseColor = color,
                metallic = obj.material?.metallic ?: 0f,
                roughness = (obj.material?.roughness ?: 0.65f).coerceIn(0.04f, 1f),
                emissive = Vec3(sourceEmissive.x, sourceEmissive.y, sourceEmissive.z)
            )
            val assetId = "platform-scene-${obj.id}"
            require(assetIds.add(assetId)) { "Duplicate platform scene asset id: $assetId" }
            val editable = obj.editableMesh
            output.registerAsset(
                MeshAsset(
                    id = assetId,
                    primitive = primitive,
                    material = material,
                    customVertices = editable?.vertices.orEmpty().map { Vec3(it.x, it.y, it.z) },
                    customIndices = editable?.indices.orEmpty()
                )
            )
            val transform = worldTransform(obj)
            output.addNode(
                SceneNode(
                    id = "platform-node-${obj.id}",
                    assetId = assetId,
                    transform = transform,
                    visible = true
                )
            )
        }

        if (document.objects.any { it.type == GameObjectType.LIGHT && it.active }) {
            warnings += "Light components are retained in the scene document but are not mapped to Scene3D lighting by this bridge."
        }
        if (document.objects.any { it.type == GameObjectType.CAMERA && it.active }) {
            warnings += "Camera components are retained in the scene document; the Android runner currently uses its own gameplay camera."
        }
        return PlatformSceneConversionResult(output, output.visibleNodes().size, skipped, warnings.distinct())
    }
}

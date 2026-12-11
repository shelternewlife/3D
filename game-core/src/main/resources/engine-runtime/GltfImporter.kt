package com.devimpact.gamestudio.core

import kotlinx.serialization.json.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.*

data class GltfVertex(
    val position: Vec3,
    val normal: Vec3,
    val uv: Pair<Float, Float>,
    val joints: IntArray = intArrayOf(0, 0, 0, 0),
    val weights: FloatArray = floatArrayOf(1f, 0f, 0f, 0f),
    val uvSets: Map<Int, Pair<Float, Float>> = mapOf(0 to uv)
) {
    fun uvSet(index: Int): Pair<Float, Float> = uvSets[index] ?: (0f to 0f)
}

data class GltfTextureBinding(
    val texCoord: Int = 0,
    val offset: Pair<Float, Float> = 0f to 0f,
    val scale: Pair<Float, Float> = 1f to 1f,
    val rotation: Float = 0f,
    val wrapS: Int = 10497,
    val wrapT: Int = 10497,
    val minFilter: Int = 9987,
    val magFilter: Int = 9729
)

data class GltfMaterial(
    val name: String,
    val baseColor: Vec3,
    val alpha: Float = 1f,
    val metallic: Float = 1f,
    val roughness: Float = 1f,
    val emissive: Vec3 = Vec3(),
    val doubleSided: Boolean = false,
    val baseColorImage: ByteArray? = null,
    val metallicRoughnessImage: ByteArray? = null,
    val normalImage: ByteArray? = null,
    val occlusionImage: ByteArray? = null,
    val emissiveImage: ByteArray? = null,
    val normalScale: Float = 1f,
    val occlusionStrength: Float = 1f,
    val emissiveFactor: Vec3 = emissive,
    val baseColorTextureBinding: GltfTextureBinding = GltfTextureBinding(),
    val metallicRoughnessTextureBinding: GltfTextureBinding = GltfTextureBinding(),
    val normalTextureBinding: GltfTextureBinding = GltfTextureBinding(),
    val occlusionTextureBinding: GltfTextureBinding = GltfTextureBinding(),
    val emissiveTextureBinding: GltfTextureBinding = GltfTextureBinding()
)
data class GltfMorphTarget(val name: String, val positionDeltas: FloatArray, val normalDeltas: FloatArray = FloatArray(positionDeltas.size), val tangentDeltas: FloatArray = FloatArray(positionDeltas.size))

data class GltfPrimitive(
    val name: String,
    val vertices: List<GltfVertex>,
    val indices: IntArray,
    val material: GltfMaterial,
    val meshIndex: Int,
    val mode: Int = 4,
    val hasSkinAttributes: Boolean = false,
    /** Authoritative polygon faces retained by procedural/editing meshes; glTF indices remain triangulated. */
    val quadFaces: List<List<Int>> = emptyList(),
    /** Named boundary loops used by facial deformation and topology-aware editing tools. */
    val quadFeatureLoops: Map<String, List<Int>> = emptyMap(),
    val morphTargets: List<GltfMorphTarget> = emptyList()
)
data class GltfNode(
    val name: String,
    val meshIndex: Int?,
    val translation: Vec3,
    val rotation: FloatArray,
    val scale: Vec3,
    val children: List<Int>,
    val matrix: FloatArray? = null,
    val skinIndex: Int? = null,
    val weights: FloatArray? = null
)
data class GltfAnimationChannel(
    val nodeIndex: Int,
    val path: String,
    val interpolation: String,
    val times: FloatArray,
    val values: FloatArray,
    val components: Int
) {
    fun sample(timeSeconds: Float): FloatArray {
        if (times.isEmpty()) return FloatArray(components)
        val stride = components * if (interpolation == "CUBICSPLINE") 3 else 1
        val valueOffset = if (interpolation == "CUBICSPLINE") components else 0
        if (timeSeconds <= times.first()) return values.copyOfRange(valueOffset, valueOffset + components)
        if (timeSeconds >= times.last()) {
            val start = (times.size - 1) * stride + valueOffset
            return values.copyOfRange(start, start + components)
        }
        val next = times.indexOfFirst { it >= timeSeconds }.coerceAtLeast(1)
        val previous = next - 1
        val dt = (times[next] - times[previous]).coerceAtLeast(0.000001f)
        val amount = if (interpolation == "STEP") 0f else ((timeSeconds - times[previous]) / dt).coerceIn(0f, 1f)
        val result = if (interpolation == "CUBICSPLINE") {
            val a = previous * components * 3
            val b = next * components * 3
            val t2 = amount * amount
            val t3 = t2 * amount
            val h00 = 2f * t3 - 3f * t2 + 1f
            val h10 = t3 - 2f * t2 + amount
            val h01 = -2f * t3 + 3f * t2
            val h11 = t3 - t2
            FloatArray(components) { i ->
                h00 * values[a + components + i] +
                    h10 * dt * values[a + 2 * components + i] +
                    h01 * values[b + components + i] +
                    h11 * dt * values[b + i]
            }
        } else {
            val a = values.copyOfRange(previous * components, (previous + 1) * components)
            val b = values.copyOfRange(next * components, (next + 1) * components)
            if (path == "rotation" && components == 4 && interpolation == "LINEAR") slerp(a, b, amount)
            else FloatArray(components) { i -> a[i] + (b[i] - a[i]) * amount }
        }
        if (path == "rotation" && components == 4) {
            val length = kotlin.math.sqrt(result.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(0.000001f)
            for (i in result.indices) result[i] /= length
        }
        return result
    }

    private fun slerp(a: FloatArray, b: FloatArray, amount: Float): FloatArray {
        var dot = 0f
        for (i in 0..3) dot += a[i] * b[i]
        val sign = if (dot < 0f) -1f else 1f
        dot = kotlin.math.abs(dot).coerceIn(-1f, 1f)
        if (dot > 0.9995f) {
            val linear = FloatArray(4) { i -> a[i] + (b[i] * sign - a[i]) * amount }
            val length = sqrt(linear.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(0.000001f)
            return FloatArray(4) { linear[it] / length }
        }
        val theta = acos(dot)
        val denominator = sin(theta).coerceAtLeast(0.000001f)
        val left = sin((1f - amount) * theta) / denominator
        val right = sin(amount * theta) / denominator * sign
        return FloatArray(4) { i -> a[i] * left + b[i] * right }
    }
}
data class GltfAnimation(val name: String, val durationSeconds: Float, val channels: List<GltfAnimationChannel>)
data class GltfSkin(val name: String, val joints: IntArray, val inverseBindMatrices: List<FloatArray>, val skeleton: Int? = null)

data class GltfModel(
    val assetVersion: String,
    val primitives: List<GltfPrimitive>,
    val nodes: List<GltfNode>,
    val sceneRoots: List<Int>,
    val warnings: List<String>,
    val animations: List<GltfAnimation> = emptyList(),
    val skins: List<GltfSkin> = emptyList(),
    val meshDefaultWeights: List<FloatArray> = emptyList()
) {
    val vertexCount: Int get() = primitives.sumOf { it.vertices.size }
    val triangleCount: Int get() = primitives.sumOf { it.indices.size / 3 }
}

/**
 * glTF 2.0 importer for JSON .gltf and binary .glb.
 * The resolver receives a URI exactly as stored in the glTF document and returns its bytes.
 * Data URIs and the GLB BIN chunk are handled internally.
 */
object GltfImporter {
    private const val GLB_MAGIC = 0x46546C67
    private const val JSON_CHUNK = 0x4E4F534A
    private const val BIN_CHUNK = 0x004E4942

    fun load(bytes: ByteArray, resourceResolver: (String) -> ByteArray? = { null }): GltfModel {
        require(bytes.isNotEmpty()) { "glTF input is empty." }
        val parsed = parseContainer(bytes)
        val root = Json.parseToJsonElement(parsed.first).jsonObject
        val asset = root["asset"]?.jsonObject ?: error("glTF asset object is missing.")
        val version = asset.string("version") ?: error("glTF asset.version is missing.")
        require(version.startsWith("2.")) { "Only glTF 2.x is supported; found " + version }
        val warnings = mutableListOf<String>()
        val buffers = root.array("buffers").mapIndexed { index, element ->
            val obj = element.jsonObject
            val uri = obj.string("uri")
            val data = when {
                uri == null && index == 0 && parsed.second != null -> parsed.second!!
                uri == null -> error("Buffer " + index + " has no URI and no GLB BIN chunk.")
                uri.startsWith("data:") -> decodeDataUri(uri)
                else -> resourceResolver(uri) ?: error("External glTF buffer could not be resolved: " + uri)
            }
            val expected = obj.int("byteLength") ?: error("Buffer byteLength is missing.")
            require(data.size >= expected) { "Buffer " + index + " is shorter than byteLength." }
            data
        }
        val views = root.array("bufferViews").map { it.jsonObject }
        val accessors = root.array("accessors").map { it.jsonObject }
        val images = root.array("images").mapIndexed { index, element ->
            val obj = element.jsonObject
            val uri = obj.string("uri")
            when {
                uri != null && uri.startsWith("data:") -> decodeDataUri(uri)
                uri != null -> resourceResolver(uri).also { if (it == null) warnings += "Image " + index + " not loaded: " + uri }
                obj.int("bufferView") != null -> {
                    val view = views[obj.int("bufferView")!!]
                    val buffer = buffers[view.int("buffer")!!]
                    val start = view.int("byteOffset") ?: 0
                    val length = view.int("byteLength")!!
                    buffer.copyOfRange(start, start + length)
                }
                else -> null
            }
        }
        val textures = root.array("textures")
        val samplers = root.array("samplers")
        fun textureBinding(info: JsonObject?): GltfTextureBinding {
            if (info == null) return GltfTextureBinding()
            val textureIndex = info.int("index") ?: return GltfTextureBinding()
            val texture = textures.getOrNull(textureIndex)?.jsonObject ?: error("Material references an invalid texture index.")
            val sampler = texture.int("sampler")?.let { samplers.getOrNull(it)?.jsonObject }
            val transform = info["extensions"]?.jsonObject?.get("KHR_texture_transform")?.jsonObject
            val offset = transform?.array("offset")?.floatsOr(listOf(0f, 0f)) ?: listOf(0f, 0f)
            val scale = transform?.array("scale")?.floatsOr(listOf(1f, 1f)) ?: listOf(1f, 1f)
            require(offset.size == 2 && scale.size == 2) { "KHR_texture_transform offset and scale must be VEC2." }
            val texCoord = transform?.int("texCoord") ?: info.int("texCoord") ?: 0
            val wrapS = sampler?.int("wrapS") ?: 10497
            val wrapT = sampler?.int("wrapT") ?: 10497
            val minFilter = sampler?.int("minFilter") ?: 9987
            val magFilter = sampler?.int("magFilter") ?: 9729
            require(texCoord in 0..7) { "Texture texCoord $texCoord is not supported; TEXCOORD_0 through TEXCOORD_7 are supported." }
            require(wrapS in setOf(33071, 33648, 10497) && wrapT in setOf(33071, 33648, 10497)) {
                "glTF sampler wrap mode is invalid."
            }
            require(minFilter in setOf(9728, 9729, 9984, 9985, 9986, 9987) && magFilter in setOf(9728, 9729)) {
                "glTF sampler filter is invalid."
            }
            return GltfTextureBinding(
                texCoord, offset[0] to offset[1], scale[0] to scale[1],
                transform?.float("rotation") ?: 0f,
                wrapS, wrapT, minFilter, magFilter
            )
        }
        fun imageForTexture(info: JsonObject?): ByteArray? {
            val textureIndex = info?.int("index") ?: return null
            val texture = textures.getOrNull(textureIndex)?.jsonObject ?: error("Material references an invalid texture index.")
            val sourceIndex = texture["extensions"]?.jsonObject?.get("KHR_texture_basisu")?.jsonObject?.int("source")
                ?: texture.int("source")
                ?: error("Texture has neither a KHR_texture_basisu nor a core image source.")
            return images.getOrNull(sourceIndex) ?: run {
                warnings += "Texture image " + sourceIndex + " is unavailable."
                null
            }
        }
        val materials = root.array("materials").mapIndexed { index, element ->
            val obj = element.jsonObject
            val pbr = obj["pbrMetallicRoughness"]?.jsonObject
            val color = pbr?.array("baseColorFactor")?.floatsOr(listOf(1f, 1f, 1f, 1f)) ?: listOf(1f, 1f, 1f, 1f)
            val emissive = obj.array("emissiveFactor").floatsOr(listOf(0f, 0f, 0f))
            require(color.size == 4) { "Material baseColorFactor must contain four components." }
            require(emissive.size == 3) { "Material emissiveFactor must contain three components." }
            val normalInfo = obj["normalTexture"]?.jsonObject
            val occlusionInfo = obj["occlusionTexture"]?.jsonObject
            GltfMaterial(
                obj.string("name") ?: "material-" + index,
                Vec3(color[0], color[1], color[2]),
                color.getOrElse(3) { 1f },
                pbr?.float("metallicFactor") ?: 1f,
                pbr?.float("roughnessFactor") ?: 1f,
                Vec3(emissive[0], emissive[1], emissive[2]),
                obj.bool("doubleSided") ?: false,
                imageForTexture(pbr?.get("baseColorTexture")?.jsonObject),
                imageForTexture(pbr?.get("metallicRoughnessTexture")?.jsonObject),
                imageForTexture(normalInfo),
                imageForTexture(occlusionInfo),
                imageForTexture(obj["emissiveTexture"]?.jsonObject),
                normalInfo?.float("scale") ?: 1f,
                occlusionInfo?.float("strength") ?: 1f,
                Vec3(emissive[0], emissive[1], emissive[2]),
                textureBinding(pbr?.get("baseColorTexture")?.jsonObject),
                textureBinding(pbr?.get("metallicRoughnessTexture")?.jsonObject),
                textureBinding(normalInfo),
                textureBinding(occlusionInfo),
                textureBinding(obj["emissiveTexture"]?.jsonObject)
            )
        }
        val defaultMaterial = GltfMaterial("default", Vec3(1f, 1f, 1f))
        val meshes = root.array("meshes")
        val primitives = mutableListOf<GltfPrimitive>()
        meshes.forEachIndexed { meshIndex, meshElement ->
            val mesh = meshElement.jsonObject
            mesh.array("primitives").forEachIndexed { primitiveIndex, primitiveElement ->
                val primitive = primitiveElement.jsonObject
                val mode = primitive.int("mode") ?: 4
                require(mode == 4) { "Mesh " + meshIndex + " primitive " + primitiveIndex + " uses unsupported mode " + mode + "; triangle lists are required." }
                val attributes = primitive["attributes"]?.jsonObject ?: error("Primitive attributes are missing.")
                require(attributes.int("JOINTS_1") == null && attributes.int("WEIGHTS_1") == null) {
                    "JOINTS_1/WEIGHTS_1 eight-influence skinning is not supported yet; provide JOINTS_0/WEIGHTS_0 only."
                }
                val positionAccessor = attributes.int("POSITION") ?: error("Primitive has no POSITION attribute.")
                val positions = readFloats(positionAccessor, accessors, views, buffers)
                val normals = attributes.int("NORMAL")?.let { readFloats(it, accessors, views, buffers) }
                val uvSets = (0..7).mapNotNull { set ->
                    attributes.int("TEXCOORD_$set")?.let { set to readFloats(it, accessors, views, buffers) }
                }.toMap()
                val jointAccessor = attributes.int("JOINTS_0")
                val weightAccessor = attributes.int("WEIGHTS_0")
                jointAccessor?.let { accessorIndex ->
                    val accessor = accessors.getOrNull(accessorIndex) ?: error("Invalid JOINTS_0 accessor.")
                    val type = accessor.int("componentType")
                    require(accessor.string("type") == "VEC4" && (type == 5121 || type == 5123) && accessor.bool("normalized") != true) {
                        "JOINTS_0 must be an unnormalized UNSIGNED_BYTE or UNSIGNED_SHORT VEC4."
                    }
                }
                weightAccessor?.let { accessorIndex ->
                    val accessor = accessors.getOrNull(accessorIndex) ?: error("Invalid WEIGHTS_0 accessor.")
                    val type = accessor.int("componentType")
                    require(accessor.string("type") == "VEC4" &&
                        (type == 5126 && accessor.bool("normalized") != true ||
                         (type == 5121 || type == 5123) && accessor.bool("normalized") == true)) {
                        "WEIGHTS_0 must be FLOAT VEC4 or normalized UNSIGNED_BYTE/UNSIGNED_SHORT VEC4."
                    }
                }
                val jointData = jointAccessor?.let { readFloats(it, accessors, views, buffers) }
                val weightData = weightAccessor?.let { readFloats(it, accessors, views, buffers) }
                require((jointData == null) == (weightData == null)) { "JOINTS_0 and WEIGHTS_0 must be supplied together." }
                val count = positions.size / 3
                require(normals == null || normals.size == count * 3) { "NORMAL accessor count does not match POSITION." }
                require(uvSets.values.all { it.size == count * 2 }) { "A TEXCOORD accessor count does not match POSITION." }
                require(jointData == null || jointData.size == count * 4) { "JOINTS_0 accessor count does not match POSITION." }
                require(weightData == null || weightData.size == count * 4) { "WEIGHTS_0 accessor count does not match POSITION." }
                val vertices = (0 until count).map { i ->
                    val p = Vec3(positions[i * 3], positions[i * 3 + 1], positions[i * 3 + 2])
                    val n = if (normals != null) Vec3(normals[i * 3], normals[i * 3 + 1], normals[i * 3 + 2]) else Vec3(0f, 1f, 0f)
                    val uvMap = uvSets.mapValues { (_, values) -> values[i * 2] to (1f - values[i * 2 + 1]) }
                    val uv = uvMap[0] ?: (0f to 0f)
                    val joints = jointData?.let { values -> IntArray(4) { k -> values[i * 4 + k].also { require(it >= 0f && it % 1f == 0f) { "JOINTS_0 values must be non-negative integers." } }.toInt() } } ?: intArrayOf(0, 0, 0, 0)
                    val rawWeights = weightData?.let { values -> FloatArray(4) { k -> values[i * 4 + k].coerceAtLeast(0f) } } ?: floatArrayOf(1f, 0f, 0f, 0f)
                    val weightSum = rawWeights.sum()
                    val normalizedWeights = if (weightSum > 0.000001f) FloatArray(4) { k -> rawWeights[k] / weightSum } else floatArrayOf(1f, 0f, 0f, 0f)
                    GltfVertex(p, n, uv, joints, normalizedWeights, uvMap)
                }
                val targetNames = mesh["extras"]?.jsonObject?.get("targetNames")?.jsonArray?.map { it.jsonPrimitive.contentOrNull ?: "" }.orEmpty()
                val morphTargets = primitive.array("targets").mapIndexed { targetIndex, targetElement ->
                    val target = targetElement.jsonObject
                    fun delta(attribute: String): FloatArray {
                        val accessorIndex = target.int(attribute) ?: return FloatArray(count * 3)
                        val accessor = accessors.getOrNull(accessorIndex) ?: error("Morph target $targetIndex has an invalid $attribute accessor.")
                        require(accessor.string("type") == "VEC3" && accessor.int("componentType") == 5126 && accessor.bool("normalized") != true) {
                            "Morph target $attribute must use a FLOAT VEC3 accessor."
                        }
                        return readFloats(accessorIndex, accessors, views, buffers).also {
                            require(it.size == count * 3) { "Morph target $attribute count does not match POSITION." }
                            require(it.all(Float::isFinite)) { "Morph target $attribute contains non-finite values." }
                        }
                    }
                    GltfMorphTarget(targetNames.getOrNull(targetIndex)?.takeIf { it.isNotBlank() } ?: "target-$targetIndex",
                        delta("POSITION"), delta("NORMAL"), delta("TANGENT"))
                }
                val indexAccessor = primitive.int("indices")
                val indices = if (indexAccessor != null) readIndices(indexAccessor, accessors, views, buffers) else IntArray(count) { it }
                require(indices.all { it in vertices.indices }) { "Primitive index references a vertex outside POSITION." }
                val materialIndex = primitive.int("material")
                primitives += GltfPrimitive(
                    (mesh.string("name") ?: "mesh-" + meshIndex) + "-" + primitiveIndex,
                    vertices, indices, materialIndex?.let { materials.getOrNull(it) } ?: defaultMaterial, meshIndex,
                    hasSkinAttributes = jointData != null,
                    morphTargets = morphTargets
                )
            }
        }
        val nodes = root.array("nodes").mapIndexed { index, element ->
            val obj = element.jsonObject
            val matrix = obj.array("matrix").floats().takeIf { it.isNotEmpty() }
            require(matrix == null || matrix.size == 16) { "Node " + index + " matrix must contain 16 values." }
            val t = obj.array("translation").floatsOr(listOf(0f, 0f, 0f))
            val r = obj.array("rotation").floatsOr(listOf(0f, 0f, 0f, 1f))
            val s = obj.array("scale").floatsOr(listOf(1f, 1f, 1f))
            require(t.size == 3 && r.size == 4 && s.size == 3) { "Node " + index + " has an invalid TRS transform." }
            GltfNode(obj.string("name") ?: "node-" + index, obj.int("mesh"),
                Vec3(t[0], t[1], t[2]), r.toFloatArray(), Vec3(s[0], s[1], s[2]),
                obj.array("children").map { it.jsonPrimitive.int }, matrix?.toFloatArray(), obj.int("skin"),
                obj.array("weights").floats().takeIf { it.isNotEmpty() }?.toFloatArray())
        }
        nodes.forEachIndexed { index, node ->
            require(node.meshIndex == null || node.meshIndex in meshes.indices) { "Node " + index + " references an invalid mesh." }
            require(node.children.all { it in nodes.indices && it != index }) { "Node " + index + " references an invalid child." }
        }
        val sceneIndex = root.int("scene") ?: 0
        val sceneRoots = root.array("scenes").getOrNull(sceneIndex)?.jsonObject?.array("nodes")?.map { it.jsonPrimitive.int }
            ?: nodes.indices.filter { candidate -> nodes.none { candidate in it.children } }
        require(sceneRoots.all { it in nodes.indices }) { "Scene references an invalid root node." }
        val meshDefaultWeights = meshes.mapIndexed { meshIndex, meshElement ->
            val mesh = meshElement.jsonObject
            val targetCount = mesh.array("primitives").firstOrNull()?.jsonObject?.array("targets")?.size ?: 0
            val defaults = mesh.array("weights").floats().toFloatArray()
            require(defaults.isEmpty() || defaults.size == targetCount) { "Mesh $meshIndex default weights count must match its morph target count." }
            mesh.array("primitives").forEachIndexed { primitiveIndex, primitive ->
                require(primitive.jsonObject.array("targets").size == targetCount) {
                    "Mesh $meshIndex primitives must expose the same morph target count (primitive $primitiveIndex differs)."
                }
            }
            defaults
        }
        val animations = root.array("animations").mapIndexed { animationIndex, animationElement ->
            val animation = animationElement.jsonObject
            val samplers = animation.array("samplers")
            val channels = animation.array("channels").map { channelElement ->
                val channel = channelElement.jsonObject
                val sampler = samplers[channel.int("sampler") ?: error("Animation sampler index is missing.")].jsonObject
                val target = channel["target"]?.jsonObject ?: error("Animation target is missing.")
                val nodeIndex = target.int("node") ?: error("Animation target node is missing.")
                require(nodeIndex in nodes.indices) { "Animation references an invalid node." }
                val path = target.string("path") ?: error("Animation target path is missing.")
                require(path == "translation" || path == "rotation" || path == "scale" || path == "weights") { "Unsupported animation target path: " + path }
                val interpolation = sampler.string("interpolation") ?: "LINEAR"
                require(interpolation == "LINEAR" || interpolation == "STEP" || interpolation == "CUBICSPLINE") { "Unsupported animation interpolation: " + interpolation }
                val input = readFloats(sampler.int("input") ?: error("Animation input accessor is missing."), accessors, views, buffers)
                val output = readFloats(sampler.int("output") ?: error("Animation output accessor is missing."), accessors, views, buffers)
                val components = when (path) {
                    "rotation" -> 4
                    "weights" -> {
                        val meshIndex = nodes[nodeIndex].meshIndex
                        val mesh = meshIndex?.let { root.array("meshes").getOrNull(it)?.jsonObject }
                        mesh?.array("primitives")?.firstOrNull()?.jsonObject?.array("targets")?.size ?: 0
                    }
                    else -> 3
                }
                val multiplier = if (interpolation == "CUBICSPLINE") 3 else 1
                require(input.isNotEmpty() && (1 until input.size).all { input[it] > input[it - 1] }) { "Animation input key times must be strictly increasing." }
                require(input.isNotEmpty() && output.size == input.size * components * multiplier) { "Animation input/output accessor counts do not match." }
                GltfAnimationChannel(nodeIndex, path, interpolation, input, output, components)
            }
            GltfAnimation(animation.string("name") ?: "animation-" + animationIndex,
                channels.flatMap { it.times.toList() }.maxOrNull() ?: 0f, channels)
        }
        val skins = root.array("skins").mapIndexed { skinIndex, element ->
            val skin = element.jsonObject
            val joints = skin.array("joints").map { it.jsonPrimitive.int }.toIntArray()
            require(joints.isNotEmpty() && joints.distinct().size == joints.size && joints.all { it in nodes.indices }) {
                "Skin " + skinIndex + " contains an invalid, duplicate or empty joint list."
            }
            val skeleton = skin.int("skeleton")
            require(skeleton == null || skeleton in nodes.indices) { "Skin " + skinIndex + " references an invalid skeleton node." }
            val inverseAccessor = skin.int("inverseBindMatrices")
            val inverse = if (inverseAccessor == null) List(joints.size) { identityMatrix() } else {
                val accessor = accessors.getOrNull(inverseAccessor) ?: error("Invalid inverseBindMatrices accessor.")
                require(accessor.string("type") == "MAT4" && accessor.int("componentType") == 5126 && accessor.bool("normalized") != true) {
                    "inverseBindMatrices must use a FLOAT MAT4 accessor."
                }
                val values = readFloats(inverseAccessor, accessors, views, buffers)
                require(values.size == joints.size * 16) { "Skin inverseBindMatrices count must equal joint count." }
                List(joints.size) { i -> values.copyOfRange(i * 16, (i + 1) * 16) }
            }
            GltfSkin(skin.string("name") ?: "skin-" + skinIndex, joints, inverse, skeleton)
        }
        nodes.forEachIndexed { index, node ->
            require(node.skinIndex == null || node.skinIndex in skins.indices) { "Node " + index + " references an invalid skin." }
            require(node.skinIndex == null || node.meshIndex != null) { "Node " + index + " has a skin but no mesh." }
            if (node.skinIndex != null && node.meshIndex != null) {
                val jointCount = skins[node.skinIndex].joints.size
                primitives.filter { it.meshIndex == node.meshIndex }.forEach { primitive ->
                    require(primitive.hasSkinAttributes) { "Skinned node " + index + " references a primitive without JOINTS_0/WEIGHTS_0." }
                    primitive.vertices.forEach { vertex ->
                        require(vertex.joints.all { joint -> joint in 0 until jointCount }) {
                            "Mesh " + node.meshIndex + " contains a JOINTS_0 index outside skin " + node.skinIndex + "."
                        }
                    }
                }
            }
        }
        primitives.forEach { primitive ->
            require(primitive.vertices.none { it.weights.any { weight -> !weight.isFinite() } }) { "Skin weights must be finite." }
            if (primitive.hasSkinAttributes) {
                require(nodes.any { it.meshIndex == primitive.meshIndex && it.skinIndex != null }) {
                    "Skinned mesh " + primitive.meshIndex + " must be attached to a node with a skin."
                }
            }
        }
        nodes.forEachIndexed { nodeIndex, node ->
            val targetCount = node.meshIndex?.let { meshes[it].jsonObject.array("primitives").firstOrNull()?.jsonObject?.array("targets")?.size ?: 0 } ?: 0
            require(node.weights == null || node.weights.size == targetCount) { "Node $nodeIndex weights count must match its mesh morph target count." }
        }
        animations.forEach { animation ->
            animation.channels.filter { it.path == "weights" }.forEach { channel ->
                val node = nodes[channel.nodeIndex]
                val targetCount = node.meshIndex?.let { meshes[it].jsonObject.array("primitives").firstOrNull()?.jsonObject?.array("targets")?.size ?: 0 } ?: 0
                require(targetCount > 0 && channel.components == targetCount) { "Morph-weight animation channel must target a mesh with matching morph targets." }
            }
        }
        return GltfModel(version, primitives, nodes, sceneRoots, warnings, animations, skins, meshDefaultWeights)
    }

    private fun identityMatrix() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    private fun parseContainer(bytes: ByteArray): Pair<String, ByteArray?> {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size >= 12 && buffer.getInt(0) == GLB_MAGIC) {
            require(buffer.getInt(4) == 2) { "Only GLB version 2 is supported." }
            require(buffer.getInt(8) == bytes.size) { "GLB declared length does not match file length." }
            var offset = 12
            var json: String? = null
            var bin: ByteArray? = null
            while (offset + 8 <= bytes.size) {
                val length = buffer.getInt(offset)
                val type = buffer.getInt(offset + 4)
                offset += 8
                require(length >= 0 && offset + length <= bytes.size) { "GLB chunk exceeds file bounds." }
                val chunk = bytes.copyOfRange(offset, offset + length)
                when (type) {
                    JSON_CHUNK -> if (json == null) json = chunk.toString(Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r', '\t')
                    BIN_CHUNK -> if (bin == null) bin = chunk
                }
                offset += length
            }
            return (json ?: error("GLB JSON chunk is missing.")) to bin
        }
        return bytes.toString(Charsets.UTF_8) to null
    }

    private fun decodeDataUri(uri: String): ByteArray {
        val comma = uri.indexOf(',')
        require(comma > 0) { "Malformed data URI." }
        val metadata = uri.substring(0, comma)
        val payload = uri.substring(comma + 1)
        return if (metadata.endsWith(";base64")) Base64.getDecoder().decode(payload)
        else java.net.URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
    }

    private fun readFloats(index: Int, accessors: List<JsonObject>, views: List<JsonObject>, buffers: List<ByteArray>): FloatArray {
        val accessor = accessors.getOrNull(index) ?: error("Invalid accessor index " + index)
        require(accessor["sparse"] == null) { "Sparse glTF accessors are not supported yet." }
        val componentType = accessor.int("componentType")!!
        val components = typeComponents(accessor.string("type")!!)
        require(componentType in setOf(5120, 5121, 5122, 5123, 5125, 5126)) { "Unsupported accessor componentType." }
        val count = accessor.int("count")!!
        val viewIndex = accessor.int("bufferView")
        val result = FloatArray(count * components)
        if (viewIndex == null) return result
        val view = views.getOrNull(viewIndex) ?: error("Invalid bufferView index.")
        val buffer = buffers[view.int("buffer")!!]
        val componentBytes = componentSize(componentType)
        val elementBytes = componentBytes * components
        val stride = view.int("byteStride") ?: elementBytes
        require(stride >= elementBytes) { "Accessor byteStride is smaller than its element." }
        val start = (view.int("byteOffset") ?: 0) + (accessor.int("byteOffset") ?: 0)
        val data = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
        for (row in 0 until count) for (column in 0 until components) {
            val offset = start + row * stride + column * componentBytes
            require(offset >= 0 && offset + componentBytes <= buffer.size) { "Accessor reads outside its buffer." }
            result[row * components + column] = readComponent(data, offset, componentType, accessor.bool("normalized") ?: false)
        }
        return result
    }

    private fun readIndices(index: Int, accessors: List<JsonObject>, views: List<JsonObject>, buffers: List<ByteArray>): IntArray {
        val accessor = accessors.getOrNull(index) ?: error("Invalid index accessor.")
        require(accessor.string("type") == "SCALAR" && accessor["sparse"] == null) { "Indices must use a non-sparse SCALAR accessor." }
        val type = accessor.int("componentType")!!
        require(type == 5121 || type == 5123 || type == 5125) { "Indices must be unsigned byte, short or int." }
        val count = accessor.int("count")!!
        val view = views[accessor.int("bufferView")!!]
        val buffer = buffers[view.int("buffer")!!]
        val size = componentSize(type)
        val stride = view.int("byteStride") ?: size
        val start = (view.int("byteOffset") ?: 0) + (accessor.int("byteOffset") ?: 0)
        val data = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(count) { i ->
            val offset = start + i * stride
            require(offset >= 0 && offset + size <= buffer.size) { "Index accessor reads outside its buffer." }
            when (type) {
                5121 -> data.get(offset).toInt() and 255
                5123 -> data.getShort(offset).toInt() and 65535
                else -> data.getInt(offset).also { require(it >= 0) { "Index exceeds supported signed integer range." } }
            }
        }
    }

    private fun readComponent(data: ByteBuffer, offset: Int, type: Int, normalized: Boolean): Float = when (type) {
        5120 -> data.get(offset).toFloat().let { if (normalized) (it / 127f).coerceAtLeast(-1f) else it }
        5121 -> (data.get(offset).toInt() and 255).toFloat().let { if (normalized) it / 255f else it }
        5122 -> data.getShort(offset).toFloat().let { if (normalized) (it / 32767f).coerceAtLeast(-1f) else it }
        5123 -> (data.getShort(offset).toInt() and 65535).toFloat().let { if (normalized) it / 65535f else it }
        5125 -> (data.getInt(offset).toLong() and 0xffffffffL).toFloat()
        5126 -> data.getFloat(offset)
        else -> error("Unsupported accessor component type.")
    }

    private fun typeComponents(type: String) = when (type) {
        "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4
        "MAT2" -> 4; "MAT3" -> 9; "MAT4" -> 16
        else -> error("Unsupported accessor type: " + type)
    }
    private fun componentSize(type: Int) = when (type) {
        5120, 5121 -> 1; 5122, 5123 -> 2; 5125, 5126 -> 4
        else -> error("Unsupported component type: " + type)
    }
    private fun JsonObject.string(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.int(key: String) = this[key]?.jsonPrimitive?.intOrNull
    private fun JsonObject.float(key: String) = this[key]?.jsonPrimitive?.floatOrNull
    private fun JsonObject.bool(key: String) = this[key]?.jsonPrimitive?.booleanOrNull
    private fun JsonObject.array(key: String) = this[key]?.jsonArray ?: JsonArray(emptyList())
    private fun JsonArray.floats() = map { it.jsonPrimitive.float }
    private fun JsonArray.floatsOr(default: List<Float>) = if (isEmpty()) default else floats()
}
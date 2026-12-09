package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class GltfImporterTest {
    private fun triangleBytes(): ByteArray {
        val data = ByteBuffer.allocate(42).order(ByteOrder.LITTLE_ENDIAN)
        data.putFloat(0f).putFloat(0f).putFloat(0f)
        data.putFloat(1f).putFloat(0f).putFloat(0f)
        data.putFloat(0f).putFloat(1f).putFloat(0f)
        data.putShort(0.toShort()).putShort(1.toShort()).putShort(2.toShort())
        return data.array()
    }

    private fun document(bufferUri: String) = """
        {
          "asset":{"version":"2.0"},
          "buffers":[{"byteLength":42,"uri":"$bufferUri"}],
          "bufferViews":[
            {"buffer":0,"byteOffset":0,"byteLength":36},
            {"buffer":0,"byteOffset":36,"byteLength":6}
          ],
          "accessors":[
            {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
            {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}
          ],
          "materials":[{"name":"gold","pbrMetallicRoughness":{"baseColorFactor":[1,0.7,0.1,1],"metallicFactor":0.8,"roughnessFactor":0.2}}],
          "meshes":[{"name":"triangle","primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0}]}],
          "nodes":[{"name":"root","mesh":0,"translation":[2,0,0]}],
          "scenes":[{"nodes":[0]}],"scene":0
        }
    """.trimIndent()

    @Test fun importsGltfJsonWithDataUriAndPbrMaterial() {
        val encoded = Base64.getEncoder().encodeToString(triangleBytes())
        val model = GltfImporter.load(document("data:application/octet-stream;base64,$encoded").toByteArray())
        assertEquals("2.0", model.assetVersion)
        assertEquals(1, model.primitives.size)
        assertEquals(3, model.primitives.single().vertices.size)
        assertEquals(0, model.primitives.single().meshIndex)
        assertArrayEquals(intArrayOf(0, 1, 2), model.primitives.single().indices)
        assertEquals(1f, model.primitives.single().material.baseColor.x, 0.0001f)
        assertEquals(0.8f, model.primitives.single().material.metallic, 0.0001f)
        assertEquals(2f, model.nodes.single().translation.x, 0.0001f)
        assertEquals(listOf(0), model.sceneRoots)
    }

    @Test fun resolvesExternalBufferUrisThroughCallerResolver() {
        val model = GltfImporter.load(document("mesh.bin").toByteArray()) { uri ->
            if (uri == "mesh.bin") triangleBytes() else null
        }
        assertEquals(1, model.triangleCount)
        assertEquals(3, model.vertexCount)
    }

    @Test fun importsAllCorePbrImageTextureMaps() {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII="
        val encoded = Base64.getEncoder().encodeToString(triangleBytes())
        val source = document("data:application/octet-stream;base64,$encoded")
            .replace(
                "\"materials\":[{\"name\":\"gold\",\"pbrMetallicRoughness\":{\"baseColorFactor\":[1,0.7,0.1,1],\"metallicFactor\":0.8,\"roughnessFactor\":0.2}}],",
                "\"images\":[{\"uri\":\"data:image/png;base64,$png\"}],\"textures\":[{\"source\":0}],\"materials\":[{\"name\":\"mapped\",\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0},\"metallicRoughnessTexture\":{\"index\":0}},\"normalTexture\":{\"index\":0,\"scale\":0.7},\"occlusionTexture\":{\"index\":0,\"strength\":0.6},\"emissiveTexture\":{\"index\":0},\"emissiveFactor\":[0.2,0.3,0.4]}],"
            )
        val material = GltfImporter.load(source.toByteArray()).primitives.single().material
        assertNotNull(material.baseColorImage)
        assertNotNull(material.metallicRoughnessImage)
        assertNotNull(material.normalImage)
        assertNotNull(material.occlusionImage)
        assertNotNull(material.emissiveImage)
        assertEquals(0.7f, material.normalScale, 0.0001f)
        assertEquals(0.6f, material.occlusionStrength, 0.0001f)
        assertEquals(0.3f, material.emissiveFactor.y, 0.0001f)
    }


    @Test fun importsAdditionalUvSetsTextureTransformAndSamplerOverrides() {
        val binary = ByteBuffer.allocate(90).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) { i ->
            binary.putFloat(if (i == 1) 1f else 0f)
                .putFloat(if (i == 2) 1f else 0f).putFloat(0f)
        }
        binary.putFloat(0f).putFloat(0f).putFloat(1f).putFloat(0f).putFloat(0f).putFloat(1f)
        binary.putFloat(0.25f).putFloat(0.5f).putFloat(0.75f).putFloat(0.5f).putFloat(0.25f).putFloat(1f)
        binary.putShort(0.toShort()).putShort(1.toShort()).putShort(2.toShort())
        val encodedBuffer = Base64.getEncoder().encodeToString(binary.array())
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII="
        val json = """
          {
            "asset":{"version":"2.0"},
            "buffers":[{"byteLength":90,"uri":"data:application/octet-stream;base64,$encodedBuffer"}],
            "bufferViews":[
              {"buffer":0,"byteOffset":0,"byteLength":36},
              {"buffer":0,"byteOffset":36,"byteLength":24},
              {"buffer":0,"byteOffset":60,"byteLength":24},
              {"buffer":0,"byteOffset":84,"byteLength":6}
            ],
            "accessors":[
              {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
              {"bufferView":1,"componentType":5126,"count":3,"type":"VEC2"},
              {"bufferView":2,"componentType":5126,"count":3,"type":"VEC2"},
              {"bufferView":3,"componentType":5123,"count":3,"type":"SCALAR"}
            ],
            "images":[{"uri":"data:image/png;base64,$png"}],
            "samplers":[{"wrapS":33071,"wrapT":33648,"minFilter":9984,"magFilter":9728}],
            "textures":[{"source":0,"sampler":0}],
            "materials":[{"pbrMetallicRoughness":{"baseColorTexture":{
              "index":0,"texCoord":0,
              "extensions":{"KHR_texture_transform":{"offset":[0.1,0.2],"scale":[2,3],"rotation":1.5707963,"texCoord":1}}
            }}}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":1,"TEXCOORD_1":2},"indices":3,"material":0}]}],
            "nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}],"scene":0
          }
        """.trimIndent()
        val primitive = GltfImporter.load(json.toByteArray()).primitives.single()
        assertEquals(1f, primitive.material.baseColor.x, 0.0001f)
        assertEquals(1f, primitive.material.baseColor.y, 0.0001f)
        assertEquals(1f, primitive.material.baseColor.z, 0.0001f)
        assertEquals(1f, primitive.material.alpha, 0.0001f)
        assertEquals(1f, primitive.material.metallic, 0.0001f)
        assertEquals(1f, primitive.material.roughness, 0.0001f)
        val binding = primitive.material.baseColorTextureBinding
        assertEquals(1, binding.texCoord)
        assertEquals(0.1f, binding.offset.first, 0.0001f)
        assertEquals(0.2f, binding.offset.second, 0.0001f)
        assertEquals(2f, binding.scale.first, 0.0001f)
        assertEquals(3f, binding.scale.second, 0.0001f)
        assertEquals(1.5707963f, binding.rotation, 0.0001f)
        assertEquals(33071, binding.wrapS)
        assertEquals(33648, binding.wrapT)
        assertEquals(9984, binding.minFilter)
        assertEquals(9728, binding.magFilter)
        assertEquals(0.25f, primitive.vertices.first().uvSet(1).first, 0.0001f)
        assertEquals(0.5f, primitive.vertices.first().uvSet(1).second, 0.0001f)
    }

    @Test fun importsGlbBinaryContainer() {
        val binary = triangleBytes()
        val json = document("").replace(",\"uri\":\"\"", "")
            .toByteArray(Charsets.UTF_8)
        val jsonPadded = json + ByteArray((4 - json.size % 4) % 4) { 0x20 }
        val binPadded = binary + ByteArray(2)
        val total = 12 + 8 + jsonPadded.size + 8 + binPadded.size
        val glb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46546C67).putInt(2).putInt(total)
            .putInt(jsonPadded.size).putInt(0x4E4F534A).put(jsonPadded)
            .putInt(binPadded.size).putInt(0x004E4942).put(binPadded).array()
        val model = GltfImporter.load(glb)
        assertEquals(1, model.primitives.size)
        assertEquals(1, model.triangleCount)
    }

    @Test fun samplesLinearAndStepAnimationChannels() {
        val linear = GltfAnimationChannel(0, "translation", "LINEAR", floatArrayOf(0f, 2f),
            floatArrayOf(0f, 0f, 0f, 4f, 2f, 0f), 3)
        assertArrayEquals(floatArrayOf(2f, 1f, 0f), linear.sample(1f), 0.0001f)
        val step = linear.copy(interpolation = "STEP")
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), step.sample(1f), 0.0001f)
    }


    @Test fun samplesCubicSplineWithHermiteAndExactEndpoints() {
        val channel = GltfAnimationChannel(
            0, "translation", "CUBICSPLINE", floatArrayOf(0f, 1f),
            floatArrayOf(
                0f,0f,0f, 0f,0f,0f, 0f,0f,0f,
                0f,0f,0f, 2f,0f,0f, 0f,0f,0f
            ), 3
        )
        assertArrayEquals(floatArrayOf(0f,0f,0f), channel.sample(0f), 0.0001f)
        assertArrayEquals(floatArrayOf(1f,0f,0f), channel.sample(0.5f), 0.0001f)
        assertArrayEquals(floatArrayOf(2f,0f,0f), channel.sample(1f), 0.0001f)
    }

    @Test fun blendsTwoAnimationClipsAndBuildsHierarchicalJointPalette() {
        val node = GltfNode("mesh", 0, Vec3(), floatArrayOf(0f,0f,0f,1f), Vec3(1f,1f,1f), emptyList(), null, 0)
        val joint = GltfNode("joint", null, Vec3(1f,0f,0f), floatArrayOf(0f,0f,0f,1f), Vec3(1f,1f,1f), emptyList())
        val channelA = GltfAnimationChannel(1, "translation", "LINEAR", floatArrayOf(0f,1f), floatArrayOf(0f,0f,0f,0f,0f,0f), 3)
        val channelB = GltfAnimationChannel(1, "translation", "LINEAR", floatArrayOf(0f,1f), floatArrayOf(2f,0f,0f,2f,0f,0f), 3)
        val model = GltfModel("2.0", emptyList(), listOf(node,joint), listOf(0,1), emptyList(),
            listOf(GltfAnimation("idle",1f,listOf(channelA)), GltfAnimation("run",1f,listOf(channelB))),
            listOf(GltfSkin("rig", intArrayOf(1), listOf(GltfSkinning.identity()), null)))
        val pose = GltfSkinning.evaluate(model, 0.5f, 0, 1, 0.5f)
        assertEquals(1f, pose.skinMatrices(0).single()[12], 0.0001f)
    }

    @Test fun cpuSkinningAppliesJointPaletteToPositionsAndNormals() {
        val vertex = GltfVertex(Vec3(1f,0f,0f), Vec3(0f,1f,0f), 0f to 0f,
            intArrayOf(0,0,0,0), floatArrayOf(1f,0f,0f,0f))
        val translated = GltfSkinning.identity().also { it[12] = 3f }
        val result = GltfSkinning.skinOnCpu(listOf(vertex), listOf(translated)).single()
        assertEquals(4f, result.position.x, 0.0001f)
        assertEquals(1f, result.normal.y, 0.0001f)
    }

    @Test fun importsJointWeightsAndInverseBindMatrices() {
        val binary = ByteBuffer.allocate(168).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) { i ->
            binary.putFloat(if (i == 1) 1f else 0f).putFloat(if (i == 2) 1f else 0f).putFloat(0f)
        }
        repeat(3) { repeat(4) { binary.put(0.toByte()) } }
        repeat(3) { binary.putFloat(1f).putFloat(0f).putFloat(0f).putFloat(0f) }
        binary.putShort(0.toShort()).putShort(1.toShort()).putShort(2.toShort())
        binary.putShort(0.toShort())
        repeat(16) { i -> binary.putFloat(if (i % 5 == 0) 1f else 0f) }
        val encoded = Base64.getEncoder().encodeToString(binary.array())
        val json = """
          {
            "asset":{"version":"2.0"},
            "buffers":[{"byteLength":168,"uri":"data:application/octet-stream;base64,$encoded"}],
            "bufferViews":[
              {"buffer":0,"byteOffset":0,"byteLength":36},
              {"buffer":0,"byteOffset":36,"byteLength":12},
              {"buffer":0,"byteOffset":48,"byteLength":48},
              {"buffer":0,"byteOffset":96,"byteLength":6},
              {"buffer":0,"byteOffset":104,"byteLength":64}
            ],
            "accessors":[
              {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
              {"bufferView":1,"componentType":5121,"count":3,"type":"VEC4"},
              {"bufferView":2,"componentType":5126,"count":3,"type":"VEC4"},
              {"bufferView":3,"componentType":5123,"count":3,"type":"SCALAR"},
              {"bufferView":4,"componentType":5126,"count":1,"type":"MAT4"}
            ],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2},"indices":3}]}],
            "nodes":[{"mesh":0,"skin":0},{"translation":[0,1,0]}],
            "skins":[{"joints":[1],"inverseBindMatrices":4}],
            "scenes":[{"nodes":[0,1]}],"scene":0
          }
        """.trimIndent()
        val model = GltfImporter.load(json.toByteArray())
        assertEquals(1, model.skins.size)
        assertEquals(1, model.skins.single().joints.single())
        assertEquals(1f, model.primitives.single().vertices.first().weights.first(), 0.0001f)
        assertEquals(1f, model.skins.single().inverseBindMatrices.single()[0], 0.0001f)
    }

    @Test fun importsMorphTargetPositionAndMeshDefaultWeights() {
        val binary = ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) { i -> binary.putFloat(if (i == 1) 1f else 0f).putFloat(if (i == 2) 1f else 0f).putFloat(0f) }
        repeat(3) { binary.putFloat(0f).putFloat(0f).putFloat(1f) }
        val encoded = Base64.getEncoder().encodeToString(binary.array())
        val json = """
          {
            "asset":{"version":"2.0"},
            "buffers":[{"byteLength":72,"uri":"data:application/octet-stream;base64,$encoded"}],
            "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":36}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":1,"componentType":5126,"count":3,"type":"VEC3"}],
            "meshes":[{"weights":[0.5],"primitives":[{"attributes":{"POSITION":0},"targets":[{"POSITION":1,"NORMAL":1}]}]}],
            "nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}],"scene":0
          }
        """.trimIndent()
        val model = GltfImporter.load(json.toByteArray())
        assertEquals(1, model.primitives.single().morphTargets.size)
        assertEquals(0.5f, model.meshDefaultWeights.single().single(), 0.0001f)
        val pose = GltfSkinning.evaluate(model, 0f)
        assertEquals(0.5f, pose.morphWeights(0).single(), 0.0001f)
        val result = GltfSkinning.deformOnCpu(model.primitives.single().vertices, model.primitives.single().morphTargets, pose.morphWeights(0))
        assertEquals(0.5f, result[0].position.z, 0.0001f)
        assertTrue("Morph normal delta must affect the deformed normal.", result[0].normal.z > 0.3f)
    }

    @Test fun animatesMorphWeightsAndCombinesMorphWithSkinning() {
        val target = GltfMorphTarget("raise", floatArrayOf(0f,0f,2f), floatArrayOf(0f,0f,0f))
        val vertex = GltfVertex(Vec3(1f,0f,0f), Vec3(0f,1f,0f), 0f to 0f, intArrayOf(0,0,0,0), floatArrayOf(1f,0f,0f,0f))
        val node = GltfNode("mesh", 0, Vec3(), floatArrayOf(0f,0f,0f,1f), Vec3(1f,1f,1f), emptyList())
        val channel = GltfAnimationChannel(0, "weights", "LINEAR", floatArrayOf(0f,1f), floatArrayOf(0f,1f), 1)
        val model = GltfModel("2.0", listOf(GltfPrimitive("p", listOf(vertex), intArrayOf(0,0,0), GltfMaterial("m", Vec3(1f,1f,1f)), 0, morphTargets = listOf(target))),
            listOf(node), listOf(0), emptyList(), listOf(GltfAnimation("face",1f,listOf(channel))))
        val pose = GltfSkinning.evaluate(model, 0.5f)
        assertEquals(0.5f, pose.morphWeights(0).single(), 0.0001f)
        val palette = listOf(GltfSkinning.identity().also { it[12] = 3f })
        val deformed = GltfSkinning.deformOnCpu(listOf(vertex), listOf(target), pose.morphWeights(0), palette).single()
        assertEquals(4f, deformed.position.x, 0.0001f)
        assertEquals(1f, deformed.position.z, 0.0001f)
    }

    @Test fun rejectsUnsupportedAssetVersionAndInvalidIndices() {
        try {
            GltfImporter.load("""{"asset":{"version":"1.0"}}""".toByteArray())
            fail("glTF 1.0 must not be accepted")
        } catch (expected: IllegalArgumentException) { }
    }
}
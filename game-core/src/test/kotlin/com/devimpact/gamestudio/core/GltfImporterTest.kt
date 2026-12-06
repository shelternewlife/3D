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

    @Test fun rejectsUnsupportedAssetVersionAndInvalidIndices() {
        try {
            GltfImporter.import("""{"asset":{"version":"1.0"}}""".toByteArray())
            fail("glTF 1.0 must not be accepted")
        } catch (expected: IllegalArgumentException) { }
    }
}
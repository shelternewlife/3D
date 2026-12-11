package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.AutoRigging
import com.devimpact.gamestudio.core.CharacterDefinition
import com.devimpact.gamestudio.core.MeshSculpting
import com.devimpact.gamestudio.core.GameObjectType
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test

class CharacterValidationAdvancedTest {
    @Test fun definitionSchemaValidatorUsesCoreRules() {
        assertTrue(CharacterDefinitionSchemaValidator.validate(CharacterDefinition(id = "schema-test", name = "Schema Test")).isEmpty())
    }
    @Test fun humanProfileAcceptsGeneratedBipedRig() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 8))
        assertTrue(CharacterSkeletonProfileValidator.validate(rig, CharacterSkeletonProfile.HUMAN).isEmpty())
    }
    @Test fun textureDecoderActuallyDecodesPngAndRejectsCorruption() {
        val output = ByteArrayOutputStream()
        assertTrue(ImageIO.write(BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB), "png", output))
        val result = TexturePayloadDecoder.decode(output.toByteArray())
        assertTrue(result.message, result.success)
        assertEquals(4, result.width); assertEquals(3, result.height)
        assertFalse(TexturePayloadDecoder.decode(byteArrayOf(137.toByte(),80,78,71,13,10,26,10)).success)
    }
    @Test fun resolverBlocksTraversalAndResolvesDocumentRelativeFiles() {
        val root = Files.createTempDirectory("character-assets").toFile()
        try {
            val project = java.io.File(root, "project").apply { mkdirs() }
            val document = java.io.File(project, "documents").apply { mkdirs() }
            val texture = java.io.File(document, "skin.png").apply { writeBytes(byteArrayOf(1,2,3)) }
            val resolver = ExternalAssetResolver(project)
            assertEquals(ExternalAssetState.RESOLVED, resolver.resolve("skin.png", document).state)
            assertEquals(texture.canonicalFile, resolver.resolve("skin.png", document).file!!.canonicalFile)
            assertEquals(ExternalAssetState.BLOCKED, resolver.resolve("../../../outside.png", document).state)
            assertEquals(ExternalAssetState.BLOCKED, resolver.resolve(texture.absolutePath, document).state)
        } finally { root.deleteRecursively() }
    }
    @Test fun cacheRequiresMatchingFingerprintAndVersion() {
        val cache = IncrementalValidationCache<String>(2)
        cache.put("mesh", "topology", 1, "a", "pass")
        assertEquals("pass", cache.get("mesh", "topology", 1, "a"))
        assertNull(cache.get("mesh", "topology", 1, "b"))
        assertNull(cache.get("mesh", "topology", 2, "a"))
        cache.invalidateResource("mesh")
        assertNull(cache.get("mesh", "topology", 1, "a"))
    }
}

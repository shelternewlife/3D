package com.devimpact.gamestudio.desktop

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec
import com.devimpact.gamestudio.core.SecretKeyProvider

class DesktopSecretStoreTest {
    @Test fun encryptedSecretsSurviveReloadWithoutPlaintextOnDisk() {
        val root = Files.createTempDirectory("desktop-secrets").toFile()
        try {
            val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
            val provider = object : SecretKeyProvider { override fun keyFor(alias: String) = key }
            val file = root.resolve("vault.bin")
            DesktopSecretStore(provider, file).put("service-token", "never-store-plaintext".toCharArray())
            assertFalse(String(file.readBytes()).contains("never-store-plaintext"))
            assertEquals("never-store-plaintext", String(DesktopSecretStore(provider, file).get("service-token")!!))
        } finally { root.deleteRecursively() }
    }
}

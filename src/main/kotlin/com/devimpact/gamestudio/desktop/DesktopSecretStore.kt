package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.EncryptedSecretVault
import com.devimpact.gamestudio.core.SecretKeyProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** PKCS#12-backed AES key provider. Master password is supplied by the host and never persisted. */
internal class Pkcs12SecretKeyProvider(
    private val keyStoreFile: File,
    private val masterPassword: () -> CharArray
) : SecretKeyProvider {
    @Synchronized override fun keyFor(alias: String): SecretKey {
        require(alias.isNotBlank())
        val password = masterPassword()
        try {
            require(password.size >= 12) { "Secret-store master password must contain at least 12 characters." }
            val store = KeyStore.getInstance("PKCS12")
            if (keyStoreFile.isFile) keyStoreFile.inputStream().use { store.load(it, password) }
            else store.load(null, password)
            val protection = KeyStore.PasswordProtection(password)
            val existing = store.getEntry(alias, protection) as? KeyStore.SecretKeyEntry
            if (existing != null) return existing.secretKey

            val generator = KeyGenerator.getInstance("AES")
            generator.init(256)
            val generated = generator.generateKey()
            store.setEntry(alias, KeyStore.SecretKeyEntry(generated), protection)
            val parent = keyStoreFile.absoluteFile.parentFile
            require(parent.exists() || parent.mkdirs())
            val temporary = File.createTempFile(".keys-", ".p12", parent)
            try {
                temporary.outputStream().use { store.store(it, password) }
                try {
                    Files.setPosixFilePermissions(temporary.toPath(),
                        setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
                } catch (_: UnsupportedOperationException) { }
                try {
                    Files.move(temporary.toPath(), keyStoreFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    Files.move(temporary.toPath(), keyStoreFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally { temporary.delete() }
            return generated
        } finally { password.fill(0.toChar()) }
    }
}

/** Persists encrypted secret records; the data file contains AES-GCM ciphertext, never plaintext values. */
internal class DesktopSecretStore(keyProvider: SecretKeyProvider, private val dataFile: File) {
    private val vault = EncryptedSecretVault(keyProvider)

    init { if (dataFile.isFile) loadEncrypted() }

    @Synchronized fun put(name: String, value: CharArray) {
        val encoded = StandardCharsets.UTF_8.encode(java.nio.CharBuffer.wrap(value))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        try { vault.put(name, bytes); persist() }
        finally { bytes.fill(0); value.fill(0.toChar()) }
    }

    @Synchronized fun get(name: String): CharArray? = vault.get(name)?.let { bytes ->
        try { StandardCharsets.UTF_8.decode(ByteBuffer.wrap(bytes)).toString().toCharArray() }
        finally { bytes.fill(0) }
    }

    @Synchronized fun remove(name: String): Boolean {
        val removed = vault.remove(name)
        if (removed) persist()
        return removed
    }

    private fun persist() {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            val snapshot = vault.encryptedSnapshot()
            data.writeInt(snapshot.size)
            snapshot.toSortedMap().forEach { (name, payload) ->
                data.writeUTF(name)
                data.writeInt(payload.size)
                data.write(payload)
            }
        }
        val parent = dataFile.absoluteFile.parentFile
        require(parent.exists() || parent.mkdirs())
        val temporary = File.createTempFile(".secrets-", ".bin", parent)
        try {
            temporary.writeBytes(output.toByteArray())
            try {
                Files.setPosixFilePermissions(temporary.toPath(),
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
            } catch (_: UnsupportedOperationException) { }
            try {
                Files.move(temporary.toPath(), dataFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { temporary.delete() }
    }

    private fun loadEncrypted() {
        DataInputStream(ByteArrayInputStream(dataFile.readBytes())).use { data ->
            val count = data.readInt()
            require(count in 0..10_000) { "Secret-store entry count is invalid." }
            val snapshot = linkedMapOf<String, ByteArray>()
            repeat(count) {
                val name = data.readUTF()
                val size = data.readInt()
                require(size in 29..1_048_576) { "Secret-store record size is invalid." }
                val payload = ByteArray(size)
                data.readFully(payload)
                snapshot[name] = payload
            }
            require(data.available() == 0) { "Secret-store file contains trailing data." }
            vault.restore(snapshot)
        }
    }
}

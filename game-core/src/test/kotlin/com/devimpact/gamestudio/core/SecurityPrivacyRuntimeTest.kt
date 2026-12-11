package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class SecurityPrivacyRuntimeTest {
    @Test fun permissionsAreDeniedUnlessExplicitlyGranted() {
        val gate = RuntimePermissionGate.secureDefaults()
        assertTrue(gate.allows(SecurityRole.PLAYER, SecurityPermission.PROJECT_READ))
        assertFalse(gate.allows(SecurityRole.PLAYER, SecurityPermission.PROJECT_DELETE))
        assertFalse(gate.allows(SecurityRole.ADMIN, SecurityPermission.USER_DATA_DELETE))
    }

    @Test fun consentIsPurposeSpecificAndRevocable() {
        val ledger = UserConsentLedger()
        assertFalse(ledger.isGranted("u1", "analytics"))
        ledger.record("u1", "analytics", true, 1L, "v1")
        assertTrue(ledger.isGranted("u1", "analytics"))
        ledger.record("u1", "analytics", false, 2L, "v1")
        assertFalse(ledger.isGranted("u1", "analytics"))
    }

    @Test fun secretVaultEncryptsAndAuthenticatesSecretName() {
        val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        val vault = EncryptedSecretVault(object : SecretKeyProvider {
            override fun keyFor(alias: String) = key
        })
        vault.put("api-token", "private-value".toByteArray())
        assertArrayEquals("private-value".toByteArray(), vault.get("api-token"))
        val encrypted = vault.encryptedSnapshot()
        assertFalse(String(encrypted.getValue("api-token")).contains("private-value"))
        vault.restore(encrypted)
        assertArrayEquals("private-value".toByteArray(), vault.get("api-token"))
    }

    @Test fun secureEndpointRejectsHttpAndUnknownHostsAndChecksPins() {
        val policy = SecureEndpointPolicy(setOf("api.example.com"), mapOf("api.example.com" to setOf("abc123")))
        policy.validate(java.net.URI("https://api.example.com/v1"), "abc123")
        assertThrows(IllegalArgumentException::class.java) { policy.validate(java.net.URI("http://api.example.com")) }
        assertThrows(IllegalArgumentException::class.java) { policy.validate(java.net.URI("https://evil.example.com")) }
        assertThrows(IllegalArgumentException::class.java) { policy.validate(java.net.URI("https://api.example.com"), "wrong") }
    }

    @Test fun personalDataExportAndDeletionRequireChallenge() {
        var deleted = 0L
        val store = object : PersonalDataStore {
            override val storeId = "profiles"
            override fun export(subjectId: String) = mapOf("subject" to subjectId)
            override fun delete(subjectId: String): Long { deleted++; return 3L }
        }
        val controller = PersonalDataController(listOf(store))
        assertEquals("u1", controller.export("u1", 10L).stores["profiles"]?.get("subject"))
        assertThrows(IllegalStateException::class.java) { controller.confirmDeletion("u1", "no", 11L) }
        val challenge = controller.requestDeletion("u1", 10L)
        val report = controller.confirmDeletion("u1", challenge.token, 11L)
        assertEquals(3L, report.deletedRecords)
        assertEquals(1L, deleted)
    }
    @Test fun personalDataAdapterDeletesLocalPlayerProfileAndCredential() {
        val accounts = PlayerAccountRuntime()
        val profile = accounts.createAccount("user@example.com", "long-password".toCharArray(), "Player", 1L)
        accounts.notify(PlayerNotificationCategory.IN_GAME, "Welcome", "Hello", 2L)
        val store = PlayerAccountPersonalDataStore(accounts)
        assertTrue(store.export(profile.playerId).containsKey("profile.json"))
        assertEquals(3L, store.delete(profile.playerId))
        assertTrue(store.export(profile.playerId).isEmpty())
        assertNull(accounts.currentProfile())
    }

}

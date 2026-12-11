package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class SecurityRole { OWNER, ADMIN, MODERATOR, DEVELOPER, PLAYER, GUEST }
enum class SecurityPermission {
    PROJECT_READ, PROJECT_WRITE, PROJECT_DELETE, USER_MODERATE, USER_DATA_READ,
    USER_DATA_DELETE, SECRET_READ, SECRET_WRITE, NETWORK_CONNECT, SETTINGS_MANAGE
}

/** Explicit role/permission gate. Hosts must derive the role from authenticated identity, never from UI input. */
class RuntimePermissionGate(private val roleGrants: Map<SecurityRole, Set<SecurityPermission>>) {
    fun allows(role: SecurityRole, permission: SecurityPermission): Boolean =
        permission in roleGrants[role].orEmpty()

    fun require(role: SecurityRole, permission: SecurityPermission) {
        check(allows(role, permission)) { "Role $role is not allowed to perform $permission." }
    }

    companion object {
        fun secureDefaults() = RuntimePermissionGate(mapOf(
            SecurityRole.OWNER to SecurityPermission.entries.toSet(),
            SecurityRole.ADMIN to SecurityPermission.entries.toSet() - SecurityPermission.USER_DATA_DELETE,
            SecurityRole.MODERATOR to setOf(SecurityPermission.PROJECT_READ, SecurityPermission.USER_MODERATE),
            SecurityRole.DEVELOPER to setOf(SecurityPermission.PROJECT_READ, SecurityPermission.PROJECT_WRITE, SecurityPermission.NETWORK_CONNECT),
            SecurityRole.PLAYER to setOf(SecurityPermission.PROJECT_READ, SecurityPermission.NETWORK_CONNECT),
            SecurityRole.GUEST to setOf(SecurityPermission.PROJECT_READ)
        ))
    }
}

@Serializable
data class ConsentRecord(
    val subjectId: String,
    val purpose: String,
    val granted: Boolean,
    val recordedAtMillis: Long,
    val policyVersion: String
) {
    init { require(subjectId.isNotBlank() && purpose.isNotBlank() && recordedAtMillis >= 0L && policyVersion.isNotBlank()) }
}

/** Consent is purpose-specific, revocable, and defaults to denied. */
class UserConsentLedger(initial: List<ConsentRecord> = emptyList()) {
    private val records = initial.toMutableList()

    @Synchronized fun record(subjectId: String, purpose: String, granted: Boolean, nowMillis: Long, policyVersion: String): ConsentRecord {
        require(nowMillis >= 0L)
        val previous = records.lastOrNull { it.subjectId == subjectId && it.purpose == purpose }
        require(previous == null || nowMillis >= previous.recordedAtMillis) { "Consent timestamps must be monotonic." }
        return ConsentRecord(subjectId, purpose, granted, nowMillis, policyVersion).also(records::add)
    }

    @Synchronized fun isGranted(subjectId: String, purpose: String): Boolean =
        records.lastOrNull { it.subjectId == subjectId && it.purpose == purpose }?.granted == true

    @Synchronized fun history(subjectId: String): List<ConsentRecord> = records.filter { it.subjectId == subjectId }
    @Synchronized fun snapshot(): List<ConsentRecord> = records.toList()
}

@Serializable
data class PrivacyPreferences(
    val analytics: Boolean = false,
    val crashReports: Boolean = false,
    val diagnosticTelemetry: Boolean = false,
    val personalization: Boolean = false,
    val targetedAdvertising: Boolean = false
)

class PrivacyTrackingGate(private val ledger: UserConsentLedger) {
    fun mayCollect(subjectId: String, preferenceEnabled: Boolean, purpose: String): Boolean =
        preferenceEnabled && ledger.isGranted(subjectId, purpose)
}

interface PersonalDataStore {
    val storeId: String
    fun export(subjectId: String): Map<String, String>
    fun delete(subjectId: String): Long
}

data class PersonalDataExport(val subjectId: String, val exportedAtMillis: Long, val stores: Map<String, Map<String, String>>)
data class DataDeletionChallenge(val subjectId: String, val token: String, val expiresAtMillis: Long)
data class DataDeletionReport(val subjectId: String, val deletedRecords: Long, val storesCompleted: List<String>, val storeFailures: Map<String, String>)

/** Export and deletion operate on registered real stores; deletion requires a short-lived confirmation token. */
class PersonalDataController(
    private val stores: List<PersonalDataStore>,
    private val random: SecureRandom = SecureRandom()
) {
    private val challenges = mutableMapOf<String, DataDeletionChallenge>()

    init { require(stores.map { it.storeId }.distinct().size == stores.size) }

    fun export(subjectId: String, nowMillis: Long): PersonalDataExport {
        require(subjectId.isNotBlank() && nowMillis >= 0L)
        return PersonalDataExport(subjectId, nowMillis, stores.associate { it.storeId to it.export(subjectId) })
    }

    @Synchronized fun requestDeletion(subjectId: String, nowMillis: Long, lifetimeMillis: Long = 300_000L): DataDeletionChallenge {
        require(subjectId.isNotBlank() && nowMillis >= 0L && lifetimeMillis in 1_000L..900_000L)
        val bytes = ByteArray(24).also(random::nextBytes)
        return DataDeletionChallenge(subjectId, Base64.getUrlEncoder().withoutPadding().encodeToString(bytes),
            Math.addExact(nowMillis, lifetimeMillis)).also { challenges[subjectId] = it }
    }

    @Synchronized fun confirmDeletion(subjectId: String, token: String, nowMillis: Long): DataDeletionReport {
        val challenge = challenges[subjectId] ?: error("No active data-deletion request.")
        require(nowMillis <= challenge.expiresAtMillis && token.isNotBlank() &&
            MessageDigest.isEqual(challenge.token.toByteArray(), token.toByteArray())) { "Deletion confirmation is invalid or expired." }
        challenges.remove(subjectId)
        val completed = mutableListOf<String>()
        val failures = linkedMapOf<String, String>()
        var deleted = 0L
        stores.forEach { store ->
            try {
                deleted = Math.addExact(deleted, store.delete(subjectId))
                completed += store.storeId
            } catch (failure: Exception) {
                failures[store.storeId] = failure.message ?: failure.javaClass.simpleName
            }
        }
        return DataDeletionReport(subjectId, deleted, completed, failures)
    }
}

interface SecretKeyProvider {
    /** Key must be held by an OS key store or an explicitly unlocked secure vault; never return a hard-coded key. */
    fun keyFor(alias: String): SecretKey
}

/** AES-256-GCM encrypted secret storage. Ciphertext includes a fresh 96-bit nonce and is authenticated with the secret name. */
class EncryptedSecretVault(private val keyProvider: SecretKeyProvider, private val random: SecureRandom = SecureRandom()) {
    private val values = linkedMapOf<String, ByteArray>()

    @Synchronized fun put(name: String, secret: ByteArray) {
        require(name.isNotBlank() && secret.isNotEmpty())
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.keyFor("devimpact.secrets"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
        values[name] = nonce + cipher.doFinal(secret)
    }

    @Synchronized fun get(name: String): ByteArray? {
        val payload = values[name] ?: return null
        require(payload.size > 12 + 16) { "Encrypted secret payload is truncated." }
        val nonce = payload.copyOfRange(0, 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyProvider.keyFor("devimpact.secrets"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(payload.copyOfRange(12, payload.size))
    }

    @Synchronized fun remove(name: String): Boolean = values.remove(name) != null
    @Synchronized fun names(): Set<String> = values.keys.toSet()
    @Synchronized fun encryptedSnapshot(): Map<String, ByteArray> = values.mapValues { it.value.copyOf() }
    @Synchronized fun restore(encrypted: Map<String, ByteArray>) {
        require(encrypted.all { (name, payload) -> name.isNotBlank() && payload.size > 28 })
        values.clear()
        encrypted.forEach { (name, payload) -> values[name] = payload.copyOf() }
    }
}

data class SecureEndpointPolicy(val allowedHosts: Set<String>, val pinnedSha256ByHost: Map<String, Set<String>> = emptyMap()) {
    init { require(allowedHosts.all { it.isNotBlank() && it == it.lowercase() }) }

    fun validate(uri: java.net.URI, peerCertificateSha256: String? = null) {
        require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null) {
            "Only HTTPS endpoints without embedded credentials are allowed."
        }
        val host = uri.host.lowercase()
        require(host in allowedHosts) { "Endpoint host is not allowlisted: $host" }
        val pins = pinnedSha256ByHost[host].orEmpty()
        if (pins.isNotEmpty()) {
            require(peerCertificateSha256 != null && pins.any { it.equals(peerCertificateSha256, true) }) {
                "TLS certificate pin validation failed for $host."
            }
        }
    }
}


class PlayerAccountPersonalDataStore(private val accounts: PlayerAccountRuntime) : PersonalDataStore {
    override val storeId: String = "player-accounts"
    override fun export(subjectId: String): Map<String, String> = accounts.exportPersonalData(subjectId)
    override fun delete(subjectId: String): Long = accounts.deletePersonalData(subjectId)
}

/** HTTPS-only transport with JVM certificate/hostname validation, host allowlisting and redirects disabled. Configured pin policies fail closed before sending; a pin-aware handshake transport is required to enable pins. */
class SecureHttpTransport(
    private val policy: SecureEndpointPolicy,
    private val permissionGate: RuntimePermissionGate,
    private val role: SecurityRole,
    private val client: java.net.http.HttpClient = java.net.http.HttpClient.newBuilder()
        .connectTimeout(java.time.Duration.ofSeconds(15))
        .followRedirects(java.net.http.HttpClient.Redirect.NEVER).build()
) {
    data class Response(val statusCode: Int, val body: ByteArray, val contentType: String?)

    fun send(uri: java.net.URI, method: String, body: ByteArray? = null, contentType: String = "application/octet-stream"): Response {
        permissionGate.require(role, SecurityPermission.NETWORK_CONNECT)
        policy.validate(uri)
        val verb = method.uppercase()
        require(verb in setOf("GET", "POST", "PUT", "DELETE"))
        require(verb != "GET" || body == null)
        val publisher = body?.let { java.net.http.HttpRequest.BodyPublishers.ofByteArray(it) }
            ?: java.net.http.HttpRequest.BodyPublishers.noBody()
        val request = java.net.http.HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(30))
            .header("Accept", "application/json")
            .apply { if (body != null) header("Content-Type", contentType) }
            .method(verb, publisher).build()
        val response = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofByteArray())
        val session = response.sslSession().orElseThrow { SecurityException("HTTPS TLS session is unavailable.") }
        val peer = session.peerCertificates.firstOrNull() ?: throw SecurityException("TLS peer certificate is missing.")
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(peer.encoded).joinToString("") { "%02x".format(it) }
        policy.validate(uri, fingerprint)
        require(response.statusCode() !in 300..399) { "Redirects are disabled for protected requests." }
        return Response(response.statusCode(), response.body(), response.headers().firstValue("content-type").orElse(null))
    }
}

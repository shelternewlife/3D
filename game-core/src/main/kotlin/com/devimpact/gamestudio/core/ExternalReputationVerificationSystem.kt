package com.devimpact.gamestudio.core

import java.security.Signature
import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.Serializable

@Serializable
data class ExternalReputationAttestation(
    val subjectId:String,
    val issuerId:String,
    val reputation:Int,
    val issuedAtEpochSeconds:Long,
    val expiresAtEpochSeconds:Long,
    val nonce:String,
    val signatureBase64:String
) {
    init { require(subjectId.isNotBlank()&&issuerId.isNotBlank()&&reputation in -100..100&&issuedAtEpochSeconds>=0L&&expiresAtEpochSeconds>issuedAtEpochSeconds&&nonce.isNotBlank()&&signatureBase64.isNotBlank()) }
    fun canonicalPayload()=listOf(subjectId,issuerId,reputation.toString(),issuedAtEpochSeconds.toString(),expiresAtEpochSeconds.toString(),nonce).joinToString("\n")
}
@Serializable
data class ReputationVerificationSnapshot(val acceptedProofIds:Set<String> = emptySet(),val lastVerifiedBySubject:Map<String,String> = emptyMap())

/**
 * Verifies reputation claims signed by external issuers. The game never trusts a score supplied
 * by a caller: issuer public keys must be pinned by the project owner, signatures must be valid,
 * proofs must be in date, and a nonce can only be accepted once.
 */
class ExternalReputationVerificationSystem(
    trustedIssuerKeys:Map<String,String>,
    initial:ReputationVerificationSnapshot=ReputationVerificationSnapshot(),
    private val clockSeconds:()->Long={System.currentTimeMillis()/1000L}
) {
    private val keys:Map<String,PublicKey> = trustedIssuerKeys.mapValues{(_,encoded)->
        val bytes=Base64.getDecoder().decode(encoded)
        KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(bytes))
    }
    private val accepted=initial.acceptedProofIds.toMutableSet()
    private val lastBySubject=initial.lastVerifiedBySubject.toMutableMap()
    fun snapshot()=ReputationVerificationSnapshot(accepted.toSet(),lastBySubject.toMap())
    fun verify(attestation:ExternalReputationAttestation):Boolean {
        val now=clockSeconds()
        if(attestation.issuerId !in keys||attestation.issuedAtEpochSeconds>now+300L||attestation.expiresAtEpochSeconds<now)return false
        val proofId=proofId(attestation)
        if(proofId in accepted)return false
        return runCatching {
            val verifier=Signature.getInstance("Ed25519")
            verifier.initVerify(keys.getValue(attestation.issuerId))
            verifier.update(attestation.canonicalPayload().toByteArray(Charsets.UTF_8))
            verifier.verify(Base64.getDecoder().decode(attestation.signatureBase64))
        }.getOrDefault(false)
    }
    fun apply(attestation:ExternalReputationAttestation,social:SocialOrganizationSystem,communityId:String?=null):SocialStanding {
        require(verify(attestation)){"External reputation proof is untrusted, expired, invalid, or replayed."}
        val standing=social.changeReputation(attestation.subjectId,attestation.reputation-social.reputation(attestation.subjectId),
            "VERIFIED_EXTERNAL:"+attestation.issuerId,communityId)
        val id=proofId(attestation);accepted+=id;lastBySubject[attestation.subjectId]=id
        return standing
    }
    private fun proofId(value:ExternalReputationAttestation)=value.issuerId+":"+value.nonce
}

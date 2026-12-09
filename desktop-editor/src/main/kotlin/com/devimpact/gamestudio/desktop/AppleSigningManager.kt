package com.devimpact.gamestudio.desktop

import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

data class AppleSigningProfile(val p12Path: String = "", val provisioningPath: String = "", val teamId: String = "", val bundleId: String = "")
data class AppleSigningReport(val certificateSubject: String, val certificateExpiry: Date, val certificateFingerprint: String, val profileName: String, val profileUuid: String, val profileExpiry: Date, val teamId: String, val applicationIdentifier: String, val deviceCount: Int, val distribution: String)

object AppleSigningManager {
    fun load(project: File?): AppleSigningProfile {
        val p = Properties()
        project?.let { File(it, ".devimpact/settings.properties").takeIf(File::isFile)?.inputStream()?.use(p::load) }
        return AppleSigningProfile(p.getProperty("ios.signing.p12", ""), p.getProperty("ios.signing.provisioning", ""), p.getProperty("ios.signing.teamId", ""), p.getProperty("ios.signing.bundleId", ""))
    }
    fun save(project: File?, profile: AppleSigningProfile) {
        requireNotNull(project) { "Open a game project first." }
        require(profile.p12Path.isNotBlank() && File(profile.p12Path).isFile) { "Select an existing Apple .p12/.pfx certificate." }
        require(profile.provisioningPath.isNotBlank() && File(profile.provisioningPath).isFile) { "Select an existing .mobileprovision file." }
        require(profile.teamId.matches(Regex("[A-Z0-9]{10}"))) { "Apple Team ID must be exactly 10 uppercase letters/digits." }
        require(profile.bundleId.matches(Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+"))) { "Enter a valid app bundle identifier." }
        val file = File(project, ".devimpact/settings.properties")
        val props = Properties()
        if (file.isFile) file.inputStream().use(props::load)
        props.setProperty("ios.signing.p12", File(profile.p12Path).canonicalPath)
        props.setProperty("ios.signing.provisioning", File(profile.provisioningPath).canonicalPath)
        props.setProperty("ios.signing.teamId", profile.teamId)
        props.setProperty("ios.signing.bundleId", profile.bundleId)
        file.parentFile.mkdirs()
        props.store(file.outputStream(), "Apple signing paths and identifiers only; no passwords or private keys")
    }
    fun verify(profile: AppleSigningProfile, password: String): AppleSigningReport {
        require(password.isNotEmpty()) { "Enter the .p12 password. It is used only in memory." }
        val p12 = File(profile.p12Path).canonicalFile
        val mobile = File(profile.provisioningPath).canonicalFile
        require(p12.isFile && p12.extension.lowercase() in setOf("p12", "pfx")) { "Apple certificate must be an existing .p12/.pfx file." }
        require(mobile.isFile && mobile.extension.equals("mobileprovision", true)) { "Choose an Apple .mobileprovision file." }
        val store = KeyStore.getInstance("PKCS12")
        p12.inputStream().use { store.load(it, password.toCharArray()) }
        val alias = store.aliases().toList().firstOrNull { store.isKeyEntry(it) && store.getKey(it, password.toCharArray()) is PrivateKey }
            ?: error("The PKCS#12 file contains no accessible private signing key.")
        val certificate = store.getCertificate(alias) as? X509Certificate ?: error("No X.509 signing certificate found.")
        certificate.checkValidity()
        val eku = certificate.extendedKeyUsage.orEmpty()
        require("1.3.6.1.5.5.7.3.3" in eku || "1.2.840.113635.100.6.1.2" in eku || "1.2.840.113635.100.6.1.4" in eku) { "Certificate is not an Apple code-signing/development/distribution certificate." }
        val root = parsePlist(decodeProvisioning(mobile))
        val expires = root.date("ExpirationDate")
        require(expires.after(Date())) { "Provisioning profile expired on " + expires }
        val teams = root.stringArray("TeamIdentifier")
        val team = profile.teamId.ifBlank { teams.firstOrNull().orEmpty() }
        require(team.isNotBlank() && team in teams) { "Team ID does not match profile. Profile teams: " + teams }
        val appId = root.dict("Entitlements").string("application-identifier")
        val bundle = profile.bundleId
        require(bundle.isNotBlank()) { "Enter the target app bundle identifier." }
        val allowed = appId.substringAfter('.', "")
        require(allowed == bundle || (allowed.endsWith("*") && bundle.startsWith(allowed.dropLast(1)))) { "Provisioning profile App ID '" + appId + "' does not match bundle ID '" + bundle + "'." }
        val profileCertificates = root.dataArray("DeveloperCertificates").map { java.util.Base64.getDecoder().decode(it) }
        require(profileCertificates.any { sha1(it) == sha1(certificate.encoded) }) { "Selected .p12 certificate is not included in this provisioning profile." }
        val devices = root.stringArray("ProvisionedDevices")
        val distribution = when {
            root.bool("ProvisionsAllDevices") -> "Enterprise / In-House"
            devices.isNotEmpty() && root.dict("Entitlements").bool("get-task-allow") -> "Development (" + devices.size + " registered devices)"
            devices.isNotEmpty() -> "Ad Hoc (" + devices.size + " registered devices)"
            else -> "App Store distribution"
        }
        return AppleSigningReport(certificate.subjectX500Principal.name, certificate.notAfter, sha1(certificate.encoded), root.string("Name"), root.string("UUID"), expires, team, appId, devices.size, distribution)
    }
    private fun decodeProvisioning(file: File): ByteArray {
        val temp = Files.createTempDirectory("devimpact-apple-profile").toFile()
        try {
            val out = File(temp, "profile.plist")
            val process = ProcessBuilder("openssl", "cms", "-verify", "-inform", "DER", "-in", file.absolutePath, "-noverify", "-out", out.absolutePath).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exit = process.waitFor()
            require(exit == 0 && out.isFile && out.length() > 0) { "Provisioning CMS signature verification failed. Install OpenSSL and retry. " + output }
            return out.readBytes()
        } catch (e: java.io.IOException) {
            error("OpenSSL is required to verify Apple's signed .mobileprovision CMS container. " + e.message)
        } finally { temp.deleteRecursively() }
    }
    private fun parsePlist(bytes: ByteArray): PDict {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        val doc = factory.newDocumentBuilder().parse(bytes.inputStream())
        return PDict(doc.documentElement.getElementsByTagName("dict").item(0) as Element)
    }
    private class PDict(private val element: Element) {
        private fun entries(): Map<String, Element> {
            val result = linkedMapOf<String, Element>()
            val nodes = element.childNodes
            var key: String? = null
            for (i in 0 until nodes.length) {
                val node = nodes.item(i)
                if (node !is Element) continue
                if (node.tagName == "key") key = node.textContent
                else if (key != null) { result[key!!] = node; key = null }
            }
            return result
        }
        fun string(key: String) = entries()[key]?.textContent.orEmpty()
        fun bool(key: String) = entries()[key]?.tagName == "true"
        fun date(key: String): Date {
            val raw = string(key)
            return java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(raw) ?: error("Invalid profile date: " + key)
        }
        fun dict(key: String) = PDict(entries()[key]?.takeIf { it.tagName == "dict" } ?: error("Provisioning profile is missing " + key + " dictionary."))
        fun stringArray(key: String): List<String> {
            val a = entries()[key] ?: return emptyList()
            return (0 until a.childNodes.length).mapNotNull { a.childNodes.item(it) as? Element }.filter { it.tagName == "string" }.map { it.textContent }
        }
        fun dataArray(key: String): List<String> {
            val a = entries()[key] ?: return emptyList()
            return (0 until a.childNodes.length).mapNotNull { a.childNodes.item(it) as? Element }.filter { it.tagName == "data" }.map { it.textContent.filterNot(Char::isWhitespace) }
        }
    }
    private fun sha1(bytes: ByteArray) = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02X".format(it) }
}

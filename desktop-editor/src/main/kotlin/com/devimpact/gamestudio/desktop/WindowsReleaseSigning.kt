package com.devimpact.gamestudio.desktop

import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Properties

data class WindowsSigningProfile(
    val pfxFile: String = "", val publisherName: String = "", val organizationalUnit: String = "",
    val organization: String = "", val city: String = "", val state: String = "",
    val countryCode: String = "", val validityYears: Int = 3
)
data class WindowsSigningCredentials(val profile: WindowsSigningProfile, val password: String)

object WindowsReleaseSigning {
    private fun isWindows() = System.getProperty("os.name").startsWith("Windows", true)

    fun loadProfile(project: File?): WindowsSigningProfile {
        if (project == null) return WindowsSigningProfile()
        val props = Properties()
        File(project, ".devimpact/settings.properties").takeIf { it.isFile }?.inputStream()?.use(props::load)
        return WindowsSigningProfile(
            props.getProperty("windows.signing.pfxFile", ""),
            props.getProperty("windows.signing.publisherName", ""),
            props.getProperty("windows.signing.organizationalUnit", ""),
            props.getProperty("windows.signing.organization", ""),
            props.getProperty("windows.signing.city", ""),
            props.getProperty("windows.signing.state", ""),
            props.getProperty("windows.signing.countryCode", ""),
            props.getProperty("windows.signing.validityYears", "3").toIntOrNull() ?: 3
        )
    }

    private fun validateProfile(p: WindowsSigningProfile) {
        require(p.pfxFile.endsWith(".pfx", true) || p.pfxFile.endsWith(".p12", true)) { "Choose a .pfx or .p12 certificate file." }
        require(p.publisherName.isNotBlank()) { "Publisher / certificate subject name is required." }
        require(p.validityYears in 1..10) { "Self-signed certificate validity must be 1–10 years." }
        require(p.countryCode.matches(Regex("[A-Za-z]{2}"))) { "Country must be a two-letter ISO code." }
    }

    fun saveProfile(project: File?, p: WindowsSigningProfile) {
        requireNotNull(project) { "Open a game project before configuring Windows signing." }
        validateProfile(p)
        val file = File(project, ".devimpact/settings.properties")
        val props = Properties()
        if (file.isFile) file.inputStream().use(props::load)
        props.setProperty("windows.signing.pfxFile", File(p.pfxFile).canonicalPath)
        props.setProperty("windows.signing.publisherName", p.publisherName.trim())
        props.setProperty("windows.signing.organizationalUnit", p.organizationalUnit.trim())
        props.setProperty("windows.signing.organization", p.organization.trim())
        props.setProperty("windows.signing.city", p.city.trim())
        props.setProperty("windows.signing.state", p.state.trim())
        props.setProperty("windows.signing.countryCode", p.countryCode.uppercase())
        props.setProperty("windows.signing.validityYears", p.validityYears.toString())
        require(file.parentFile.exists() || file.parentFile.mkdirs()) { "Cannot create project settings folder." }
        props.store(file.outputStream(), "Windows signing profile; certificate passwords are never stored")
    }

    fun verifyPfx(credentials: WindowsSigningCredentials): X509Certificate {
        validateProfile(credentials.profile)
        val file = File(credentials.profile.pfxFile).canonicalFile
        require(file.isFile) { "PFX/P12 file does not exist: $file" }
        val store = KeyStore.getInstance("PKCS12")
        file.inputStream().use { store.load(it, credentials.password.toCharArray()) }
        val alias = store.aliases().toList().firstOrNull {
            store.isKeyEntry(it) && store.getKey(it, credentials.password.toCharArray()) is PrivateKey
        } ?: error("PFX/P12 has no accessible private key.")
        val cert = store.getCertificate(alias) as? X509Certificate ?: error("PFX/P12 has no X.509 certificate.")
        cert.checkValidity()
        require(cert.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.3") == true) {
            "Certificate is missing the Code Signing EKU."
        }
        return cert
    }

    fun createSelfSigned(profile: WindowsSigningProfile, password: String): String {
        validateProfile(profile)
        require(password.length >= 8) { "PFX password must contain at least 8 characters." }
        require(isWindows()) { "Creating a Windows Authenticode certificate requires Windows PowerShell." }
        val target = File(profile.pfxFile).canonicalFile
        require(!target.exists()) { "Certificate file already exists; choose another path." }
        require(target.parentFile.exists() || target.parentFile.mkdirs()) { "Cannot create certificate directory." }
        val subject = buildList {
            add("CN=" + profile.publisherName.trim())
            if (profile.organizationalUnit.isNotBlank()) add("OU=" + profile.organizationalUnit.trim())
            if (profile.organization.isNotBlank()) add("O=" + profile.organization.trim())
            if (profile.city.isNotBlank()) add("L=" + profile.city.trim())
            if (profile.state.isNotBlank()) add("S=" + profile.state.trim())
            add("C=" + profile.countryCode.uppercase())
        }.joinToString(", ")
        val script = """
            ${'$'}ErrorActionPreference = 'Stop'
            ${'$'}secure = ConvertTo-SecureString ${'$'}env:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
            ${'$'}cert = New-SelfSignedCertificate -Type CodeSigningCert -Subject ${'$'}env:DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${'$'}env:DEVIMPACT_CERT_YEARS)
            try { Export-PfxCertificate -Cert ${'$'}cert -FilePath ${'$'}env:DEVIMPACT_PFX_PATH -Password ${'$'}secure | Out-Null }
            finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}cert.Thumbprint) -Force -ErrorAction SilentlyContinue }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to password,
            "DEVIMPACT_CERT_SUBJECT" to subject,
            "DEVIMPACT_CERT_YEARS" to profile.validityYears.toString(),
            "DEVIMPACT_PFX_PATH" to target.absolutePath
        ))
        require(result.first == 0 && target.isFile) {
            target.delete()
            "PowerShell certificate creation failed (exit ${result.first}): ${result.second}"
        }
        verifyPfx(WindowsSigningCredentials(profile, password))
        return target.absolutePath
    }

    fun signAndVerify(artifacts: List<File>, credentials: WindowsSigningCredentials, onOutput: (String) -> Unit = {}) {
        require(isWindows()) { "Windows Authenticode signing requires Windows and the Windows SDK SignTool." }
        verifyPfx(credentials)
        val files = artifacts.filter { it.isFile && it.extension.lowercase() in setOf("exe", "msi") }
        require(files.isNotEmpty()) { "Packaging produced no EXE/MSI files to sign." }
        val signTool = locateSignTool() ?: error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
        val script = """
            ${'$'}ErrorActionPreference = 'Stop'
            ${'$'}secure = ConvertTo-SecureString ${'$'}env:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
            ${'$'}certs = Import-PfxCertificate -FilePath ${'$'}env:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\\CurrentUser\\My' -Password ${'$'}secure
            ${'$'}codeSigningCert = ${'$'}certs | Where-Object { ${'HasPrivateKey -and (${'$'}_ .EnhancedKeyUsageList | Where-Object { ${'$'}_ .ObjectId.Value -eq '1.3.6.1.5.5.7.3.3' }) } | Select-Object -First 1
            if (-not ${'$'}codeSigningCert) { throw 'PFX contains no private-key Code Signing certificate' }
            ${'$'}thumb = ${'$'}codeSigningCert.Thumbprint
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\\CurrentUser\\My\\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()}_.HasPrivateKey -and (${'EnhancedKeyUsageList | Where-Object { ${'$'}_ .ObjectId.Value -eq '1.3.6.1.5.5.7.3.3' }) } | Select-Object -First 1
            if (-not ${'$'}codeSigningCert) { throw 'PFX contains no private-key Code Signing certificate' }
            ${'$'}thumb = ${'$'}codeSigningCert.Thumbprint
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\\CurrentUser\\My\\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()}_.EnhancedKeyUsageList | Where-Object { ${'ObjectId.Value -eq '1.3.6.1.5.5.7.3.3' }) } | Select-Object -First 1
            if (-not ${'$'}codeSigningCert) { throw 'PFX contains no private-key Code Signing certificate' }
            ${'$'}thumb = ${'$'}codeSigningCert.Thumbprint
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\\CurrentUser\\My\\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()}_.ObjectId.Value -eq '1.3.6.1.5.5.7.3.3' }) } | Select-Object -First 1
            if (-not ${'$'}codeSigningCert) { throw 'PFX contains no private-key Code Signing certificate' }
            ${'$'}thumb = ${'$'}codeSigningCert.Thumbprint
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\\CurrentUser\\My\\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}codeSigningCert = ${'
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}certs | Where-Object { ${'
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}_.HasPrivateKey -and ( ${'
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}_.EnhancedKeyUsageList | Where-Object { ${'
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}_.ObjectId.Value -eq '1.3.6.1.5.5.7.3.3' } ) } | Select-Object -First 1
            if (-not ${'
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}codeSigningCert) { throw 'PFX contains no private-key Code Signing certificate' }
            ${'
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}thumb = ${'
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}
}codeSigningCert.Thumbprint
            try {
                foreach (${'$'}file in (${'$'}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)) {
                    if ([string]::IsNullOrWhiteSpace(${'$'}file)) { continue }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL sign /sha1 ${'$'}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool sign failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    & ${'$'}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'$'}file
                    if (${'$'}LASTEXITCODE -ne 0) { throw "SignTool verify failed: ${'$'}file (exit ${'$'}LASTEXITCODE)" }
                    Write-Output ("SIGNED AND VERIFIED: " + ${'$'}file)
                }
            } finally {
                Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + ${'$'}thumb) -Force -ErrorAction SilentlyContinue
            }
        """.trimIndent()
        val result = runPowerShell(script, mapOf(
            "DEVIMPACT_PFX_PASSWORD" to credentials.password,
            "DEVIMPACT_PFX_PATH" to File(credentials.profile.pfxFile).canonicalPath,
            "DEVIMPACT_SIGNTOOL" to signTool.absolutePath,
            "DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()) { it.canonicalPath }
        ))
        result.second.lineSequence().forEach(onOutput)
        require(result.first == 0) { "Windows signing/verification failed (exit ${result.first}): ${result.second}" }
    }

    private fun locateSignTool(): File? {
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .map { File(it, "signtool.exe") }.firstOrNull { it.isFile }?.let { return it }
        val roots = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Windows Kits/10/bin") },
            System.getenv("ProgramFiles")?.let { File(it, "Windows Kits/10/bin") }
        ).filterNotNull()
        return roots.flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory }.sortedDescending() }
            .mapNotNull { version -> listOf(File(version, "x64/signtool.exe"), File(version, "x86/signtool.exe")).firstOrNull { it.isFile } }
            .firstOrNull()
    }

    private fun runPowerShell(script: String, environment: Map<String, String>): Pair<Int, String> {
        val temp = File.createTempFile("devimpact-sign-", ".ps1")
        return try {
            temp.writeText(script, Charsets.UTF_8)
            val builder = ProcessBuilder(
                "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-File", temp.absolutePath
            ).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor() to output
        } finally {
            temp.delete()
        }
    }
}

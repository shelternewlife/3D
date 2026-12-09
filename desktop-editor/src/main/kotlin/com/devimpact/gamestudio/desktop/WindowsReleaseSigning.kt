package com.devimpact.gamestudio.desktop

import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Properties

data class WindowsSigningProfile(
 val pfxFile:String="", val publisherName:String="", val organizationalUnit:String="", val organization:String="",
 val city:String="", val state:String="", val countryCode:String="", val validityYears:Int=3
)
data class WindowsSigningCredentials(val profile:WindowsSigningProfile,val password:String)

object WindowsReleaseSigning {
 private fun windows()=System.getProperty("os.name").startsWith("Windows",true)
 fun loadProfile(project:File?):WindowsSigningProfile {
  if(project==null)return WindowsSigningProfile()
  val p=Properties(); File(project,".devimpact/settings.properties").takeIf{it.isFile}?.inputStream()?.use(p::load)
  return WindowsSigningProfile(p.getProperty("windows.signing.pfxFile",""),p.getProperty("windows.signing.publisherName",""),p.getProperty("windows.signing.organizationalUnit",""),p.getProperty("windows.signing.organization",""),p.getProperty("windows.signing.city",""),p.getProperty("windows.signing.state",""),p.getProperty("windows.signing.countryCode",""),p.getProperty("windows.signing.validityYears","3").toIntOrNull()?:3)
 }
 private fun validate(p:WindowsSigningProfile){
  require(p.pfxFile.endsWith(".pfx",true)||p.pfxFile.endsWith(".p12",true)){"Choose a .pfx or .p12 certificate file."}
  require(p.publisherName.isNotBlank()){"Publisher / certificate subject name is required."}
  require(p.validityYears in 1..10){"Self-signed certificate validity must be 1–10 years."}
  require(p.countryCode.matches(Regex("[A-Za-z]{2}"))){"Country must be a two-letter ISO code."}
 }
 fun saveProfile(project:File?,p:WindowsSigningProfile){
  requireNotNull(project){"Open a game project before configuring Windows signing."};validate(p)
  val f=File(project,".devimpact/settings.properties");val props=Properties()
  if(f.isFile)f.inputStream().use(props::load)
  props.setProperty("windows.signing.pfxFile",File(p.pfxFile).canonicalPath)
  props.setProperty("windows.signing.publisherName",p.publisherName.trim())
  props.setProperty("windows.signing.organizationalUnit",p.organizationalUnit.trim())
  props.setProperty("windows.signing.organization",p.organization.trim())
  props.setProperty("windows.signing.city",p.city.trim());props.setProperty("windows.signing.state",p.state.trim())
  props.setProperty("windows.signing.countryCode",p.countryCode.uppercase());props.setProperty("windows.signing.validityYears",p.validityYears.toString())
  require(f.parentFile.exists()||f.parentFile.mkdirs()){"Cannot create project settings folder."}
  props.store(f.outputStream(),"Windows signing profile; certificate passwords are never stored")
 }
 fun verifyPfx(c:WindowsSigningCredentials):X509Certificate{
  validate(c.profile);val f=File(c.profile.pfxFile).canonicalFile;require(f.isFile){"PFX/P12 file does not exist: ${'"}
  val ks=KeyStore.getInstance("PKCS12");f.inputStream().use{ks.load(it,c.password.toCharArray())}
  val alias=ks.aliases().toList().firstOrNull{ks.isKeyEntry(it)&&ks.getKey(it,c.password.toCharArray()) is PrivateKey}?:error("PFX/P12 has no accessible private key.")
  val cert=ks.getCertificate(alias) as? X509Certificate?:error("PFX/P12 has no X.509 certificate.")
  cert.checkValidity();require(cert.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.3")==true){"Certificate is missing the Code Signing EKU."}
  return cert
 }
 fun createSelfSigned(p:WindowsSigningProfile,password:String):String{
  validate(p);require(password.length>=8){"PFX password must contain at least 8 characters."}
  require(windows()){"Creating a Windows Authenticode certificate requires Windows PowerShell."}
  val target=File(p.pfxFile).canonicalFile;require(!target.exists()){"Certificate file already exists; choose another path."}
  require(target.parentFile.exists()||target.parentFile.mkdirs()){"Cannot create certificate directory."}
  val dn=buildList{add("CN="+p.publisherName.trim());if(p.organizationalUnit.isNotBlank())add("OU="+p.organizationalUnit.trim());if(p.organization.isNotBlank())add("O="+p.organization.trim());if(p.city.isNotBlank())add("L="+p.city.trim());if(p.state.isNotBlank())add("S="+p.state.trim());add("C="+p.countryCode.uppercase())}.joinToString(", ")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}cert}=New-SelfSignedCertificate -Type CodeSigningCert -Subject ${ '$'}env}:DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${ '$'}env}:DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${ '$'}cert} -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)))
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}f"}
  val ks=KeyStore.getInstance("PKCS12");f.inputStream().use{ks.load(it,c.password.toCharArray())}
  val alias=ks.aliases().toList().firstOrNull{ks.isKeyEntry(it)&&ks.getKey(it,c.password.toCharArray()) is PrivateKey}?:error("PFX/P12 has no accessible private key.")
  val cert=ks.getCertificate(alias) as? X509Certificate?:error("PFX/P12 has no X.509 certificate.")
  cert.checkValidity();require(cert.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.3")==true){"Certificate is missing the Code Signing EKU."}
  return cert
 }
 fun createSelfSigned(p:WindowsSigningProfile,password:String):String{
  validate(p);require(password.length>=8){"PFX password must contain at least 8 characters."}
  require(windows()){"Creating a Windows Authenticode certificate requires Windows PowerShell."}
  val target=File(p.pfxFile).canonicalFile;require(!target.exists()){"Certificate file already exists; choose another path."}
  require(target.parentFile.exists()||target.parentFile.mkdirs()){"Cannot create certificate directory."}
  val dn=buildList{add("CN="+p.publisherName.trim());if(p.organizationalUnit.isNotBlank())add("OU="+p.organizationalUnit.trim());if(p.organization.isNotBlank())add("O="+p.organization.trim());if(p.city.isNotBlank())add("L="+p.city.trim());if(p.state.isNotBlank())add("S="+p.state.trim());add("C="+p.countryCode.uppercase())}.joinToString(", ")
  val script="""
   ${'='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}cert}=New-SelfSignedCertificate -Type CodeSigningCert -Subject ${ '$'}env}:DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${ '$'}env}:DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${ '$'}cert} -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}ErrorActionPreference='Stop'
   ${'=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}cert}=New-SelfSignedCertificate -Type CodeSigningCert -Subject ${ '$'}env}:DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${ '$'}env}:DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${ '$'}cert} -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}secure=ConvertTo-SecureString ${':DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}cert}=New-SelfSignedCertificate -Type CodeSigningCert -Subject ${ '$'}env}:DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${ '$'}env}:DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${ '$'}cert} -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${'=New-SelfSignedCertificate -Type CodeSigningCert -Subject ${ '$'}env}:DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${ '$'}env}:DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${ '$'}cert} -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}cert=New-SelfSignedCertificate -Type CodeSigningCert -Subject ${':DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${ '$'}env}:DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${ '$'}cert} -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_CERT_SUBJECT -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears([int]${':DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${ '$'}cert} -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_CERT_YEARS)
   try { Export-PfxCertificate -Cert ${' -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}cert -FilePath ${':DEVIMPACT_PFX_PATH -Password ${ '$'}secure} | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_PFX_PATH -Password ${' | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}cert}.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}secure | Out-Null }
   finally { Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${'.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${ '$'}ErrorActionPreference}='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}cert.Thumbprint) -Force -ErrorAction SilentlyContinue }
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to password,"DEVIMPACT_CERT_SUBJECT" to dn,"DEVIMPACT_CERT_YEARS" to p.validityYears.toString(),"DEVIMPACT_PFX_PATH" to target.absolutePath)
  require(r.first==0&&target.isFile){target.delete();"PowerShell certificate creation failed (exit ${r.first}): ${r.second}"}
  verifyPfx(WindowsSigningCredentials(p,password));return target.absolutePath
 }
 fun signAndVerify(artifacts:List<File>,c:WindowsSigningCredentials,onOutput:(String)->Unit={}){
  require(windows()){"Windows Authenticode signing requires Windows and the Windows SDK SignTool."};verifyPfx(c)
  val files=artifacts.filter{it.isFile&&it.extension.lowercase() in setOf("exe","msi")}
  require(files.isNotEmpty()){"Packaging produced no EXE/MSI files to sign."}
  val tool=locateSignTool()?:error("signtool.exe not found. Install Windows SDK → Signing Tools for Desktop Apps.")
  val script="""
   ${'='Stop'
   ${ '$'}secure}=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}ErrorActionPreference='Stop'
   ${'=ConvertTo-SecureString ${ '$'}env}:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}secure=ConvertTo-SecureString ${':DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${ '$'}certs}=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_PFX_PASSWORD -AsPlainText -Force
   ${'=Import-PfxCertificate -FilePath ${ '$'}env}:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}certs=Import-PfxCertificate -FilePath ${':DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${ '$'}secure}
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_PFX_PATH -CertStoreLocation 'Cert:\CurrentUser\My' -Password ${'
   if(-not ${ '$'}certs}){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}secure
   if(-not ${'){throw 'PFX import failed'}
   ${ '$'}thumb}=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}certs){throw 'PFX import failed'}
   ${'=${ '$'}certs}[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}thumb=${'[0].Thumbprint
   try {
    foreach(${ '$'}file} in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}certs[0].Thumbprint
   try {
    foreach(${' in (${ '$'}env}:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}file in (${':DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${ '$'}file})){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_SIGN_FILES -split [Environment]::NewLine)){
     if([string]::IsNullOrWhiteSpace(${')){continue}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}file)){continue}
     & ${':DEVIMPACT_SIGNTOOL sign /sha1 ${ '$'}thumb} /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_SIGNTOOL sign /sha1 ${' /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}thumb /s My /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 ${'
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}file
     if(${' -ne 0){throw "SignTool sign failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}LASTEXITCODE -ne 0){throw "SignTool sign failed: ${' (exit ${ '$'}LASTEXITCODE})"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}file (exit ${')"}
     & ${ '$'}env}:DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}LASTEXITCODE)"}
     & ${':DEVIMPACT_SIGNTOOL verify /pa /all /v ${ '$'}file}
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}env:DEVIMPACT_SIGNTOOL verify /pa /all /v ${'
     if(${ '$'}LASTEXITCODE} -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}file
     if(${' -ne 0){throw "SignTool verify failed: ${ '$'}file} (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}LASTEXITCODE -ne 0){throw "SignTool verify failed: ${' (exit ${ '$'}LASTEXITCODE})"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}file (exit ${')"}
     Write-Output ("SIGNED AND VERIFIED: "+${ '$'}file})
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}LASTEXITCODE)"}
     Write-Output ("SIGNED AND VERIFIED: "+${')
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${ '$'}thumb}) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}file)
    }
   } finally {Remove-Item -LiteralPath ("Cert:\CurrentUser\My\"+${') -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}
}thumb) -Force -ErrorAction SilentlyContinue}
  """.trimIndent()
  val r=runPowerShell(script,mapOf("DEVIMPACT_PFX_PASSWORD" to c.password,"DEVIMPACT_PFX_PATH" to File(c.profile.pfxFile).canonicalPath,"DEVIMPACT_SIGNTOOL" to tool.absolutePath,"DEVIMPACT_SIGN_FILES" to files.joinToString(System.lineSeparator()){it.canonicalPath}))
  r.second.lineSequence().forEach(onOutput);require(r.first==0){"Windows signing/verification failed (exit ${r.first}): ${r.second}"}
 }
 private fun locateSignTool():File?{
  System.getenv("PATH").orEmpty().split(File.pathSeparator).map{File(it,"signtool.exe")}.firstOrNull{it.isFile}?.let{return it}
  val roots=listOf(System.getenv("ProgramFiles(x86)")?.let{File(it,"Windows Kits/10/bin")},System.getenv("ProgramFiles")?.let{File(it,"Windows Kits/10/bin")}).filterNotNull()
  return roots.flatMap{it.listFiles().orEmpty().filter{d->d.isDirectory}.sortedDescending()}.mapNotNull{v->listOf(File(v,"x64/signtool.exe"),File(v,"x86/signtool.exe")).firstOrNull{it.isFile}}.firstOrNull()
 }
 private fun runPowerShell(script:String,env:Map<String,String>):Pair<Int,String>{
  val temp=File.createTempFile("devimpact-sign-",".ps1")
  return try{temp.writeText(script,Charsets.UTF_8);val pb=ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",temp.absolutePath).redirectErrorStream(true);pb.environment().putAll(env);val proc=pb.start();val out=proc.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};proc.waitFor() to out}finally{temp.delete()}
 }
}

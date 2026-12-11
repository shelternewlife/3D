package com.devimpact.gamestudio.desktop
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties
import java.util.UUID

internal data class ProjectVersion(val id:String,val name:String,val createdAtMillis:Long,val fileCount:Int,val totalBytes:Long)
internal enum class ProjectFileChangeKind { ADDED, MODIFIED, DELETED }
internal data class ProjectFileChange(val path:String,val kind:ProjectFileChangeKind,val beforeBytes:Long?,val afterBytes:Long?)
internal enum class ConflictResolution { KEEP_CURRENT, RESTORE_VERSION, KEEP_BOTH }
internal data class ProjectRestorePlan(val version:ProjectVersion,val changes:List<ProjectFileChange>,val conflicts:List<String>)
internal data class ProjectRestoreResult(val restoredFiles:Int,val deletedFiles:Int,val preservedConflicts:List<String>,val backupVersion:ProjectVersion,val restoredVersion:ProjectVersion)

internal class ProjectVersionControl(projectDirectory:File) {
    private val root=projectDirectory.canonicalFile
    private val history=File(root,".devimpact/versions")
    private data class Record(val hash:String,val size:Long)
    private data class Snapshot(val version:ProjectVersion,val records:Map<String,Record>)
    init { require(root.isDirectory && File(root,"specifications").isDirectory) { "Open a valid GPlatform project first." } }

    fun listVersions():List<ProjectVersion> = history.listFiles { f -> f.isDirectory && f.name.matches(Regex("[a-f0-9-]{20,40}")) }
        .orEmpty().mapNotNull { runCatching { readSnapshot(it.name).version }.getOrNull() }
        .sortedWith(compareBy<ProjectVersion> { it.createdAtMillis }.thenBy { it.id })
    fun ensureBaseline():ProjectVersion = listVersions().lastOrNull() ?: createSnapshot("Initial project baseline")

    fun createSnapshot(label:String):ProjectVersion {
        val records=scan()
        val latest=listVersions().lastOrNull()?.let { readSnapshot(it.id) }
        if(latest!=null && latest.records==records) return latest.version
        require(history.exists() || history.mkdirs()) { "Could not create project history folder." }
        val id=UUID.randomUUID().toString()
        val staging=File(history,".staging-$id")
        require(staging.mkdir()) { "Could not create snapshot staging folder." }
        try {
            records.forEach { (path,record) ->
                val source=resolve(path); val target=File(staging,"files/$path")
                require(target.parentFile.exists() || target.parentFile.mkdirs()) { "Could not create snapshot directory." }
                Files.copy(source.toPath(),target.toPath(),StandardCopyOption.COPY_ATTRIBUTES)
                require(hash(target)==record.hash) { "Snapshot verification failed: $path" }
            }
            writeManifest(File(staging,"manifest.properties"),records)
            val version=ProjectVersion(id,label.trim().take(100).ifBlank { "Revision" },System.currentTimeMillis(),records.size,records.values.sumOf { it.size })
            Properties().apply {
                setProperty("id",id); setProperty("name",version.name); setProperty("createdAtMillis",version.createdAtMillis.toString())
                setProperty("fileCount",version.fileCount.toString()); setProperty("totalBytes",version.totalBytes.toString())
            }.store(File(staging,"version.properties").outputStream(),"GPlatform revision")
            move(staging,File(history,id)); return version
        } catch(failure:Exception) {
            staging.deleteRecursively(); throw IllegalStateException("Snapshot failed: ${failure.message}",failure)
        }
    }

    fun compare(firstId:String,secondId:String)=diff(readSnapshot(firstId).records,readSnapshot(secondId).records)
    fun compareWithWorkingTree(id:String)=diff(readSnapshot(id).records,scan())

    fun textDiff(firstId:String,secondId:String,path:String):String =
        buildTextDiff(snapshotFile(firstId,path),snapshotFile(secondId,path),path)

    fun textDiffWithWorkingTree(id:String,path:String):String =
        buildTextDiff(snapshotFile(id,path),resolve(path),path)

    private fun snapshotFile(id:String,path:String):File {
        resolve(path)
        val filesRoot=File(File(history,id),"files").canonicalFile
        val file=File(filesRoot,path).canonicalFile
        require(file.toPath().startsWith(filesRoot.toPath())) { "Revision path escapes its files folder." }
        return file
    }

    private fun buildTextDiff(before:File,after:File,path:String):String {
        if((before.exists() && before.length()>1_000_000L) || (after.exists() && after.length()>1_000_000L))
            return "Text diff omitted: file exceeds the 1 MB preview limit.\n$path"
        val oldBytes=if(before.isFile) before.readBytes() else ByteArray(0)
        val newBytes=if(after.isFile) after.readBytes() else ByteArray(0)
        if(oldBytes.any { it==0.toByte() } || newBytes.any { it==0.toByte() })
            return "Binary file: SHA-256 and size comparison only.\n$path"
        fun decode(bytes:ByteArray):String? = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        val oldText=decode(oldBytes) ?: return "Non-UTF-8 file: SHA-256 and size comparison only.\n$path"
        val newText=decode(newBytes) ?: return "Non-UTF-8 file: SHA-256 and size comparison only.\n$path"
        val oldLines=oldText.split('\n')
        val newLines=newText.split('\n')
        if(oldLines.size>1200 || newLines.size>1200) return "Text diff omitted: file exceeds the 1,200-line limit.\n$path"
        val lcs=Array(oldLines.size+1) { IntArray(newLines.size+1) }
        for(i in oldLines.indices.reversed()) for(j in newLines.indices.reversed()) {
            lcs[i][j]=if(oldLines[i]==newLines[j]) 1+lcs[i+1][j+1] else maxOf(lcs[i+1][j],lcs[i][j+1])
        }
        val output=StringBuilder().appendLine("--- before").appendLine("+++ after")
        var i=0; var j=0; var emitted=0
        while(i<oldLines.size || j<newLines.size) {
            val line:String
            when {
                i<oldLines.size && j<newLines.size && oldLines[i]==newLines[j] -> {
                    line="  ${oldLines[i]}"; i++; j++
                }
                i<oldLines.size && (j>=newLines.size || lcs[i+1][j]>=lcs[i][j+1]) -> {
                    line="- ${oldLines[i]}"; i++
                }
                else -> { line="+ ${newLines[j]}"; j++ }
            }
            output.appendLine(line); emitted++
            if(emitted>=500 && (i<oldLines.size || j<newLines.size)) {
                output.appendLine("… diff truncated at 500 lines …"); break
            }
        }
        return output.toString()
    }

    fun analyzeRestore(id:String):ProjectRestorePlan {
        val target=readSnapshot(id)
        val baseline=listVersions().lastOrNull()?.let { readSnapshot(it.id).records }.orEmpty()
        val current=scan()
        val conflicts=(baseline.keys+target.records.keys).distinct().filter { path ->
            current[path]!=baseline[path] && target.records[path]!=current[path]
        }.sorted()
        return ProjectRestorePlan(target.version,diff(current,target.records),conflicts)
    }

    fun restore(id:String,resolution:ConflictResolution):ProjectRestoreResult {
        val plan=analyzeRestore(id)
        val baseline=listVersions().lastOrNull()?.let { readSnapshot(it.id).records }.orEmpty()
        val target=readSnapshot(id); val current=scan()
        val conflictSet=plan.conflicts.toSet()
        val backup=createSnapshot("Before restore: ${plan.version.name}")
        val preserved=mutableListOf<String>(); var restored=0; var deleted=0
        val conflictRoot=File(root,".devimpact/conflicts/${System.currentTimeMillis()}-${UUID.randomUUID()}")
        try {
            (baseline.keys+target.records.keys).distinct().sorted().forEach { path ->
                val conflict=path in conflictSet
                if(conflict && resolution==ConflictResolution.KEEP_CURRENT) { preserved+=path; return@forEach }
                if(conflict && resolution==ConflictResolution.KEEP_BOTH && current[path]!=null) {
                    val copy=File(conflictRoot,"$path.current")
                    require(copy.parentFile.exists() || copy.parentFile.mkdirs()) { "Could not preserve conflict: $path" }
                    Files.copy(resolve(path).toPath(),copy.toPath(),StandardCopyOption.COPY_ATTRIBUTES); preserved+=path
                }
                val record=target.records[path]
                if(record==null) {
                    val existing=resolve(path)
                    if(existing.exists()) { require(existing.isFile && existing.delete()) { "Could not delete $path" }; deleted++ }
                } else {
                    val source=snapshotFile(id,path)
                    require(source.isFile && !Files.isSymbolicLink(source.toPath()) && hash(source)==record.hash) { "Revision file is missing or corrupt: $path" }
                    val destination=resolve(path)
                    require(destination.parentFile.exists() || destination.parentFile.mkdirs()) { "Could not create folder for $path" }
                    val temp=File(destination.parentFile,".${destination.name}.${UUID.randomUUID()}.restore")
                    Files.copy(source.toPath(),temp.toPath(),StandardCopyOption.COPY_ATTRIBUTES)
                    require(hash(temp)==record.hash) { "Restore verification failed: $path" }
                    move(temp,destination); restored++
                }
            }
        } catch(failure:Exception) {
            throw IllegalStateException("Restore stopped. Pre-restore backup revision: ${backup.id}. Cause: ${failure.message}",failure)
        }
        val restoredVersion=createSnapshot("Restored: ${plan.version.name}")
        return ProjectRestoreResult(restored,deleted,preserved,backup,restoredVersion)
    }

    private fun scan():Map<String,Record> {
        val found=linkedMapOf<String,Record>()
        root.walkTopDown().onEnter { dir ->
            val rel=root.toPath().relativize(dir.toPath()).toString().replace(File.separatorChar,'/')
            rel.isEmpty() || !excluded(rel)
        }.forEach { file ->
            if(!file.isFile || Files.isSymbolicLink(file.toPath())) return@forEach
            val rel=root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar,'/')
            if(rel.isBlank() || excluded(rel)) return@forEach
            require(file.canonicalFile.toPath().startsWith(root.toPath())) { "Project file escapes root: $rel" }
            found[rel]=Record(hash(file),file.length())
        }
        return found.toSortedMap()
    }
    private fun excluded(path:String):Boolean {
        val parts=path.split('/')
        if(parts.firstOrNull()==".devimpact" && parts.getOrNull(1) in setOf("versions","conflicts")) return true
        return parts.any { it in setOf(".git",".gradle",".kotlin","node_modules",".idea","build","out") }
    }
    private fun resolve(path:String):File {
        require(path.isNotBlank() && !path.startsWith('/') && !path.contains(92.toChar())) { "Invalid relative path." }
        val file=File(root,path).canonicalFile
        require(file!=root && file.toPath().startsWith(root.toPath())) { "Path escapes project root: $path" }
        return file
    }
    private fun readSnapshot(id:String):Snapshot {
        require(id.matches(Regex("[a-f0-9-]{20,40}"))) { "Invalid revision ID." }
        val dir=File(history,id).canonicalFile
        require(dir.toPath().startsWith(history.canonicalFile.toPath()) && dir.isDirectory) { "Revision not found: $id" }
        val meta=Properties().apply { File(dir,"version.properties").inputStream().use(::load) }
        val version=ProjectVersion(meta.getProperty("id")?:id,meta.getProperty("name")?:"Revision",
            meta.getProperty("createdAtMillis")?.toLongOrNull()?:0L,meta.getProperty("fileCount")?.toIntOrNull()?:0,
            meta.getProperty("totalBytes")?.toLongOrNull()?:0L)
        require(version.id==id) { "Revision metadata mismatch." }
        return Snapshot(version,readManifest(File(dir,"manifest.properties")))
    }
    private fun writeManifest(file:File,records:Map<String,Record>) {
        val p=Properties()
        records.forEach { (path,r) ->
            val key=Base64.getUrlEncoder().withoutPadding().encodeToString(path.toByteArray(Charsets.UTF_8))
            p.setProperty("$key.sha",r.hash); p.setProperty("$key.size",r.size.toString())
        }
        p.store(file.outputStream(),"SHA-256 project manifest")
    }
    private fun readManifest(file:File):Map<String,Record> {
        val p=Properties().apply { file.inputStream().use(::load) }
        return p.stringPropertyNames().filter { it.endsWith(".sha") }.associate { key ->
            val encoded=key.removeSuffix(".sha")
            val path=String(Base64.getUrlDecoder().decode(encoded),Charsets.UTF_8)
            require(path.isNotBlank() && !path.startsWith('/') && path.split('/').none { it.isBlank() || it=="." || it==".." } &&
                !path.contains(92.toChar())) { "Unsafe path in revision manifest." }
            path to Record(p.getProperty(key),p.getProperty("$encoded.size")?.toLongOrNull()?:-1L)
        }
    }
    private fun diff(a:Map<String,Record>,b:Map<String,Record>):List<ProjectFileChange> =
        (a.keys+b.keys).distinct().mapNotNull { path ->
            val before=a[path]; val after=b[path]
            when { before==after -> null; before==null -> ProjectFileChange(path,ProjectFileChangeKind.ADDED,null,after?.size)
                after==null -> ProjectFileChange(path,ProjectFileChangeKind.DELETED,before.size,null)
                else -> ProjectFileChange(path,ProjectFileChangeKind.MODIFIED,before.size,after.size) }
        }.sortedBy { it.path }
    private fun hash(file:File):String {
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer=ByteArray(DEFAULT_BUFFER_SIZE)
            while(true) { val count=input.read(buffer); if(count<0) break; digest.update(buffer,0,count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun move(source:File,destination:File) {
        try { Files.move(source.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING) }
        catch(_:java.nio.file.AtomicMoveNotSupportedException) { Files.move(source.toPath(),destination.toPath(),StandardCopyOption.REPLACE_EXISTING) }
    }
}

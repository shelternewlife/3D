package com.devimpact.gamestudio.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object ProjectFileOperations {
    fun importFiles(project: File, files: List<File>): List<File> {
        val projectRoot = project.canonicalFile
        require(projectRoot.isDirectory && File(projectRoot, "specifications").isDirectory) {
            "Open a valid DevImpact 3D project before importing files."
        }
        require(files.isNotEmpty()) { "Select at least one file to import." }

        val sources = files.map { it.canonicalFile }.distinctBy { it.path }
        sources.forEach { source ->
            require(source.isFile && source.canRead()) { "The selected item is not a readable file: ${source.name}" }
        }

        val destination = File(projectRoot, "assets/imported")
        require(destination.exists() || destination.mkdirs()) { "Could not create the imported assets folder." }
        val canonicalDestination = destination.canonicalFile
        val staging = File(canonicalDestination, ".import-staging-${java.util.UUID.randomUUID()}")
        require(staging.mkdir()) { "Could not create a temporary import workspace." }
        val committed = mutableListOf<File>()

        try {
            // Copy into a private staging directory first. A failed batch never leaves
            // a half-imported set of files in the user's project.
            val stagedFiles = sources.mapIndexed { index, source ->
                val staged = File(staging, "${index}-${source.name}")
                Files.copy(source.toPath(), staged.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
                require(staged.isFile && staged.length() == source.length()) {
                    "Import verification failed for ${source.name}."
                }
                source to staged
            }

            val reservedNames = canonicalDestination.list()?.toMutableSet() ?: mutableSetOf()
            val targets = stagedFiles.map { (source, _) ->
                var name = source.name
                var suffix = 2
                while (name in reservedNames) {
                    val extension = source.extension
                    val base = source.nameWithoutExtension
                    name = "${base}-${suffix}" + if (extension.isBlank()) "" else ".${extension}"
                    suffix++
                }
                reservedNames += name
                File(canonicalDestination, name)
            }

            stagedFiles.zip(targets).forEach { (entry, target) ->
                val staged = entry.second
                try {
                    Files.move(staged.toPath(), target.toPath())
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    Files.copy(staged.toPath(), target.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
                    require(target.length() == entry.first.length()) {
                        "Final import verification failed for ${entry.first.name}."
                    }
                    Files.delete(staged.toPath())
                }
                require(target.isFile && target.length() == entry.first.length()) {
                    "Final import verification failed for ${entry.first.name}."
                }
                committed += target
            }
            return committed.toList()
        } catch (failure: Exception) {
            committed.forEach { runCatching { it.delete() } }
            throw IllegalStateException("Import batch was rolled back: ${failure.message}", failure)
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    fun copyProject(source: File, destination: File) {
        require(source.isDirectory && File(source, "specifications").isDirectory) {
            "The current folder is not a valid DevImpact 3D project."
        }
        require(destination.canonicalPath != source.canonicalPath &&
            !destination.canonicalPath.startsWith(source.canonicalPath + File.separator)) {
            "Save As destination must be outside the source project."
        }
        require(!destination.exists() || destination.list()?.isEmpty() == true) {
            "The Save As destination must be a new or empty folder."
        }
        require(destination.exists() || destination.mkdirs()) { "Could not create destination folder." }
        source.walkTopDown().filter { it.isFile }.forEach { file ->
            val relative = source.toPath().relativize(file.toPath())
            val target = destination.toPath().resolve(relative)
            Files.createDirectories(target.parent)
            Files.copy(file.toPath(), target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
        }
    }

    fun archiveProject(project: File, archive: File, packaged: Boolean) {
        val source = project.canonicalFile
        require(source.isDirectory && File(source, "specifications").isDirectory) {
            "Open a valid project before packaging it."
        }
        require(archive.extension.equals("zip", true)) { "Choose a .zip destination." }
        val target = archive.canonicalFile
        require(target != source && !target.toPath().startsWith(source.toPath())) {
            "The package archive must be outside the project folder."
        }
        require(!target.exists() || target.isFile) { "The package destination is not a regular file." }
        val parent = target.parentFile ?: error("Choose a valid package destination.")
        require(parent.isDirectory || parent.mkdirs()) { "Could not create the package destination folder." }
        val temporary = File.createTempFile(".${target.nameWithoutExtension}-", ".zip.tmp", parent)
        var fileCount = 0
        var totalBytes = 0L
        try {
            ZipOutputStream(temporary.outputStream().buffered()).use { zip ->
                source.walkTopDown().forEach { entry ->
                    val canonical = entry.canonicalFile
                    require(canonical.toPath().startsWith(source.toPath())) {
                        "Project contains a file or link outside its root: ${entry.name}"
                    }
                    if (entry.isDirectory) {
                        val relative = source.toPath().relativize(entry.toPath()).toString()
                        if (relative.isNotEmpty()) {
                            zip.putNextEntry(ZipEntry("${source.name}/${relative.replace(File.separatorChar, '/')}/"))
                            zip.closeEntry()
                        }
                    } else if (entry.isFile) {
                        val relative = source.toPath().relativize(entry.toPath()).toString()
                            .replace(File.separatorChar, '/')
                        zip.putNextEntry(ZipEntry("${source.name}/$relative"))
                        entry.inputStream().buffered().use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                zip.write(buffer, 0, read)
                                totalBytes += read
                            }
                        }
                        zip.closeEntry()
                        fileCount++
                    }
                }
                if (packaged) {
                    zip.putNextEntry(ZipEntry("${source.name}/PACKAGE-INFO.txt"))
                    val info = buildString {
                        appendLine("DevImpact 3D packaged project")
                        appendLine("Project: ${source.name}")
                        appendLine("Files: $fileCount")
                        appendLine("Uncompressed bytes: $totalBytes")
                        appendLine("Archive format: ZIP")
                        appendLine("This archive contains the project data, not a compiled game executable.")
                    }
                    zip.write(info.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            require(temporary.isFile && temporary.length() > 0L) { "The package archive is empty." }
            java.util.zip.ZipFile(temporary).use { check ->
                val entries = check.entries()
                var verifiedFiles = 0
                while (entries.hasMoreElements()) {
                    val item = entries.nextElement()
                    if (!item.isDirectory) {
                        check.getInputStream(item).use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (input.read(buffer) >= 0) Unit
                        }
                        verifiedFiles++
                    }
                }
                require(verifiedFiles >= fileCount + if (packaged) 1 else 0) {
                    "Package verification failed: one or more project files are missing."
                }
            }
            try {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            require(target.isFile && target.length() > 0L) { "The verified package archive was not saved." }
        } catch (failure: Exception) {
            temporary.delete()
            throw IllegalStateException("Project packaging failed; the destination archive was not replaced: ${failure.message}", failure)
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    /**
     * Exports the saved game data together with the actual platform source projects
     * shipped by this DevImpact 3D Studio checkout. Each supported platform is
     * isolated so Android Studio and desktop projects can be opened independently.
     */
    fun exportProjectBundle(project: File, sourceRoot: File?, destination: File): List<File> {
        val source = project.canonicalFile
        require(source.isDirectory && File(source, "specifications").isDirectory) {
            "Save a valid DevImpact 3D project before exporting."
        }
        val target = destination.canonicalFile
        require(target != source && !target.toPath().startsWith(source.toPath())) {
            "Choose an export destination outside the game project folder."
        }
        require(!target.exists() || target.list()?.isEmpty() == true) {
            "The export destination must be a new or empty folder."
        }
        require(target.exists() || target.mkdirs()) { "Could not create the export destination." }

        val exported = mutableListOf<File>()
        try {
            // The editable game project is the guaranteed export. Platform source
            // projects are an optional addition when this is a source checkout.
            val gameData = File(target, "Game-Project")
            copyProject(source, gameData)
            exported += gameData

            val usableSource = sourceRoot?.canonicalFile?.takeIf { root ->
                File(root, "settings.gradle.kts").isFile &&
                    File(root, "android-game/build.gradle.kts").isFile &&
                    File(root, "desktop-editor/build.gradle.kts").isFile &&
                    File(root, "game-core/build.gradle.kts").isFile
            }

            if (usableSource != null) {
                fun copyEntries(platformFolder: File, relativePaths: List<String>) {
                    require(platformFolder.exists() || platformFolder.mkdirs()) {
                        "Could not create ${platformFolder.name}."
                    }
                    relativePaths.forEach { relative ->
                        val from = File(usableSource, relative)
                        require(from.exists()) { "Required platform source is missing: $relative" }
                        val to = File(platformFolder, relative)
                        if (from.isDirectory) copyDirectoryFiltered(from, to)
                        else {
                            Files.createDirectories(to.parentFile.toPath())
                            Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
                        }
                    }
                    copyProject(source, File(platformFolder, "Game-Data"))
                    exported += platformFolder
                }

                val common = listOf("settings.gradle.kts", "build.gradle.kts", "gradle.properties")
                    .filter { File(usableSource, it).exists() }
                val wrapper = listOf("gradlew", "gradlew.bat", "gradle/wrapper")
                    .filter { File(usableSource, it).exists() }
                copyEntries(File(target, "Android-Studio"), common + wrapper + listOf("android-game", "desktop-editor", "game-core"))
                copyEntries(File(target, "Windows-Desktop"), common + wrapper + listOf("android-game", "desktop-editor", "game-core"))
                copyEntries(File(target, "Linux-Desktop"), common + wrapper + listOf("desktop-editor", "game-core"))
            }

            val readme = buildString {
                appendLine("DevImpact 3D Studio project export")
                appendLine()
                appendLine("Game project data: Game-Project/")
                appendLine("This folder contains the editable project specifications, scenes, assets and settings.")
                if (usableSource != null) {
                    appendLine("Android Studio source project: Android-Studio/")
                    appendLine("Windows desktop source project: Windows-Desktop/")
                    appendLine("Linux desktop source project: Linux-Desktop/")
                    appendLine()
                    appendLine("Each platform folder includes a Game-Data copy of this game's saved project.")
                    appendLine("Open a platform folder independently in Android Studio or a compatible Gradle/JDK environment.")
                } else {
                    appendLine()
                    appendLine("Platform source folders were not included because the DevImpact 3D source checkout was not available.")
                    appendLine("The complete editable game project is still included above.")
                }
                appendLine()
                appendLine("A Web runtime export is not included because this Studio version does not currently provide a Web runtime target.")
            }
            File(target, "EXPORT-README.txt").writeText(readme, Charsets.UTF_8)
            exported += target
            return exported
        } catch (failure: Exception) {
            runCatching { target.deleteRecursively() }
            throw IllegalStateException("Project export failed and the incomplete export folder was removed: ${failure.message}", failure)
        }
    }

    private fun copyDirectoryFiltered(source: File, destination: File) {
        require(source.isDirectory) { "Expected a source directory: ${source.path}" }
        source.walkTopDown().forEach { entry ->
            val relative = source.toPath().relativize(entry.toPath())
            val parts = relative.map { it.toString() }
            if (parts.any { it == ".git" || it == ".gradle" || it == "build" || it == ".kotlin" }) {
                if (entry.isDirectory) return@forEach
                return@forEach
            }
            val target = destination.toPath().resolve(relative)
            if (entry.isDirectory) Files.createDirectories(target)
            else {
                Files.createDirectories(target.parent)
                Files.copy(entry.toPath(), target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            }
        }
    }

    fun saveSettings(project: File, displayName: String, description: String) {
        require(project.isDirectory) { "Open a project before editing its settings." }
        val settings = Properties().apply {
            setProperty("project.name", displayName.trim().ifBlank { project.name })
            setProperty("project.description", description.trim())
        }
        File(project, ".devimpact/project.properties").apply {
            parentFile.mkdirs()
            outputStream().use { settings.store(it, "DevImpact 3D project settings") }
        }
    }

    fun readSettings(project: File): Pair<String, String> {
        val file = File(project, ".devimpact/project.properties")
        if (!file.isFile) return project.name to ""
        val settings = Properties().apply { file.inputStream().use(::load) }
        return settings.getProperty("project.name", project.name) to settings.getProperty("project.description", "")
    }
}

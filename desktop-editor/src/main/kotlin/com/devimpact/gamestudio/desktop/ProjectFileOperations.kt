package com.devimpact.gamestudio.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object ProjectFileOperations {
    fun importFiles(project: File, files: List<File>): List<File> {
        require(project.isDirectory) { "Open a project before importing files." }
        val destination = File(project, "assets/imported")
        require(destination.exists() || destination.mkdirs()) { "Could not create the imported assets folder." }
        return files.map { source ->
            require(source.isFile) { "Not a regular file: ${source.name}" }
            var target = File(destination, source.name)
            var index = 2
            while (target.exists()) {
                target = File(destination, "${source.nameWithoutExtension}-${index}" +
                    if (source.extension.isBlank()) "" else ".${source.extension}")
                index++
            }
            Files.copy(source.toPath(), target.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
            target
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
        require(project.isDirectory && File(project, "specifications").isDirectory) {
            "Open a valid project before exporting or packaging it."
        }
        require(archive.extension.equals("zip", true)) { "Choose a .zip destination." }
        require(archive.canonicalFile != project.canonicalFile &&
            !archive.canonicalPath.startsWith(project.canonicalPath + File.separator)) {
            "The archive must be outside the project folder."
        }
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            project.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = project.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                zip.putNextEntry(ZipEntry("${project.name}/${relative}"))
                file.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            if (packaged) {
                zip.putNextEntry(ZipEntry("${project.name}/PACKAGE-INFO.txt"))
                zip.write(("DevImpact 3D packaged project\nProject: ${project.name}\n").toByteArray(Charsets.UTF_8))
                zip.closeEntry()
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

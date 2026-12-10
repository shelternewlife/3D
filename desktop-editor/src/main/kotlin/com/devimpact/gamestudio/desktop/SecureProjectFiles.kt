package com.devimpact.gamestudio.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission

/** Project-root sandbox. Rejects traversal and symlink components before every file operation. */
internal class SecureProjectFiles(root: File) {
    private val rootPath = root.toPath().toRealPath()

    private fun resolve(relativePath: String): java.nio.file.Path {
        require(relativePath.isNotBlank() && !relativePath.contains('\\') || relativePath.isNotBlank()) {
            "A project-relative path is required."
        }
        val relative = java.nio.file.Paths.get(relativePath)
        require(!relative.isAbsolute && relative.none { it.toString() == ".." }) { "Path traversal is not allowed." }
        val target = rootPath.resolve(relative).normalize()
        require(target.startsWith(rootPath)) { "Path escapes the project root." }
        var current = rootPath
        for (part in rootPath.relativize(target)) {
            current = current.resolve(part)
            require(!Files.isSymbolicLink(current)) { "Symbolic links are not allowed inside protected project paths." }
        }
        return target
    }

    fun read(relativePath: String): ByteArray {
        val path = resolve(relativePath)
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.isReadable(path)) { "Protected file is not readable." }
        return Files.readAllBytes(path)
    }

    fun write(relativePath: String, bytes: ByteArray) {
        require(bytes.isNotEmpty())
        val path = resolve(relativePath)
        val parent = path.parent ?: error("File has no parent directory.")
        Files.createDirectories(parent)
        resolve(relativePath)
        val temporary = Files.createTempFile(parent, ".secure-", ".tmp")
        try {
            Files.write(temporary, bytes)
            setOwnerOnly(temporary)
            try { Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
            }
            setOwnerOnly(path)
        } finally { Files.deleteIfExists(temporary) }
    }

    fun delete(relativePath: String): Boolean {
        val path = resolve(relativePath)
        return Files.deleteIfExists(path)
    }

    private fun setOwnerOnly(path: java.nio.file.Path) {
        try {
            Files.setPosixFilePermissions(path, setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
        } catch (_: UnsupportedOperationException) {
            // Windows ACLs are inherited from the project directory; callers should provision that directory securely.
        }
    }
}

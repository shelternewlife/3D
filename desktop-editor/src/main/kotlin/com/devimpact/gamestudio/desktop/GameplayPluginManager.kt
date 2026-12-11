package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.GameplayPlugin
import com.devimpact.gamestudio.core.GameplayPluginContext
import java.io.Closeable
import java.io.File
import java.net.URLClassLoader
import java.util.ServiceLoader
import java.util.jar.JarFile
import java.util.concurrent.ConcurrentHashMap

data class ManagedPlugin(
    val id: String,
    val version: String,
    val apiVersion: String,
    val jar: File,
    val loaded: Boolean,
    val compatible: Boolean,
    val message: String
)

/**
 * Project-scoped plugin installation and lifecycle manager.
 * JAR plugins execute with the editor process permissions; only install trusted code.
 */
internal class GameplayPluginManager(
    private val projectDirectory: File,
    private val hostVersion: String = "1.0.0",
    private val hostApiVersion: String = "1.0.0",
    private val log: (String) -> Unit = {}
) : Closeable {
    private data class Loaded(val plugin: GameplayPlugin, val loader: URLClassLoader, val jar: File)
    private val directory = File(projectDirectory, "plugins")
    private val loaded = linkedMapOf<String, Loaded>()
    private data class RegisteredApi(val ownerId: String, val function: (List<Double>) -> Double)
    private val registeredApis = linkedMapOf<String, RegisteredApi>()

    fun install(source: File): File {
        require(source.isFile && source.extension.equals("jar", true)) { "Choose a plugin JAR file." }
        JarFile(source).use { jar ->
            require(jar.entries().asSequence().any { it.name == "META-INF/services/com.devimpact.gamestudio.core.GameplayPlugin" }) {
                "JAR does not declare a GameplayPlugin service provider."
            }
        }
        require(directory.exists() || directory.mkdirs()) { "Cannot create project plugins directory." }
        val target = File(directory, source.name).canonicalFile
        require(target.parentFile == directory.canonicalFile) { "Invalid plugin destination." }
        source.copyTo(target, overwrite = true)
        return target
    }

    @Synchronized
    fun load(jar: File): List<ManagedPlugin> {
        require(jar.canonicalFile.parentFile == directory.canonicalFile && jar.isFile) {
            "Plugin must be installed in this project's plugins directory."
        }
        val loader = URLClassLoader(arrayOf(jar.toURI().toURL()), GameplayPlugin::class.java.classLoader)
        try {
            val providers = ServiceLoader.load(GameplayPlugin::class.java, loader).toList()
            require(providers.isNotEmpty()) { "No GameplayPlugin provider found." }
            providers.forEach { plugin ->
                val d = plugin.descriptor
                val maximumHostVersion = d.maximumHostVersion
                require(isCompatible(d.apiVersion, hostApiVersion) &&
                    isCompatible(hostVersion, d.minimumHostVersion) &&
                    (maximumHostVersion == null || isCompatible(maximumHostVersion, hostVersion))) {
                    "Plugin ${d.id} is incompatible with host $hostVersion / API $hostApiVersion."
                }
                require(d.id !in loaded) { "Plugin ${d.id} is already loaded." }
                val context = GameplayPluginContext(hostVersion, { name, fn ->
                    require(name !in registeredApis) { "Gameplay API already registered: $name" }
                    registeredApis[name] = RegisteredApi(d.id, fn)
                }, log)
                plugin.onLoad(context)
                loaded[d.id] = Loaded(plugin, loader, jar)
                log("Loaded plugin ${d.id} ${d.version}")
            }
        } catch (failure: Throwable) {
            providersUnload(loader)
            runCatching { loader.close() }
            throw failure
        }
        GameplayPluginManagerRegistry.markChanged()
        return list()
    }

    @Synchronized
    fun unload(pluginId: String): Boolean {
        val entry = loaded.remove(pluginId) ?: return false
        runCatching { entry.plugin.onUnload() }.onFailure { log("Plugin unload failed: ${it.message}") }
        registeredApis.entries.removeAll { it.value.ownerId == pluginId }
        if (loaded.values.none { it.loader === entry.loader }) entry.loader.close()
        GameplayPluginManagerRegistry.markChanged()
        return true
    }

    fun list(): List<ManagedPlugin> {
        val installed = if (directory.isDirectory) directory.listFiles { f -> f.isFile && f.extension.equals("jar", true) }?.toList().orEmpty() else emptyList()
        return installed.map { jar ->
            val active = loaded.values.firstOrNull { it.jar == jar }
            val descriptor = active?.plugin?.descriptor
            ManagedPlugin(
                descriptor?.id ?: jar.nameWithoutExtension,
                descriptor?.version ?: "not loaded",
                descriptor?.apiVersion ?: "unknown",
                jar, active != null, active != null || inspectCompatibility(jar),
                if (active != null) "Loaded" else if (inspectCompatibility(jar)) "Installed; not loaded" else "Requires compatibility check by loading"
            )
        }
    }

    @Synchronized
    fun apiFunctions(): Set<String> = registeredApis.keys.toSet()

    @Synchronized
    fun apiBindings(): Map<String, (List<Double>) -> Double> = registeredApis.mapValues { it.value.function }

    fun invokeApi(name: String, arguments: List<Double>): Double =
        (registeredApis[name] ?: error("Unregistered gameplay API: $name")).function(arguments)

    override fun close() {
        loaded.keys.toList().forEach(::unload)
    }

    private fun inspectCompatibility(jar: File): Boolean = runCatching {
        URLClassLoader(arrayOf(jar.toURI().toURL()), GameplayPlugin::class.java.classLoader).use { loader ->
            ServiceLoader.load(GameplayPlugin::class.java, loader).all { plugin ->
                val d = plugin.descriptor
                val maximumHostVersion = d.maximumHostVersion
                isCompatible(d.apiVersion, hostApiVersion) &&
                    isCompatible(hostVersion, d.minimumHostVersion) &&
                    (maximumHostVersion == null || isCompatible(maximumHostVersion, hostVersion))
            }
        }
    }.getOrDefault(false)

    private fun providersUnload(loader: ClassLoader) {
        loaded.filterValues { it.loader === loader }.keys.toList().forEach(::unload)
    }

    private fun isCompatible(actual: String, required: String): Boolean {
        val a = actual.split(".").map { it.toInt() }
        val r = required.split(".").map { it.toInt() }
        return a[0] == r[0] && compare(a, r) >= 0
    }

    private fun compare(a: List<Int>, b: List<Int>): Int {
        for (i in 0..2) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return 0
    }
}


/** Keeps project plugin classloaders alive after the manager window is closed. */
internal object GameplayPluginManagerRegistry {
    private val managers = ConcurrentHashMap<String, GameplayPluginManager>()
    @Volatile private var activeProjectKey: String? = null
    @Volatile var revision: Long = 0L
        private set

    @Synchronized
    fun activate(projectDirectory: File) {
        val key = projectDirectory.canonicalPath
        managers.computeIfAbsent(key) { GameplayPluginManager(projectDirectory) { ConsoleLogStore.info("Plugins", it) } }
        if (activeProjectKey != key) {
            activeProjectKey = key
            revision++
        }
    }

    fun managerFor(projectDirectory: File): GameplayPluginManager {
        activate(projectDirectory)
        return managers.getValue(projectDirectory.canonicalPath)
    }

    fun apiBindings(): Map<String, (List<Double>) -> Double> =
        activeProjectKey?.let { managers[it]?.apiBindings() }.orEmpty()

    @Synchronized
    fun markChanged() { revision++ }

    @Synchronized
    fun closeProject(projectDirectory: File) {
        val key = projectDirectory.canonicalPath
        managers.remove(key)?.close()
        if (activeProjectKey == key) activeProjectKey = null
        revision++
    }
}

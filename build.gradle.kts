plugins {
 id("com.android.application") version "8.9.1" apply false
 id("org.jetbrains.kotlin.android") version "2.1.20" apply false
 id("org.jetbrains.kotlin.jvm") version "2.1.20" apply false
 id("org.jetbrains.kotlin.multiplatform") version "2.1.20" apply false
 id("org.jetbrains.compose") version "1.8.0" apply false
 id("org.jetbrains.kotlin.plugin.compose") version "2.1.20" apply false
 id("org.jetbrains.kotlin.plugin.serialization") version "2.1.20" apply false
 id("com.github.ben-manes.versions") version "0.52.0"
}


allprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}

// Resolve every resolvable project configuration so --write-locks can persist
// a complete lock state for the configurations used by this multi-module build.
tasks.register("resolveAndLockAll") {
    doFirst {
        project.rootProject.allprojects.forEach { targetProject ->
            targetProject.configurations
                .filter { it.isCanBeResolved }
                .forEach { it.resolve() }
        }
    }
}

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

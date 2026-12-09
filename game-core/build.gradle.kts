plugins { id("org.jetbrains.kotlin.jvm"); id("org.jetbrains.kotlin.plugin.serialization") }
kotlin { jvmToolchain(17) }
dependencies {
 implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
 implementation("com.badlogicgames.gdx:gdx:1.14.2")
 implementation("com.crashinvaders.basisu:basisu-wrapper:1.1.2")
 testImplementation("junit:junit:4.13.2")
}
tasks.test { useJUnit() }

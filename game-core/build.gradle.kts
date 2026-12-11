plugins { id("org.jetbrains.kotlin.jvm"); id("org.jetbrains.kotlin.plugin.serialization") }
kotlin {
    jvmToolchain(17)
    sourceSets {
        main {
            // Compile the same platform-neutral engine sources used by iOS.
            // Keeping the classes in this shared source root preserves the
            // existing game-core package/API for Android and Desktop consumers.
            kotlin.srcDir("../ios-runtime/src/commonMain/kotlin/com/devimpact/gamestudio/core")
        }
    }
}
dependencies {
 implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
 implementation("com.badlogicgames.gdx:gdx:1.14.2")
 implementation("com.crashinvaders.basisu:basisu-wrapper:1.1.2")
 testImplementation(kotlin("test-junit5"))
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
 testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.11.4")
}
tasks.test { useJUnitPlatform() }

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":game-core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")

    // LWJGLX provides the AWTGLCanvas / GLData integration used by the
    // embedded preview. Its published POM can propagate the unresolved
    // ${lwjgl.natives} classifier; exclude its LWJGL modules and declare
    // the exact compile/runtime artifacts below for this Windows build.
    implementation("org.lwjglx:lwjgl3-awt:0.2.4") {
        exclude(group = "org.lwjgl")
    }

    implementation("org.lwjgl:lwjgl:3.4.2")
    implementation("org.lwjgl:lwjgl-glfw:3.4.2")
    implementation("org.lwjgl:lwjgl-opengl:3.4.2")
    // JAWT bindings are a separate LWJGL module in 3.4.x; lwjgl3-awt references
    // org.lwjgl.system.jawt.JAWT, so the core lwjgl artifact alone is insufficient.
    implementation("org.lwjgl:lwjgl-jawt:3.4.2")
    runtimeOnly("com.crashinvaders.basisu:basisu-wrapper:1.1.2:natives-desktop")

    runtimeOnly("org.lwjgl:lwjgl:3.4.2:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-glfw:3.4.2:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-opengl:3.4.2:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl:3.4.2:natives-linux")
    runtimeOnly("org.lwjgl:lwjgl-glfw:3.4.2:natives-linux")
    runtimeOnly("org.lwjgl:lwjgl-opengl:3.4.2:natives-linux")
}

compose.desktop {
    application {
        mainClass = "com.devimpact.gamestudio.desktop.MainKt"
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi, org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe, org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb, org.jetbrains.compose.desktop.application.dsl.TargetFormat.Rpm)
            packageName = "GPlatform"
            packageVersion = providers.gradleProperty("devimpactVersion").orElse("0.1.0").get()
            // LWJGL 3.4.x uses sun.misc.Unsafe for its default MemoryUtil backend
            // on Java 17. jlink cannot infer this reflective dependency, so the
            // packaged runtime must explicitly include jdk.unsupported.
            modules("jdk.unsupported")
        }
    }
}

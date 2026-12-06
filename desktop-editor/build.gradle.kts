plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":game-core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    // Keep all LWJGL modules on the version expected by lwjgl3-awt.
    // AWTGLCanvas is supplied by LWJGLX, not by lwjgl-opengl itself.
    implementation("org.lwjglx:lwjgl3-awt:0.2.4")
    implementation("org.lwjgl:lwjgl:3.4.2")
    implementation("org.lwjgl:lwjgl-glfw:3.4.2")
    implementation("org.lwjgl:lwjgl-opengl:3.4.2")

    runtimeOnly("org.lwjgl:lwjgl:3.4.2:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-glfw:3.4.2:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-opengl:3.4.2:natives-windows")
}

compose.desktop {
    application {
        mainClass = "com.devimpact.gamestudio.desktop.MainKt"
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi, org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe)
            packageName = "DevImpact3DGameStudio"
            packageVersion = "0.1.0"
        }
    }
}

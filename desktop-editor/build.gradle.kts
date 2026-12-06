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
    implementation("org.lwjgl:lwjgl:3.3.6")
    implementation("org.lwjgl:lwjgl-glfw:3.3.6")
    implementation("org.lwjgl:lwjgl-opengl:3.3.6")
    runtimeOnly("org.lwjgl:lwjgl:3.3.6:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-glfw:3.3.6:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-opengl:3.3.6:natives-windows")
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

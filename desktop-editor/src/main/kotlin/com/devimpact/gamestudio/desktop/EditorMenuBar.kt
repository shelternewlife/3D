package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private data class EditorMenu(val title: String, val commands: List<String>)

private val editorMenus = listOf(
    EditorMenu("File", listOf("New Project", "Open Project", "Open Recent", "Save", "Save As", "Save All", "Import File", "Export Project", "Package Project", "Project Settings", "Close Project", "Exit")),
    EditorMenu("Edit", listOf("Undo", "Redo", "Cut", "Copy", "Paste", "Duplicate", "Delete", "Select All", "Find", "Replace", "Preferences", "Keyboard Shortcuts")),
    EditorMenu("View", listOf("Scene View", "Game View", "3D Viewport", "Hierarchy", "Inspector", "Project Browser", "Console", "Asset Browser", "Animation Timeline", "Full Screen", "Reset Layout")),
    EditorMenu("Project", listOf("Project Version History", "Project Settings", "Build Settings", "Input Settings", "Physics Settings", "Graphics Settings", "Audio Settings", "Quality Settings", "Platform Settings", "Project Validation", "Project Information")),
    EditorMenu("GameObject", listOf("Create Empty", "Create 3D Object", "Cube", "Sphere", "Plane", "Cylinder", "Capsule", "Create Camera", "Create Light", "Create Terrain", "Create Character", "Create Particle System", "Create Empty Parent")),
    EditorMenu("Creator", listOf("Character")),
    EditorMenu("Component", listOf("Add Component", "Transform", "Mesh Renderer", "Mesh Filter", "Material", "Collider", "Rigidbody", "Camera Component", "Light Component", "Audio Source", "Animator", "Script Component")),
    EditorMenu("Assets", listOf("Import Assets", "Create Material", "Create Texture", "Create Shader", "Create Script", "Create Animation", "Create Prefab", "Create Audio Asset", "Reimport All", "Asset Dependencies", "Asset Optimization")),
    EditorMenu("Scene", listOf("New Scene", "Open Scene", "Save Scene", "Save Scene As", "Duplicate Scene", "Scene Settings", "Lighting", "Environment", "Grid Settings", "Snap to Grid", "Frame Selected", "Frame All")),
    EditorMenu("Build", listOf("Build Game", "Build for Windows", "Build for Android", "Build for Linux", "Build for Web", "Build Configuration", "Clean Build", "Rebuild Project", "Export APK", "Export AAB", "Build Report")),
    EditorMenu("Run", listOf("Play", "Pause", "Stop", "Restart", "Open 3D Preview", "Game Simulation", "Debug Mode", "Performance Monitor", "Frame Rate Monitor", "Runtime Diagnostics")),
    EditorMenu("AdMob", listOf("AdMob Settings")),
    EditorMenu("Tools", listOf(
        "Military Command Center", "Military Field Equipment", "Field Operations & Surveillance", "Tool Manager", "Android Development Tools", "SDK Manager", "NDK Manager", "CMake Manager",
        "Asset Pipeline", "3D Model Inspector", "Mesh Tools", "UV Editor", "Material Editor", "Shader Editor",
        "Texture Tools", "Animation Tools", "Rigging Tools", "Weapon Workshop", "Terrain & Audio Workshop", "Gameplay Authoring Studio", "Skeletal Skinning Inspector", "Physics Debugger",
        "Collision Visualizer", "Scene Profiler", "Memory Profiler", "GPU Profiler", "CPU Profiler",
        "Render Diagnostics", "GLTF/GLB Inspector", "KTX2/BasisU Inspector", "Texture Compression",
        "Model Optimization", "Batch Asset Converter", "Project Validator", "Dependency Analyzer",
        "Log Viewer", "Crash Analyzer", "System Information", "Plugin Manager", "Reset Editor Cache"
    )),
    EditorMenu("Window", listOf("New Window", "Scene Window", "Game Window", "Inspector Window", "Console Window", "Profiler Window", "Asset Window", "Tile All Windows", "Cascade Windows", "Restore Default Windows")),
    EditorMenu("Help", listOf("Documentation", "Getting Started", "User Manual", "Keyboard Shortcuts", "API Reference", "Tutorials", "Report a Bug", "Send Feedback", "Check for Updates", "About GPlatform"))
)

@Composable
internal fun EditorMenuBar(onCommand: (String) -> Unit) {
    var expandedMenu by remember { mutableStateOf<String?>(null) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .background(Color(0xFF101010))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        editorMenus.forEachIndexed { index, menu ->
            Box {
                TextButton(
                    onClick = { if (menu.title == "AdMob") onCommand("AdMob Settings") else expandedMenu = if (expandedMenu == menu.title) null else menu.title },
                    modifier = Modifier.height(32.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(menu.title, color = Color.White)
                }
                DropdownMenu(
                    expanded = expandedMenu == menu.title,
                    onDismissRequest = { expandedMenu = null },
                    containerColor = Color(0xFF171717)
                ) {
                    menu.commands.forEach { command ->
                        DropdownMenuItem(
                            text = { Text(command, color = Color.White) },
                            onClick = {
                                expandedMenu = null
                                onCommand(command)
                            }
                        )
                    }
                }
            }
            if (index < editorMenus.lastIndex) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(16.dp)
                        .background(Color.White.copy(alpha = 0.48f))
                )
            }
        }
    }
}

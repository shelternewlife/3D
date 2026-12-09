# Native iOS Scene Runtime

A native iPhone/iPad rendering and media layer using SceneKit, its Metal-backed renderer and physics engine, and SceneKit audio backed by AVFoundation.

## Xcode integration

The desktop editor's Xcode export now copies this directory as the local `DevImpactNativeRuntime` Swift Package under `Packages/DevImpactNativeRuntime` and adds it as an actual `XCLocalSwiftPackageReference` / `DevImpactNativeRuntime` product dependency in the generated Xcode target.

The same target links the static Kotlin Multiplatform framework `DevImpactSharedEngine`. An Xcode pre-build phase invokes the matching Gradle framework-link task for the active iOS device or simulator architecture and copies the built framework into the generated project's `Frameworks` directory. The generated host imports both modules and uses the Swift-facing `IosGameSession` API to forward gestures and advance the authoritative shared engine from SceneKit's render loop.

Building requires macOS, Xcode/iOS SDK, and a working `gradle` command. The generated project retains a path to the source repository so its KMP framework can be rebuilt; keep that repository available at the recorded path. No paid service or third-party package is required.

Host example:

Kotlin shared source creates the manifest from the same scene graph used by Android/Desktop. The iOS bridge also forwards native touch actions to the existing shared endless-runner controller:

```kotlin
val manifestJson = IosSceneBridge().exportSceneManifest(scene)
```

Pass that string to the native runtime; copy any referenced audio/model files into the supplied asset root:

```swift
try runtime.loadManifest(json: manifestJson, assetRoot: projectAssetsURL)
```


```swift
let runtime = DevImpactSceneRuntime(frame: view.bounds)
view.addSubview(runtime.view)
try runtime.loadManifest(at: projectDirectory.appendingPathComponent("scene.json"))
runtime.onAction = { action in
    // Forward moveLeft/moveRight/jump/slide to the shared gameplay controller.
}
runtime.onCollision = { first, second, trigger in
    // Forward contact/trigger events to gameplay systems.
}
runtime.playAnimation(nodeId: "player")
runtime.playAudio(cue: "jump", on: "player")
runtime.setInputEnabled(true)
runtime.setAudioEnabled(true)
// SwiftUI host forwards scenePhase changes to runtime.setApplicationActive(...).
// Call runtime.dispose() when permanently tearing down the native view.
```

## Scene manifest

All paths are relative to the manifest. Imported native scene formats: SCN, DAE, USDZ and OBJ. Procedural primitives: cube, sphere, plane, capsule, cylinder. Materials use linear RGB arrays. Physics types: static, dynamic, kinematic. Keyframes interpolate position, Euler rotation in degrees, and scale. Audio is decoded by SceneKit/AVFoundation.

```json
{
  "gravity": [0, -9.81, 0],
  "assets": [
    {"id":"floorMesh","primitive":"cube","bounds":[12,0.3,12],
     "material":{"baseColor":[0.12,0.16,0.23],"metallic":0.05,"roughness":0.8}},
    {"id":"hero","file":"Assets/hero.usdz"}
  ],
  "nodes": [
    {"id":"floor","assetId":"floorMesh","transform":{"position":[0,-0.2,0]},
     "physics":{"type":"static"}},
    {"id":"player","assetId":"hero","transform":{"position":[0,1,0]},
     "physics":{"type":"dynamic","mass":1,"usesGravity":true},
     "animation":{"duration":1,"loop":true,"keyframes":[
       {"time":0,"position":[0,1,0]},
       {"time":0.5,"position":[0,1.15,0]},
       {"time":1,"position":[0,1,0]}
     ]}}
  ],
  "audio": [{"id":"jump","file":"Audio/jump.m4a","gain":0.8,"loop":false}]
}
```

## Implemented

- SceneKit GPU rendering, camera, directional and ambient lights.
- Loading SceneKit-compatible scene assets and creating procedural meshes.
- Physically based base-color, metalness, roughness and emissive materials.
- Node hierarchy, transforms and visibility.
- Keyframed transform animation, looping and one-shot playback.
- Rigid-body physics, gravity, collision masks and trigger/contact callbacks.
- Spatial/non-spatial audio cues, gain and looping.
- Gesture mapping to move-left, move-right, jump and slide callbacks, with minimum swipe distance and runtime input enable/disable.
- UIApplication active/inactive notifications and SwiftUI scenePhase integration; simulation pauses while inactive and resumes only when not manually paused.
- AVAudioSession ambient/mix-with-others setup, interruption and route-change handling, configurable audio enable/disable, and safe deactivation on background.
- Explicit runtime teardown removes observers, detaches renderer/physics delegates and stops the engine loop.
- Runtime transform/visibility changes, pause/resume and explicit errors.

## Boundaries

This package does not decode glTF/GLB directly. The existing desktop glTF importer is JVM/LWJGL-specific and is not linked here. Direct glTF/GLB import still needs a shared decoder and native Metal material/skin/morph integration. The JSON manifest is exported directly from the actual shared Kotlin Scene3D graph using Scene3D.exportNativeManifestJson(). Add a relative asset path to MeshAsset.sourceFile to load a native model file instead of its procedural primitive; register audio with Scene3D.registerAudioCue(AudioCue3D(...)). The exporter carries mesh primitives or referenced native model files, materials, hierarchy, transforms, per-node physics settings, keyframe animation, and registered audio cues into this native runtime. Swift can load the resulting string with loadManifest(json:assetRoot:). The Xcode host connects the real shared runner to SceneKit's render loop with:

```swift
runtime.startEngineLoop { deltaSeconds in
    bridge.updateRunnerSnapshotJson(engine: engine, deltaSeconds: deltaSeconds)
}
runtime.onEngineHUDUpdate = { score, coins, speed, gameOver in
    // Update the host HUD from the same authoritative EngineSnapshot.
}
runtime.stopEngineLoop() // when leaving gameplay
```

Each SceneKit frame advances the Kotlin `EndlessRunnerEngine`, serializes its immutable `EngineSnapshot`, and applies player/entity transforms, entity creation/removal, and camera pose to live SceneKit nodes. The host still forwards gesture actions through `onAction` to `IosSceneBridge.applyRunnerAction`; collision callbacks from SceneKit remain separate from the runner's own collision rules. This is not yet a complete App Store export pipeline.


## iOS lifecycle, input and audio

The runtime observes `UIApplication.willResignActive` and `didBecomeActive`, and the generated SwiftUI host forwards `scenePhase` changes as an additional lifecycle signal. Inactive/background transitions stop SceneKit playback and deactivate the audio session; activation restores playback only if the game was not manually paused. The audio session uses the ambient category with `mixWithOthers`, reacts to interruptions and route changes, and can be disabled independently. Gesture input is thresholded to avoid accidental actions and can be disabled while menus or modal UI are active. Call `dispose()` when the host permanently removes the runtime; it stops the engine loop and unregisters notification observers.

# DevImpact 3D Game Studio

## Run a build manually

The repository has one GitHub Actions workflow: **DevImpact 3D Studio - Manual Build**.

1. Open the [Actions page](https://github.com/shelternewlife/3D/actions/workflows/manual-build.yml).
2. Select **DevImpact 3D Studio - Manual Build**.
3. Keep the branch set to `main`, then press **Run workflow**.
4. After a successful run, download `devimpact-3d-studio-all-builds`.

The workflow is manual-only and runs JVM tests, Windows desktop packaging, and Android APK/AAB builds. It does not run on pushes, pull requests, or a schedule. Repository changes do not start it automatically.

## Shared engine architecture

- `:game-core` owns the platform-independent simulation, scene graph, asset registry, materials, camera rig, animation clips, animator, particle emitter, glTF 2.0/GLB importer, game specification validation and Android project generator.
- `EndlessRunnerEngine` is the authoritative gameplay simulation: lane movement, jump/slide physics, speed progression, deterministic obstacle/coin spawning, collection, collisions, scoring and cinematic camera snapshots.
- `Scene3D` manages mesh assets and scene nodes. `GltfImporter` reads glTF 2.x JSON and GLB v2 containers, resolves embedded data URIs, GLB binary chunks and caller-provided external resources, then exposes indexed triangle geometry, positions, normals, UVs, PBR base-color/metallic/roughness/emissive values, image bytes, mesh-to-node references, node hierarchy, TRS/matrix transforms and LINEAR/STEP animation channels. `Material3D` describes base color, metallic response, roughness and emissive contribution. `CameraRig`, `AnimationClip`, `Animator3D` and `ParticleEmitter3D` provide reusable scene runtime systems.
- `:android-game` renders the shared engine snapshots through OpenGL ES 3.0. Its Import GLB action reads self-contained GLB files, uploads indexed vertex/index buffers and decoded base-color images to the GPU, and renders the imported node hierarchy with animation channels. The renderer includes directional per-pixel lighting, specular/roughness material response, subtle procedural surface grain, animated runner movement, coin rotation and collection particles. The Android UI displays live score, coins, speed, controls and restart state.
- `:desktop-editor` runs the same simulation in its embedded OpenGL preview. Import glTF / GLB opens a file picker, resolves sibling resources for JSON glTF files, uploads base-color textures to OpenGL, draws imported indexed geometry and evaluates the first supported animation clip. It uses a cinematic camera, lighting, fog, material response, scene-managed ground/player assets, a running animation and particle effects.
- Generated Android projects copy the shared engine, scene graph and Android renderer source into the generated app. Their MainActivity constructs `EndlessRunnerEngine` with the parsed lane and speed settings and sends touch gestures to that engine. They are standalone Android Studio projects and do not depend on the Studio repository at build time.

## Current implementation boundary

This is a substantial working engine foundation, not a finished AAA or commercial 3D engine. Desktop and Android previews now upload and draw imported indexed triangle meshes, apply node transforms, decode/upload base-color images and evaluate LINEAR/STEP node animation channels. Desktop accepts .gltf and .glb through a file picker and resolves sibling files; Android currently exposes self-contained GLB import. Important glTF features remain unsupported: sparse accessors, non-triangle modes, JOINTS_0/WEIGHTS_0 vertex skinning and inverse-bind joint deformation, cubic-spline animation, morph targets, texture transforms, normal/occlusion/metallic-roughness texture maps and animation blending. Android external-resource .gltf selection is not yet exposed.

## Development

Open this repository in Android Studio or IntelliJ IDEA with JDK 17. Useful tasks:

- `gradle :game-core:test`
- `gradle :desktop-editor:packageExe`
- `gradle :desktop-editor:packageMsi`
- `gradle :android-game:assembleDebug`
- `gradle :android-game:bundleRelease`

No paid hosting, external asset service or paid engine dependency is required.

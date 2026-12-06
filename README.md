# DevImpact 3D Game Studio

## Run a build manually

The repository has one GitHub Actions workflow: **DevImpact 3D Studio - Manual Build**.

1. Open the [Actions page](https://github.com/shelternewlife/3D/actions/workflows/manual-build.yml).
2. Select **DevImpact 3D Studio - Manual Build**.
3. Keep the branch set to `main`, then press **Run workflow**.
4. After a successful run, download `devimpact-3d-studio-all-builds`.

The workflow is manual-only and runs JVM tests, Windows desktop packaging, and Android APK/AAB builds. It does not run on pushes, pull requests, or a schedule. Repository changes do not start it automatically.

## Shared engine architecture

- `:game-core` owns the platform-independent simulation, scene graph, asset registry, materials, camera rig, animation clips, animator, particle emitter, game specification validation and Android project generator.
- `EndlessRunnerEngine` is the authoritative gameplay simulation: lane movement, jump/slide physics, speed progression, deterministic obstacle/coin spawning, collection, collisions, scoring and cinematic camera snapshots.
- `Scene3D` manages mesh assets and scene nodes. `Material3D` describes base color, metallic response, roughness and emissive contribution. `CameraRig`, `AnimationClip`, `Animator3D` and `ParticleEmitter3D` provide reusable scene runtime systems.
- `:android-game` renders the shared engine snapshots through OpenGL ES 3.0. The renderer includes directional per-pixel lighting, specular/roughness material response, subtle procedural surface grain, animated runner movement, coin rotation and collection particles. The Android UI displays live score, coins, speed, controls and restart state.
- `:desktop-editor` runs the same simulation in its embedded OpenGL preview. It uses a cinematic camera, lighting, fog, material response, scene-managed ground/player assets, a running animation and particle effects.
- Generated Android projects copy the shared engine, scene graph and Android renderer source into the generated app. Their MainActivity constructs `EndlessRunnerEngine` with the parsed lane and speed settings and sends touch gestures to that engine. They are standalone Android Studio projects and do not depend on the Studio repository at build time.

## Current implementation boundary

This is a substantial working engine foundation, not a finished AAA or commercial 3D engine. The current renderers use procedural primitive geometry and shader/material lighting. Production asset import (glTF/GLB), real texture maps, skeletal character rigs and animation blending, shadow maps, post-processing, spatial audio, advanced scene editing tools and broader gameplay systems remain future work. The Android generated project includes the same current engine source, but it still uses the supplied primitive renderer and needs imported production assets for a polished release.

## Development

Open this repository in Android Studio or IntelliJ IDEA with JDK 17. Useful tasks:

- `gradle :game-core:test`
- `gradle :desktop-editor:packageExe`
- `gradle :desktop-editor:packageMsi`
- `gradle :android-game:assembleDebug`
- `gradle :android-game:bundleRelease`

No paid hosting, external asset service or paid engine dependency is required.

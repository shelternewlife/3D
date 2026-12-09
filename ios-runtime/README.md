# Shared iOS Runtime

The iOS runtime is a Kotlin Multiplatform target for iPhone and iPad. Platform-neutral engine code is compiled into the iOS framework and is also consumed by the existing JVM `game-core` module from the same source directory.

## Shared game-core systems

The following production source files are shared directly (not forked or reimplemented):

- `Engine3D.kt`: deterministic endless-runner simulation, player controls, camera state, world entities, scoring, coin collection, obstacle collision and reset.
- `Scene3D.kt`: scene graph, mesh/material definitions, hierarchical visibility, transform animation sampling, animator playback and deterministic particle emission.

The JVM `game-core` module includes the common source directory as an additional Kotlin source root. Its existing Android and Desktop consumers therefore continue using the same fully qualified classes and implementation. The original duplicate files under `game-core/src/main` are removed to prevent duplicate class definitions.

## Existing isolated runtime

`SharedGameRuntime.kt` remains the iOS runtime's platform-neutral entity/physics/event foundation. Native rendering, audio output and platform input adapters remain separate concerns.

## Validation

`SharedCoreCompatibilityTest.kt` exercises the shared runner simulation, scene hierarchy, animation and particle systems on the KMP common test source set. Tests are committed but have not been executed in this environment.

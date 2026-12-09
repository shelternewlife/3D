# iOS shared runtime foundation

This isolated Kotlin Multiplatform module builds native frameworks for iPhone/iPad devices
and Apple simulators. It does not replace or change the existing JVM `:game-core`,
Android, Desktop, or Web modules.

## Targets

- `iosArm64`: physical iPhone/iPad devices
- `iosSimulatorArm64`: Apple Silicon simulator
- `iosX64`: Intel simulator

Framework name: `DevImpactSharedEngine`.

## Implemented shared runtime behavior

- deterministic fixed-step simulation with a bounded catch-up accumulator
- runtime entity lifecycle and transforms
- gravity and basic rigid-body integration
- axis-aligned collider overlap detection and trigger/collision events
- input action events
- queued audio requests for a native audio adapter
- runtime snapshots and restore for game-state persistence

The module deliberately has no Java, AWT, Swing, LWJGL, Android SDK, or desktop dependencies.
It is a new multiplatform foundation; the existing large `:game-core` codebase has not yet
been migrated into commonMain. Native rendering, asset decoding, full production physics,
native audio playback, Xcode project generation, signing, archive/IPA export and device QA
remain subsequent integration stages.

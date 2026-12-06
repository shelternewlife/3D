# DevImpact 3D Game Studio

## Run a build manually

The repository has one GitHub Actions workflow: **DevImpact 3D Studio - Manual Build**.

1. Open the [Actions page](https://github.com/shelternewlife/3D/actions/workflows/manual-build.yml).
2. Select **DevImpact 3D Studio - Manual Build**.
3. Press **Run workflow**, keep the branch set to `main`, and confirm **Run workflow**.
4. When the run succeeds, open it and download the artifact named `devimpact-3d-studio-all-builds`.

The single workflow runs the JVM tests, packages the Windows desktop editor as EXE and MSI, creates a portable Windows ZIP, and builds the Android debug APK and release AAB. The artifact is retained for 14 days. The workflow is manual-only: it does not run on pushes, pull requests, or a schedule.

The desktop app requires Windows x64 and includes a bundled Java runtime through the Compose Desktop packaging task. SmartScreen may show an unknown-publisher warning because the build is not code-signed; only install builds downloaded from this repository's Actions artifacts.

## Engine architecture

- `:game-core` contains platform-independent game specifications, validation, project generation and the shared `EndlessRunnerEngine` simulation.
- `EndlessRunnerEngine` owns player lane movement, jump/slide physics, speed progression, world entity spawning, coin collection, collision detection, scoring and camera snapshots.
- `EngineSettings` defaults to HIGH render quality and a CINEMATIC camera profile. The simulation is deterministic for a fixed random seed and can be tested on the JVM without Android or OpenGL.
- `:android-game` renders engine snapshots with OpenGL ES 3.0. Touch swipes send lane, jump and slide commands to the shared engine.
- `:desktop-editor` hosts the live OpenGL preview inside the editor and retains project/specification versioning.

## Current implementation boundary

The shared simulation and Android rendering path are now connected, but this is an early engine milestone, not a finished commercial-quality 3D engine. The current Android renderer still uses primitive geometry and flat colors. Advanced lighting, physically based materials, textured/rigged assets, animation blending, audio, menus/HUD, richer procedural level generation, editor scene tools, and complete generated-project runtime integration remain to be implemented and verified.

## Development

Open this repository in Android Studio or IntelliJ IDEA with JDK 17. The Windows packaging tasks are:
- `gradle :desktop-editor:createDistributable`
- `gradle :desktop-editor:packageExe`
- `gradle :desktop-editor:packageMsi`

The desktop editor accepts ordinary-language game descriptions, validates the parsed specification, maintains separate projects and saved versions, and can export an Android Studio project. The generated Android project is still a scaffold; it does not yet embed the complete shared runtime engine.

## Verification

Run `gradle :game-core:test` for the platform-independent simulation and specification tests. Run the single manual GitHub Actions workflow to verify JVM tests, Windows packaging, and Android APK/AAB builds. No workflow is started automatically by repository changes.

# DevImpact 3D Game Studio

Kotlin-based prompt-driven 3D endless-runner studio. This first executable foundation includes a natural-language prompt editor, deterministic offline prompt parser, desktop OpenGL preview, and native Android OpenGL ES 3 runtime.

**Status:** this is an executable foundation, not yet a complete autonomous AI code-generation product. The prompt processor currently creates a starter specification using local rules. Hosted AI integration, arbitrary source-code generation, full asset generation, visual scene editing, and automated standalone-project export remain future milestones.

## Modules
- game-core: shared game specification, prompt interpretation, and runner state.
- desktop-editor: Windows desktop prompt editor and separate real-time OpenGL preview.
- android-game: native Android sample using GLSurfaceView and OpenGL ES 3.

## Requirements
- Android Studio and Android SDK Platform 35.
- JDK 17.
- Gradle 8.11.1 or compatible Android Studio Gradle integration.
- Windows 10/11 for the bundled desktop preview natives.
- Android device/emulator supporting OpenGL ES 3.0.

## Open and run
1. Open this repository in Android Studio and sync Gradle.
2. Run android-game on an Android device/emulator.
3. Run desktop-editor task run on Windows.
4. Enter a game description and choose Generate specification.
5. Save the resulting JSON project specification or launch the OpenGL preview.

## Build
    gradle :android-game:assembleDebug
    gradle :android-game:bundleRelease
    gradle :desktop-editor:run

Release signing is not configured by default. Configure your own keystore before distributing a signed release.

## Prompt behavior
The initial parser works offline. It recognizes common themes, lane counts, speed, obstacle types, and runner actions in Arabic, English, and French. It uses sensible defaults for omitted values. It does not yet call an LLM or generate arbitrary Kotlin source from free text.

## Roadmap
1. Shared gameplay logic and real desktop/mobile rendering.
2. Editable scene/project serialization and undo/redo.
3. AI-provider abstraction with user-supplied credentials and structured-output validation.
4. Asset library/import, glTF loading, animation, and procedural asset tools.
5. Automatic standalone Android project generation from saved specifications.
6. Device/emulator verification, build diagnostics, and release-signing UX.

No license has been selected. Do not assume third-party assets may be redistributed.

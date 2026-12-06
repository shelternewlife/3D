# DevImpact 3D Game Studio

The game specification is authored manually by the user as structured JSON. This project does not generate specifications with an AI model.

The desktop editor now accepts version 1 JSON, validates its schema and creates a standalone Android Studio project. The generated project contains Gradle configuration, an Android manifest, a Kotlin configuration class, the source JSON, and editable SVG concept assets. The current desktop OpenGL preview is a separate visual reference.

Version 1 supports title, package name, theme, 3–5 lanes, speed, player appearance, environment colors, obstacles, coin settings, and control actions. Unknown JSON properties are rejected.

Generated projects can be opened in Android Studio. Build a debug APK with Gradle task assembleDebug and an unsigned release AAB with bundleRelease. Configure a private signing key before distribution.

Current limits: generated project runtime/gameplay integration is incomplete; SVG files are concept assets, not 3D rigged characters; no visual scene-object editor exists yet; jump/slide/collision/coin collection require completion; generated APK/AAB builds are not yet verified in CI.

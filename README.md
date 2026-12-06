# DevImpact 3D Game Studio

## Run a build manually

The repository has one GitHub Actions workflow: **DevImpact 3D Studio - Manual Build**.

1. Open the [Actions page](https://github.com/shelternewlife/3D/actions/workflows/manual-build.yml).
2. Select **DevImpact 3D Studio - Manual Build**.
3. Press **Run workflow**, keep the branch set to `main`, and confirm **Run workflow**.
4. When the run succeeds, open it and download the artifact named `devimpact-3d-studio-all-builds`.

The single workflow runs the JVM tests, packages the Windows desktop editor as EXE and MSI, creates a portable Windows ZIP, and builds the Android debug APK and release AAB. The artifact is retained for 14 days. The workflow is manual-only: it does not run on pushes, pull requests, or a schedule.

The desktop app requires Windows x64 and includes a bundled Java runtime through the Compose Desktop packaging task. SmartScreen may show an unknown-publisher warning because the build is not code-signed; only install builds downloaded from this repository's Actions artifacts.

## Development

Open this repository in Android Studio or IntelliJ IDEA with JDK 17. The Windows packaging tasks are:
- `gradle :desktop-editor:createDistributable`
- `gradle :desktop-editor:packageExe`
- `gradle :desktop-editor:packageMsi`

The game specification is authored manually as JSON. The desktop editor validates it, generates Kotlin configuration and starter assets, and exports an Android Studio project. It also launches the current OpenGL desktop preview.

## Current product limits

The desktop installer packages the editor, not a finished game generator. The exported Android project is currently a starter scaffold; the complete endless-runner gameplay runtime, fully editable 3D scene editor, rigged animated 3D assets, and verified APK/AAB export from generated projects remain future implementation work. A successful workflow run is required before any installer or Android package is considered available.

# DevImpact 3D Game Studio

## Run on Windows

A Windows desktop installer is produced by the GitHub Actions workflow after a successful run. Open the latest successful run under Actions and download the artifact named `devimpact-3d-game-studio-windows-installers`. It contains the Windows `.exe` and `.msi` installers plus a portable ZIP. Extract the ZIP and run the application executable if you do not want to install it.

The desktop app requires Windows x64 and includes a bundled Java runtime through the Compose Desktop packaging task. SmartScreen may show an unknown-publisher warning because the build is not code-signed; only install builds downloaded from this repository's Actions artifacts.

## Development

Open this repository in Android Studio or IntelliJ IDEA with JDK 17. The Windows packaging tasks are:
- `gradle :desktop-editor:createDistributable`
- `gradle :desktop-editor:packageExe`
- `gradle :desktop-editor:packageMsi`

The game specification is authored manually as JSON. The desktop editor validates it, generates Kotlin configuration and starter assets, and exports an Android Studio project. It also launches the current OpenGL desktop preview.

## Current product limits

The desktop installer packages the editor, not a finished game generator. The exported Android project is currently a starter scaffold; the complete endless-runner gameplay runtime, fully editable 3D scene editor, rigged animated 3D assets, and verified APK/AAB export from generated projects remain future implementation work. No APK/AAB or installer should be considered available until the corresponding GitHub Actions artifact appears in a successful run.

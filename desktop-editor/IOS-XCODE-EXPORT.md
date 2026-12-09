# Per-game iOS / iPadOS Xcode project export

The Build Manager's **Generate Xcode Project** action creates an independent Xcode application under:

`<game-project>/build/ios/<GameName>/<GameName>.xcodeproj`

Each game export has its own bundle identifier, display name, version, orientation policy, shared Xcode scheme, Info.plist, native SceneKit runtime source, asset catalog, copied project resources and build script. It does not modify Android, Desktop or Web build targets.

## iPhone and iPad configuration

- Xcode target device family is `1,2` (iPhone and iPad).
- iPhone and iPad supported orientations are written independently to Info.plist.
- Minimum deployment target is iOS 15.
- A supplied PNG/JPEG icon is cropped square and resized into the iPhone/iPad AppIcon slots plus the 1024×1024 App Store icon. If no source image is supplied, a branded initials icon is generated from the app display name.
- The generated shared scheme can be built with `xcodebuild`.

## Scene and resource export

The generator copies the game's `assets/` and `scenes/` folders. If `scenes/main.scene.json` exists, it reads the actual `GameObjectSceneDocument` and converts its object hierarchy into the native runtime manifest. Primitive mesh types, transforms, visibility, base PBR material values, enabled collider/rigid-body settings, transform keyframes and audio cues are transferred. Audio files are copied using safe project-relative paths.

An explicit `.devimpact/ios/scene.json` or `ios/scene.json` manifest takes precedence over automatic conversion.

## Known export boundaries

This is a real native Xcode project generator and native SceneKit host, not a complete cross-platform gameplay port. Custom editable meshes, imported mesh geometry, custom camera/light rigs, terrain deformation, particle systems, arbitrary game scripts, skeletal skinning, cloth, advanced physics constraints and game-specific input/controller logic are not fully translated by the current GameObject-scene converter. Those systems need their corresponding native/shared adapters before the exported app can reproduce them. The current host renders the exported scene and runs the supported SceneKit physics, transform animation and audio components.

## Build and signing

Project generation can run on Windows, Linux or macOS. Building, simulator execution, device signing, archive creation and IPA export require macOS with Xcode installed. Select an Apple Development Team and signing identity in Xcode's Signing & Capabilities. The generator never creates, stores or guesses Apple private keys, certificates or provisioning profiles. The Build Manager includes a separate Apple signing asset manager that verifies a PKCS#12 certificate and matching signed provisioning profile; see [APPLE-SIGNING.md](APPLE-SIGNING.md).

## Native builds, signing, Archive and IPA

The desktop Build Manager provides four executable actions after generation:

- **Build Simulator** runs `xcodebuild` for the generic iOS Simulator SDK without code signing and checks that the simulator `.app` exists.
- **Build Device** runs a Release build for `generic/platform=iOS` using manual signing, then checks the app bundle with `codesign --verify --deep --strict`, verifies its bundle identifier and TeamIdentifier, and checks the embedded provisioning profile.
- **Create Archive** creates a signed `.xcarchive` with `xcodebuild archive` and performs the same signature checks on the archived app.
- **Export IPA** archives the app, generates an ExportOptions.plist from the verified provisioning profile type (App Store Connect, Ad Hoc, Development or Enterprise), invokes `xcodebuild -exportArchive`, extracts the IPA in a temporary directory and verifies the embedded app signature, bundle identifier, TeamIdentifier and provisioning profile.

Device, Archive and IPA actions validate the selected P12 against the selected profile first. The profile is installed under the current macOS user's Provisioning Profiles directory and the PKCS#12 identity is imported into the user's login keychain so Xcode's codesign can access it. The UI does not save the P12 password. Xcode, the macOS `security`, `codesign` and `ditto` tools must be installed. A valid Apple Developer membership, matching certificate/profile and required registered devices are still prerequisites.

The generated helper script supports `./build-ios.sh simulator`, `device`, and `archive`. For signed Device/Archive builds through that script, configure signing in Xcode first. The Build Manager is the supported path for validated manual signing and IPA export.

**Platform limitation:** These commands cannot execute on Windows or Linux. A successful project generation on those systems does not imply an iOS binary has been built. The Build Manager reports the macOS/Xcode requirement rather than fabricating output.

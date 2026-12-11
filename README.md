# GPlatform

## Run a build manually

The repository has one GitHub Actions workflow: **GPlatform - Manual Build**.

1. Open the [Actions page](https://github.com/shelternewlife/3D/actions/workflows/manual-build.yml).
2. Select **GPlatform - Manual Build**.
3. Keep the branch set to `main`, then press **Run workflow**.
4. After a successful run, download `gplatform-all-builds`.

The workflow is manual-only and runs JVM tests, Windows desktop packaging, and Android APK/AAB builds. It does not run on pushes, pull requests, or a schedule. Repository changes do not start it automatically.

## Shared engine architecture

- `:game-core` owns the platform-independent simulation, scene graph, asset registry, materials, camera rig, animation clips, skeletal pose evaluator, CPU linear-blend skinning, particle emitter, glTF 2.0/GLB importer, game specification validation and Android project generator.
- `EndlessRunnerEngine` is the authoritative gameplay simulation: lane movement, jump/slide physics, speed progression, deterministic obstacle/coin spawning, collection, collisions, scoring and cinematic camera snapshots.
- `Scene3D` manages mesh assets and scene nodes. `GltfImporter` reads glTF 2.x JSON and GLB v2 containers, resolves embedded data URIs, GLB binary chunks and caller-provided external resources, then exposes indexed triangle geometry, positions, normals, UVs, JOINTS_0/WEIGHTS_0 influences, skins.joints and inverseBindMatrices, PBR factors and image payloads for base-color, metallic-roughness, normal, occlusion and emissive texture slots, including KTX2 sources selected through KHR_texture_basisu; TEXCOORD_0 through TEXCOORD_7; per-slot KHR_texture_transform offset/scale/rotation/texCoord; and glTF sampler wrap/filter state; mesh-to-node references, node hierarchy, TRS/matrix transforms and LINEAR/STEP/CUBICSPLINE animation channels. GltfSkinning evaluates parent-first world transforms, per-mesh joint palettes and two-clip cross-fades; its CPU path deforms positions and inverse-transpose normals. `Material3D` describes base color, metallic response, roughness and emissive contribution. `CameraRig`, `AnimationClip`, `Animator3D` and `ParticleEmitter3D` provide reusable scene runtime systems.
- `:android-game` renders the shared engine snapshots through OpenGL ES 3.0. Import GLB reads self-contained binary files; Import glTF Folder uses Android's Storage Access Framework to select a folder, find a .gltf document and resolve sibling/nested/parent-relative external buffers and textures. Imported materials upload base-color, metallic-roughness, normal, occlusion and emissive images to separate GPU texture units. KTX2 BasisLZ/ETC1S and UASTC 2D images are transcoded natively to ETC2 RGB/RGBA block-compressed GPU formats, preserving and uploading the complete supplied mip chain without RGBA expansion or regenerating mipmaps. Both Android RunnerRenderer and desktop GltfDesktopRenderer expose current-GL-context upload APIs for KTX2 2D texture arrays (all layers and supplied mip levels) and cubemaps assembled from six separate KTX2 2D face images (+X,-X,+Y,-Y,+Z,-Z), including each face's mip chain. The third-party JNI wrapper currently hardcodes KTX2 cubemap face index zero, so a single six-face KTX2 container is explicitly rejected rather than silently uploading the wrong face; these resources are not glTF sampler2D material slots. The fragment shader applies glTF channel conventions (G=roughness, B=metallic, R=occlusion), tangent-space normal mapping, occlusion strength and emissive factors, with sRGB conversion for color/emissive images. Imported skinned meshes upload joint/weight attributes and up to 48 joint matrices for GPU vertex skinning; rigs above that palette size use the shared CPU deformation fallback. The renderer exposes setAnimationBlend(primary, secondary, weight) for cross-fading clips. The renderer includes directional per-pixel lighting, specular/roughness material response, animated runner movement, coin rotation and collection particles. The Android UI displays live score, coins, speed, controls and restart state.
- `:desktop-editor` runs the same simulation in its embedded OpenGL preview. Import glTF / GLB opens a file picker, resolves sibling resources for JSON glTF files, uploads base-color images (using ETC2 compressed KTX2 mip chains when desktop OpenGL 4.3 / ARB_ES3_compatibility is available, otherwise RGBA8 fallback), applies base-color UV-set selection, KHR_texture_transform and sampler overrides, and draws imported indexed geometry and applies CPU skeletal skinning from the same hierarchical pose evaluator. Its draw API accepts primary/secondary clip indices and a blend weight. It uses a cinematic camera, lighting, fog, material response, scene-managed ground/player assets, a running animation and particle effects.
- Generated Android projects copy the shared engine, scene graph and Android renderer source into the generated app. Their MainActivity constructs `EndlessRunnerEngine` with the parsed lane and speed settings and sends touch gestures to that engine. They are standalone Android Studio projects and do not depend on the Studio repository at build time.

## Current implementation boundary

This is a substantial engine foundation, not a finished AAA or commercial 3D engine. Desktop base-color image mapping and Android GPU image-based PBR maps (base color, metallic-roughness, tangent-space normal, occlusion and emissive), CPU/GPU skinning, inverse-bind matrices, hierarchical joint transforms, four-influence JOINTS_0/WEIGHTS_0, LINEAR/STEP/CUBICSPLINE animation sampling and two-clip cross-fading are implemented in source. Android now exposes both self-contained GLB import and SAF folder-based .gltf import with external resource resolution. Remaining glTF limitations include sparse accessors, non-triangle primitive modes, JOINTS_1/WEIGHTS_1 influences beyond the first four, morph targets, and using KTX2 arrays/cubemap containers directly as glTF material textures (glTF material texture slots are 2D; arrays and six-file cubemap assembly are exposed as explicit GPU resources on Android/Desktop). Desktop preview currently applies UV transforms and sampler state to the base-color texture; full five-map PBR shading and per-slot UV bindings are implemented in the Android renderer. These changes still require the repository's manual Gradle workflow and device/runtime validation.

## Git and CI compatibility

This repository uses Git's SHA-256 object format. Every GitHub Actions workflow that checks out this repository must configure `init.defaultObjectFormat=sha256` before invoking `actions/checkout`; otherwise checkout fails with `mismatched algorithms: client sha1; server sha256`. The maintained checkout workflows include a preflight check for this requirement.

## Gradle setup

The repository provides a manual **GPlatform - Bootstrap Gradle Wrapper and Dependency Locks** workflow. Run it from the Actions tab on the `main` branch to generate and commit the Gradle 8.11.1 Wrapper and dependency lockfiles. The workflow uses JDK 17 and resolves every resolvable project configuration before writing locks. Once it completes successfully, use `./gradlew` (macOS/Linux) or `gradlew.bat` (Windows) for local builds. The workflow is manual-only and pushes only the generated wrapper and lockfiles to `main`.

## Development

Open this repository in Android Studio or IntelliJ IDEA with JDK 17. Useful tasks:

- `gradle :game-core:test`
- `gradle :desktop-editor:packageExe`
- `gradle :desktop-editor:packageMsi`
- `gradle :android-game:assembleDebug`
- `gradle :android-game:bundleRelease`

No paid hosting, external asset service or paid engine dependency is required.


## AdMob integration (Android)

The desktop editor has a direct **AdMob** menu entry. Its settings are saved in the selected project's `.devimpact/settings.properties` and are passed to Android Gradle builds. Supported formats in the Android runtime are adaptive banner, interstitial, rewarded, rewarded interstitial, native, and app-open ads. Each format is independently selectable. All formats are off by default; test mode uses Google's published test ad unit IDs.

The Android target includes Google Mobile Ads SDK 25.5.0 and User Messaging Platform 4.0.0. The runtime requests UMP consent information on launch, displays any required consent form before requesting ads, provides a privacy-options entry point, limits interstitial frequency, only awards rewards through the SDK reward callback, caps app-open display frequency, and applies a maximum ad content rating of G.

Before production release, the publisher must enter their own AdMob App ID and enabled ad-unit IDs, configure the correct audience and age treatment in AdMob/Play Console, publish and link a privacy policy, configure the consent messages and vendor choices applicable to their distribution regions, and complete Google Play Data safety disclosures accurately. UMP and SDK settings are compliance aids, not a legal certification or a guarantee of compliance in every country. Test mode must remain enabled until production IDs and account configuration have been verified. No production ad units are embedded in source control.

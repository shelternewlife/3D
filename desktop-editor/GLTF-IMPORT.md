# glTF 2.0 / GLB import

The desktop Asset Manager provides a dedicated Import glTF / GLB action. It accepts .gltf and .glb files and runs the same game-core GltfImporter used by the desktop OpenGL renderer before accepting an import.

## Import behavior

- Parses glTF 2.x JSON documents and GLB 2.0 containers.
- Validates geometry/accessors, mesh primitives, scene nodes, material references, texture bindings, animations, and skin metadata supported by the runtime importer.
- Retains the original model file and copies referenced external buffers and image resources into the imported model folder, preserving relative paths.
- Handles GLB binary chunks and data URIs through the core importer.
- Preserves material factors and texture image data for base color, metallic/roughness, normal, occlusion, and emissive channels, including sampler and texture-transform metadata understood by the importer.
- Writes devimpact-gltf-import.json with source SHA-256, geometry counts, material/texture/animation counts, and importer warnings.
- Uses a staging directory and only publishes the model folder after successful parsing. Repeated imports receive a distinct folder name.
- Rejects remote resource URLs, missing external resources, and paths that escape the source or destination model folder.

Imported files are stored under assets/models/<model-name>/. The Asset Manager report shows the imported geometry and material/texture summary.

## Skeletal animation, skinning, and morph targets

The importer also reads skin joint lists, inverse-bind matrices, per-vertex JOINTS_0 / WEIGHTS_0, node hierarchies, and animation channels using LINEAR, STEP, and CUBICSPLINE interpolation. The shared pose evaluator builds hierarchical world transforms and per-skinned-node joint palettes, and supports cross-fading two animation clips.

Morph targets are imported per primitive from POSITION, NORMAL, and TANGENT delta accessors. Mesh-level default weights and node-level weight overrides are retained. Animation channels targeting node weights are sampled and blended with the same clip timing and cross-fade controls. Desktop OpenGL and Android GLES renderers apply morph position/normal deltas before skinning; the Android renderer updates its dynamic vertex buffer for animated morph weights while retaining GPU skinning, with CPU skinning fallback for palettes beyond its shader limit. Tangent deltas are retained in the imported model data but are not yet applied to a tangent-frame vertex stream.

The core CPU deformation path is also exposed for deterministic tests and non-GPU consumers. Morph target weights are applied in mesh space before linear-blend skinning, and deformed normals are normalized. Skinning currently consumes one four-component JOINTS_0 / WEIGHTS_0 set; JOINTS_1 / WEIGHTS_1 (eight-influence skinning) are not implemented.

## Runtime boundaries

The importer and desktop renderer support the model data represented by the current GltfModel implementation. Unsupported glTF features (for example sparse accessors, non-triangle primitive modes, and unsupported compression/extension payloads) fail validation rather than silently pretending to import. Importing a model into the asset library does not yet create a new GameObject hierarchy instance in the open scene; scene instantiation and editing of imported geometry are a separate integration step.

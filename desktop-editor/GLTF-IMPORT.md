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

## Runtime boundaries

The importer and desktop renderer support the model data represented by the current GltfModel implementation. Unsupported glTF features (for example sparse accessors, non-triangle primitive modes, and unsupported compression/extension payloads) fail validation rather than silently pretending to import. Importing a model into the asset library does not yet create a new GameObject hierarchy instance in the open scene; scene instantiation and editing of imported geometry are a separate integration step.

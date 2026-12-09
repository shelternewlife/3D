import AVFoundation
import SceneKit
import UIKit

/// Native iOS renderer/runtime backed by SceneKit and AVFoundation.
public final class DevImpactSceneRuntime: NSObject, SCNSceneRendererDelegate, SCNPhysicsContactDelegate {
    public let view: SCNView
    public private(set) var scene = SCNScene()
    public var onAction: ((String) -> Void)?
    public var onCollision: ((String, String, Bool) -> Void)?
    public var onRuntimeError: ((String) -> Void)?
    private var nodes: [String: SCNNode] = [:]
    private var audioSources: [String: SCNAudioSource] = [:]
    private var animationActions: [String: SCNAction] = [:]
    private var lastFrameTime: TimeInterval = 0
    private var engineSnapshotProvider: ((Float) -> String)?
    private var engineFramePending = false
    private var runnerEntityNodeNames = Set<String>()
    private var notificationObservers: [NSObjectProtocol] = []
    private var applicationIsActive = true
    private var manuallyPaused = false
    private var audioEnabled = true
    private var audioInterrupted = false
    private var inputEnabled = true
    private var audioSessionConfigured = false
    public var onEngineHUDUpdate: ((Int, Int, Float, Bool) -> Void)?

    public init(frame: CGRect = .zero) {
        view = SCNView(frame: frame)
        super.init()
        view.scene = scene
        view.backgroundColor = .black
        view.antialiasingMode = .multisampling4X
        view.preferredFramesPerSecond = 60
        view.rendersContinuously = true
        view.delegate = self
        scene.physicsWorld.gravity = SCNVector3(0, -9.81, 0)
        scene.physicsWorld.contactDelegate = self
        installDefaultCameraAndLighting()
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.minimumNumberOfTouches = 1
        pan.maximumNumberOfTouches = 1
        pan.cancelsTouchesInView = false
        view.addGestureRecognizer(pan)
        installLifecycleObservers()
        configureAudioSession()
    }

    /// Loads a JSON scene manifest; asset paths are relative to the manifest.
    public func loadManifest(at manifestURL: URL) throws {
        let data = try Data(contentsOf: manifestURL)
        guard let json = String(data: data, encoding: .utf8) else { throw DevImpactRuntimeError.invalidManifestEncoding }
        try loadManifest(json: json, assetRoot: manifestURL.deletingLastPathComponent())
    }

    /// Loads JSON exported by Scene3D.exportNativeManifestJson() in commonMain.
    public func loadManifest(json: String, assetRoot: URL) throws {
        let manifest = try JSONDecoder().decode(DevImpactSceneManifest.self, from: Data(json.utf8))
        let root = assetRoot.standardizedFileURL
        let nextScene = SCNScene()
        nextScene.physicsWorld.gravity = SCNVector3(manifest.gravity[0], manifest.gravity[1], manifest.gravity[2])
        nextScene.physicsWorld.contactDelegate = self
        var nextNodes: [String: SCNNode] = [:]
        let assets = Dictionary(uniqueKeysWithValues: manifest.assets.map { ($0.id, $0) })

        for definition in manifest.nodes {
            guard let asset = assets[definition.assetId] else { throw DevImpactRuntimeError.unknownAsset(definition.assetId) }
            let node = try makeNode(asset: asset, relativeTo: root)
            node.name = definition.id
            node.position = vector(definition.transform.position)
            node.eulerAngles = vector(definition.transform.rotationDegrees, degreesToRadians: true)
            node.scale = vector(definition.transform.scale)
            node.isHidden = !definition.visible
            if let physics = definition.physics { node.physicsBody = makePhysicsBody(physics, node: node) }
            guard nextNodes[definition.id] == nil else { throw DevImpactRuntimeError.duplicateNode(definition.id) }
            nextNodes[definition.id] = node
        }

        for definition in manifest.nodes {
            guard let node = nextNodes[definition.id] else { continue }
            if let parentId = definition.parentId {
                guard let parent = nextNodes[parentId] else { throw DevImpactRuntimeError.unknownParent(parentId) }
                parent.addChildNode(node)
            } else {
                nextScene.rootNode.addChildNode(node)
            }
        }

        scene = nextScene
        nodes = nextNodes
        audioSources.removeAll()
        animationActions.removeAll()
        view.scene = nextScene
        installDefaultCameraAndLighting(into: nextScene)
        try loadAudio(manifest.audio, relativeTo: root)
        for definition in manifest.nodes {
            if let animation = definition.animation, let node = nodes[definition.id] {
                install(animation: animation, on: node)
                if animation.playOnLoad { playAnimation(nodeId: definition.id) }
            }
        }
        view.setNeedsDisplay()
    }

    /// Imports native SceneKit scene formats: SCN, DAE, USDZ and OBJ.
    public func loadSceneFile(at url: URL) throws {
        let loaded = try SCNScene(url: url, options: [.checkConsistency: true, .flattenScene: false, .convertToYUp: true])
        scene = loaded
        nodes.removeAll()
        loaded.rootNode.enumerateChildNodes { node, _ in if let name = node.name { self.nodes[name] = node } }
        loaded.physicsWorld.contactDelegate = self
        view.scene = loaded
        installDefaultCameraAndLighting(into: loaded)
    }

    public func setTransform(id: String, position: SIMD3<Float>? = nil,
                              rotationDegrees: SIMD3<Float>? = nil, scale: SIMD3<Float>? = nil) {
        guard let node = nodes[id] else { onRuntimeError?("Unknown scene node: \(id)"); return }
        if let p = position { node.position = SCNVector3(p.x, p.y, p.z) }
        if let r = rotationDegrees { node.eulerAngles = SCNVector3(r.x * .pi / 180, r.y * .pi / 180, r.z * .pi / 180) }
        if let s = scale { node.scale = SCNVector3(s.x, s.y, s.z) }
    }

    public func setVisible(id: String, visible: Bool) { nodes[id]?.isHidden = !visible }

    public func playAnimation(nodeId: String) {
        guard let action = animationActions[nodeId], let node = nodes[nodeId] else { return }
        node.runAction(action, forKey: "devimpact.animation")
    }

    public func stopAnimation(nodeId: String) { nodes[nodeId]?.removeAction(forKey: "devimpact.animation") }

    public func playAudio(cue: String, on nodeId: String? = nil) {
        guard let source = audioSources[cue] else { onRuntimeError?("Unknown audio cue: \(cue)"); return }
        let player = SCNAudioPlayer(source: source)
        if let nodeId, let node = nodes[nodeId] { node.addAudioPlayer(player) }
        else { scene.rootNode.addAudioPlayer(player) }
    }

    /// Dispatches only supported gameplay actions on the main thread.
    public func performAction(_ action: String) {
        guard inputEnabled, ["moveLeft", "moveRight", "jump", "slide"].contains(action) else { return }
        if Thread.isMainThread { onAction?(action) }
        else { DispatchQueue.main.async { [weak self] in self?.onAction?(action) } }
    }

    public func setInputEnabled(_ enabled: Bool) { inputEnabled = enabled }

    /// Called by the SwiftUI/UIKit host for active/inactive/background transitions.
    public func setApplicationActive(_ active: Bool) {
        applicationIsActive = active
        if active {
            configureAudioSession()
            updatePlaybackState()
        } else {
            view.isPlaying = false
            deactivateAudioSession()
        }
    }

    public func setAudioEnabled(_ enabled: Bool) {
        audioEnabled = enabled
        if enabled && applicationIsActive && !audioInterrupted { configureAudioSession() }
        else { deactivateAudioSession() }
    }

    public func pause() {
        manuallyPaused = true
        updatePlaybackState()
    }

    public func resume() {
        manuallyPaused = false
        updatePlaybackState()
    }

    /// Explicit teardown for hosts that permanently remove the runtime.
    public func dispose() {
        stopEngineLoop()
        view.isPlaying = false
        view.delegate = nil
        scene.physicsWorld.contactDelegate = nil
        notificationObservers.forEach(NotificationCenter.default.removeObserver)
        notificationObservers.removeAll()
        deactivateAudioSession()
        onAction = nil
        onCollision = nil
        onEngineHUDUpdate = nil
    }

    deinit {
        notificationObservers.forEach(NotificationCenter.default.removeObserver)
    }

    private func updatePlaybackState() {
        let shouldPlay = applicationIsActive && !manuallyPaused
        view.isPlaying = shouldPlay
        if shouldPlay && audioEnabled && !audioInterrupted { configureAudioSession() }
        else { deactivateAudioSession() }
    }

    private func configureAudioSession() {
        guard audioEnabled, applicationIsActive, !audioInterrupted else { return }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.ambient, mode: .default, options: [.mixWithOthers])
            try session.setActive(true)
            audioSessionConfigured = true
        } catch {
            onRuntimeError?("Unable to activate iOS audio session: \\(error)")
        }
    }

    private func deactivateAudioSession() {
        guard audioSessionConfigured else { return }
        do {
            try AVAudioSession.sharedInstance().setActive(false, options: [.notifyOthersOnDeactivation])
        } catch {
            onRuntimeError?("Unable to deactivate iOS audio session: \\(error)")
        }
        audioSessionConfigured = false
    }

    private func installLifecycleObservers() {
        let center = NotificationCenter.default
        notificationObservers.append(center.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in
            self?.setApplicationActive(false)
        })
        notificationObservers.append(center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            self?.setApplicationActive(true)
        })
        notificationObservers.append(center.addObserver(forName: AVAudioSession.interruptionNotification, object: AVAudioSession.sharedInstance(), queue: .main) { [weak self] notification in
            guard let self,
                  let raw = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
            self.audioInterrupted = type == .began
            if type == .ended && self.applicationIsActive && self.audioEnabled {
                self.configureAudioSession()
            } else if type == .began {
                self.deactivateAudioSession()
            }
        })
        notificationObservers.append(center.addObserver(forName: AVAudioSession.routeChangeNotification, object: AVAudioSession.sharedInstance(), queue: .main) { [weak self] _ in
            guard let self, self.applicationIsActive, self.audioEnabled, !self.audioInterrupted else { return }
            self.configureAudioSession()
        })
    }

    /// Starts driving the shared Kotlin engine from SceneKit's real render loop.
    /// The provider must advance the engine and return IosSceneBridge.updateRunnerSnapshotJson(...).
    public func startEngineLoop(snapshotProvider: @escaping (Float) -> String) {
        engineSnapshotProvider = snapshotProvider
        lastFrameTime = 0
        view.rendersContinuously = true
        view.isPlaying = true
    }

    public func stopEngineLoop() {
        engineSnapshotProvider = nil
        lastFrameTime = 0
    }

    /// SceneKit invokes this on every rendered frame; snapshot application is serialized on main.
    public func renderer(_ renderer: SCNSceneRenderer, updateAtTime time: TimeInterval) {
        guard engineSnapshotProvider != nil, !engineFramePending else { return }
        let delta = lastFrameTime == 0 ? (1.0 / 60.0) : min(0.05, max(0, time - lastFrameTime))
        lastFrameTime = time
        engineFramePending = true
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            defer { self.engineFramePending = false }
            guard let provider = self.engineSnapshotProvider else { return }
            do {
                try self.applyEngineSnapshot(json: provider(Float(delta)))
            } catch {
                self.onRuntimeError?("Engine snapshot update failed: \(error)")
                self.stopEngineLoop()
            }
        }
    }

    /// Applies one immutable shared-engine frame to live SceneKit nodes and camera.
    public func applyEngineSnapshot(json: String) throws {
        guard let root = try JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any],
              let player = root["player"] as? [String: Any],
              let playerPosition = player["position"] as? [NSNumber], playerPosition.count == 3,
              let camera = root["camera"] as? [String: Any],
              let cameraPosition = camera["position"] as? [NSNumber], cameraPosition.count == 3,
              let cameraTarget = camera["target"] as? [NSNumber], cameraTarget.count == 3,
              let entities = root["entities"] as? [[String: Any]] else {
            throw DevImpactRuntimeError.invalidEngineSnapshot
        }

        let playerId = "DevImpact.Runner.Player"
        let playerNode = nodes[playerId] ?? {
            let node = SCNNode(geometry: SCNCapsule(capRadius: 0.32, height: 1.65))
            node.name = playerId
            let material = SCNMaterial()
            material.diffuse.contents = UIColor(red: 0.08, green: 0.78, blue: 0.96, alpha: 1)
            node.geometry?.materials = [material]
            scene.rootNode.addChildNode(node)
            nodes[playerId] = node
            return node
        }()
        playerNode.position = SCNVector3(playerPosition[0].floatValue,
                                         playerPosition[1].floatValue + 0.85,
                                         playerPosition[2].floatValue)
        let playerScaleY: Float = (player["sliding"] as? Bool == true) ? 0.62 : 1
        playerNode.scale = SCNVector3(1, playerScaleY, 1)
        playerNode.eulerAngles.x = (player["jumping"] as? Bool == true) ? -0.08 : 0

        var currentNames = Set<String>()
        for entity in entities {
            guard let id = entity["id"] as? NSNumber,
                  let type = entity["type"] as? String,
                  let x = entity["laneX"] as? NSNumber,
                  let z = entity["z"] as? NSNumber,
                  let width = entity["width"] as? NSNumber,
                  let height = entity["height"] as? NSNumber,
                  let depth = entity["depth"] as? NSNumber else { continue }
            let name = "DevImpact.Runner.Entity.\(id.stringValue)"
            currentNames.insert(name)
            let node = nodes[name] ?? {
                let geometry: SCNGeometry = type == "coin"
                    ? SCNSphere(radius: CGFloat(max(0.05, width.doubleValue * 0.5)))
                    : SCNBox(width: CGFloat(max(0.05, width.doubleValue)),
                             height: CGFloat(max(0.05, height.doubleValue)),
                             length: CGFloat(max(0.05, depth.doubleValue)), chamferRadius: 0.04)
                let created = SCNNode(geometry: geometry)
                created.name = name
                let material = SCNMaterial()
                material.diffuse.contents = type == "coin"
                    ? UIColor(red: 1, green: 0.78, blue: 0.12, alpha: 1)
                    : UIColor(red: 0.94, green: 0.24, blue: 0.18, alpha: 1)
                created.geometry?.materials = [material]
                scene.rootNode.addChildNode(created)
                nodes[name] = created
                return created
            }()
            node.position = SCNVector3(x.floatValue,
                                       type == "coin" ? 0.65 : height.floatValue * 0.5,
                                       z.floatValue)
        }
        for staleName in runnerEntityNodeNames.subtracting(currentNames) {
            nodes[staleName]?.removeFromParentNode()
            nodes.removeValue(forKey: staleName)
        }
        runnerEntityNodeNames = currentNames

        if let cameraNode = scene.rootNode.childNodes.first(where: { $0.camera != nil }) {
            cameraNode.position = SCNVector3(cameraPosition[0].floatValue,
                                             cameraPosition[1].floatValue,
                                             cameraPosition[2].floatValue)
            cameraNode.look(at: SCNVector3(cameraTarget[0].floatValue,
                                           cameraTarget[1].floatValue,
                                           cameraTarget[2].floatValue))
            if let fov = camera["fieldOfView"] as? NSNumber {
                cameraNode.camera?.fieldOfView = CGFloat(fov.doubleValue)
            }
        }
        let score = (root["score"] as? NSNumber)?.intValue ?? 0
        let coins = (root["coins"] as? NSNumber)?.intValue ?? 0
        let speed = (root["speed"] as? NSNumber)?.floatValue ?? 0
        let gameOver = root["gameOver"] as? Bool ?? false
        onEngineHUDUpdate?(score, coins, speed, gameOver)
        view.setNeedsDisplay()
    }

    public func physicsWorld(_ world: SCNPhysicsWorld, didBegin contact: SCNPhysicsContact) {
        let a = contact.nodeA.name ?? contact.nodeA.uuid.uuidString
        let b = contact.nodeB.name ?? contact.nodeB.uuid.uuidString
        let trigger = contact.nodeA.physicsBody?.categoryBitMask == 2 || contact.nodeB.physicsBody?.categoryBitMask == 2
        DispatchQueue.main.async { self.onCollision?(a, b, trigger) }
    }

    @objc private func handlePan(_ gesture: UIPanGestureRecognizer) {
        guard inputEnabled, gesture.state == .ended else { return }
        let delta = gesture.translation(in: view)
        guard max(abs(delta.x), abs(delta.y)) >= 24 else { return }
        if abs(delta.x) > abs(delta.y) { performAction(delta.x < 0 ? "moveLeft" : "moveRight") }
        else { performAction(delta.y < 0 ? "jump" : "slide") }
    }

    private func makeNode(asset: DevImpactAssetDefinition, relativeTo root: URL) throws -> SCNNode {
        if let file = asset.file {
            let url = root.appendingPathComponent(file).standardizedFileURL
            guard url.path.hasPrefix(root.path + "/") else { throw DevImpactRuntimeError.invalidAssetPath(file) }
            guard FileManager.default.fileExists(atPath: url.path) else { throw DevImpactRuntimeError.missingAsset(file) }
            let imported = try SCNScene(url: url, options: [.checkConsistency: true, .convertToYUp: true])
            let container = SCNNode()
            imported.rootNode.childNodes.forEach { container.addChildNode($0.clone()) }
            return container
        }
        let geometry: SCNGeometry
        switch asset.primitive {
        case "sphere": geometry = SCNSphere(radius: CGFloat(asset.bounds[0] * 0.5))
        case "plane": geometry = SCNPlane(width: CGFloat(asset.bounds[0]), height: CGFloat(asset.bounds[2]))
        case "capsule": geometry = SCNCapsule(capRadius: CGFloat(asset.bounds[0] * 0.5), height: CGFloat(asset.bounds[1]))
        case "cylinder": geometry = SCNCylinder(radius: CGFloat(asset.bounds[0] * 0.5), height: CGFloat(asset.bounds[1]))
        default: geometry = SCNBox(width: CGFloat(asset.bounds[0]), height: CGFloat(asset.bounds[1]), length: CGFloat(asset.bounds[2]), chamferRadius: 0)
        }
        geometry.materials = [makeMaterial(asset.material)]
        return SCNNode(geometry: geometry)
    }

    private func makeMaterial(_ definition: DevImpactMaterialDefinition) -> SCNMaterial {
        let material = SCNMaterial()
        material.lightingModel = .physicallyBased
        material.diffuse.contents = UIColor(red: CGFloat(definition.baseColor[0]), green: CGFloat(definition.baseColor[1]), blue: CGFloat(definition.baseColor[2]), alpha: 1)
        material.metalness.contents = definition.metallic
        material.roughness.contents = definition.roughness
        material.emission.contents = UIColor(red: CGFloat(definition.emissive[0]), green: CGFloat(definition.emissive[1]), blue: CGFloat(definition.emissive[2]), alpha: 1)
        return material
    }

    private func makePhysicsBody(_ definition: DevImpactPhysicsDefinition, node: SCNNode) -> SCNPhysicsBody {
        let type: SCNPhysicsBodyType = definition.type == "static" ? .static : (definition.type == "kinematic" ? .kinematic : .dynamic)
        let shape: SCNPhysicsShape
        switch definition.shape {
        case "sphere":
            shape = SCNPhysicsShape(geometry: SCNSphere(radius: CGFloat(max(0.001, definition.radius))), options: [.keepAsCompound: true])
        case "capsule":
            shape = SCNPhysicsShape(geometry: SCNCapsule(capRadius: CGFloat(max(0.001, definition.radius)), height: CGFloat(max(definition.height, definition.radius * 2))), options: [.keepAsCompound: true])
        default:
            shape = node.geometry.map { SCNPhysicsShape(geometry: $0, options: [.keepAsCompound: true]) }
                ?? SCNPhysicsShape(node: node, options: [.keepAsCompound: true])
        }
        let body = SCNPhysicsBody(type: type, shape: shape)
        body.mass = CGFloat(max(0.001, definition.mass))
        body.restitution = CGFloat(min(1, max(0, definition.restitution)))
        body.friction = CGFloat(min(1, max(0, definition.friction)))
        body.damping = CGFloat(max(0, definition.linearDamping))
        body.velocity = vector(definition.velocity)
        body.isAffectedByGravity = definition.usesGravity
        body.categoryBitMask = definition.trigger ? 2 : 1
        body.collisionBitMask = definition.trigger ? 0 : 1
        body.contactTestBitMask = definition.trigger ? 1 : 3
        return body
    }

    private func install(animation: DevImpactAnimationDefinition, on node: SCNNode) {
        guard animation.duration > 0, !animation.keyframes.isEmpty else { return }
        let frames = animation.keyframes.sorted { $0.time < $1.time }
        let duration = animation.duration
        let action = SCNAction.customAction(duration: duration) { target, elapsed in
            let t = min(duration, max(0, Double(elapsed)))
            let pair = Self.keyframePair(frames, at: t)
            let span = max(0.000001, pair.1.time - pair.0.time)
            let amount = Float(min(1, max(0, (t - pair.0.time) / span)))
            target.position = Self.interpolate(pair.0.position, pair.1.position, amount)
            target.eulerAngles = Self.interpolate(pair.0.rotationDegrees, pair.1.rotationDegrees, amount, degrees: true)
            target.scale = Self.interpolate(pair.0.scale, pair.1.scale, amount)
        }
        action.speed = animation.speed
        animationActions[node.name ?? ""] = animation.loop ? SCNAction.repeatForever(action) : action
    }

    private static func keyframePair(_ frames: [DevImpactKeyframe], at time: Double) -> (DevImpactKeyframe, DevImpactKeyframe) {
        guard let next = frames.firstIndex(where: { $0.time >= time }) else { return (frames.last!, frames.last!) }
        return next == 0 ? (frames[0], frames[0]) : (frames[next - 1], frames[next])
    }

    private static func interpolate(_ a: [Float], _ b: [Float], _ t: Float, degrees: Bool = false) -> SCNVector3 {
        let factor: Float = degrees ? .pi / 180 : 1
        return SCNVector3((a[0] + (b[0] - a[0]) * t) * factor,
                          (a[1] + (b[1] - a[1]) * t) * factor,
                          (a[2] + (b[2] - a[2]) * t) * factor)
    }

    private func loadAudio(_ definitions: [DevImpactAudioDefinition], relativeTo root: URL) throws {
        for definition in definitions {
            let url = root.appendingPathComponent(definition.file).standardizedFileURL
            guard url.path.hasPrefix(root.path + "/"), FileManager.default.fileExists(atPath: url.path) else {
                throw DevImpactRuntimeError.missingAsset(definition.file)
            }
            guard let source = SCNAudioSource(url: url) else { throw DevImpactRuntimeError.invalidAudioSource(definition.file) }
            source.load()
            source.volume = definition.gain
            source.isPositional = definition.positional
            source.loops = definition.loop
            audioSources[definition.id] = source
            if definition.playOnStart { playAudio(cue: definition.id, on: definition.nodeId) }
        }
    }

    private func installDefaultCameraAndLighting(into target: SCNScene? = nil) {
        let targetScene = target ?? scene
        if !targetScene.rootNode.childNodes.contains(where: { $0.camera != nil }) {
            let camera = SCNNode()
            camera.name = "DevImpact.DefaultCamera"
            camera.camera = SCNCamera()
            camera.position = SCNVector3(0, 5, 12)
            camera.look(at: SCNVector3(0, 1, 0))
            targetScene.rootNode.addChildNode(camera)
        }
        if !targetScene.rootNode.childNodes.contains(where: { $0.light != nil }) {
            let key = SCNNode()
            key.name = "DevImpact.KeyLight"
            key.light = SCNLight()
            key.light?.type = .directional
            key.eulerAngles = SCNVector3(-0.8, 0.5, 0)
            targetScene.rootNode.addChildNode(key)
            let ambient = SCNNode()
            ambient.name = "DevImpact.AmbientLight"
            ambient.light = SCNLight()
            ambient.light?.type = .ambient
            ambient.light?.intensity = 350
            targetScene.rootNode.addChildNode(ambient)
        }
    }

    private func vector(_ values: [Float], degreesToRadians: Bool = false) -> SCNVector3 {
        let factor: Float = degreesToRadians ? .pi / 180 : 1
        return SCNVector3(values[0] * factor, values[1] * factor, values[2] * factor)
    }
}

public enum DevImpactRuntimeError: Error {
    case invalidAssetPath(String), missingAsset(String), unknownAsset(String), unknownParent(String), duplicateNode(String), invalidManifestEncoding, invalidEngineSnapshot, invalidAudioSource(String)
}

private struct DevImpactSceneManifest: Decodable {
    let gravity: [Float]
    let assets: [DevImpactAssetDefinition]
    let nodes: [DevImpactNodeDefinition]
    let audio: [DevImpactAudioDefinition]
    enum CodingKeys: String, CodingKey { case gravity, assets, nodes, audio }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        gravity = try c.decodeIfPresent([Float].self, forKey: .gravity) ?? [0, -9.81, 0]
        assets = try c.decodeIfPresent([DevImpactAssetDefinition].self, forKey: .assets) ?? []
        nodes = try c.decodeIfPresent([DevImpactNodeDefinition].self, forKey: .nodes) ?? []
        audio = try c.decodeIfPresent([DevImpactAudioDefinition].self, forKey: .audio) ?? []
        guard gravity.count == 3 else { throw DecodingError.dataCorruptedError(forKey: .gravity, in: c, debugDescription: "gravity must have three components") }
    }
}
private struct DevImpactAssetDefinition: Decodable {
    let id: String; let primitive: String; let file: String?; let bounds: [Float]; let material: DevImpactMaterialDefinition
    enum CodingKeys: String, CodingKey { case id, primitive, file, bounds, material }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        primitive = try c.decodeIfPresent(String.self, forKey: .primitive) ?? "cube"
        file = try c.decodeIfPresent(String.self, forKey: .file)
        bounds = try c.decodeIfPresent([Float].self, forKey: .bounds) ?? [1,1,1]
        material = try c.decodeIfPresent(DevImpactMaterialDefinition.self, forKey: .material) ?? .default
        guard bounds.count == 3 else { throw DecodingError.dataCorruptedError(forKey: .bounds, in: c, debugDescription: "bounds must have three components") }
    }
}
private struct DevImpactMaterialDefinition: Decodable {
    let baseColor: [Float]; let metallic: Float; let roughness: Float; let emissive: [Float]
    static let `default` = DevImpactMaterialDefinition(baseColor: [0.7,0.7,0.75], metallic: 0, roughness: 0.65, emissive: [0,0,0])
    enum CodingKeys: String, CodingKey { case baseColor, metallic, roughness, emissive }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        baseColor = try c.decodeIfPresent([Float].self, forKey: .baseColor) ?? [0.7,0.7,0.75]
        metallic = try c.decodeIfPresent(Float.self, forKey: .metallic) ?? 0
        roughness = try c.decodeIfPresent(Float.self, forKey: .roughness) ?? 0.65
        emissive = try c.decodeIfPresent([Float].self, forKey: .emissive) ?? [0,0,0]
        guard baseColor.count == 3, emissive.count == 3 else { throw DecodingError.dataCorruptedError(forKey: .baseColor, in: c, debugDescription: "RGB values must contain three components") }
    }
}
private struct DevImpactNodeDefinition: Decodable {
    let id: String; let assetId: String; let parentId: String?; let visible: Bool
    let transform: DevImpactTransformDefinition; let physics: DevImpactPhysicsDefinition?; let animation: DevImpactAnimationDefinition?
    enum CodingKeys: String, CodingKey { case id, assetId, parentId, visible, transform, physics, animation }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id); assetId = try c.decode(String.self, forKey: .assetId)
        parentId = try c.decodeIfPresent(String.self, forKey: .parentId)
        visible = try c.decodeIfPresent(Bool.self, forKey: .visible) ?? true
        transform = try c.decodeIfPresent(DevImpactTransformDefinition.self, forKey: .transform) ?? .identity
        physics = try c.decodeIfPresent(DevImpactPhysicsDefinition.self, forKey: .physics)
        animation = try c.decodeIfPresent(DevImpactAnimationDefinition.self, forKey: .animation)
    }
}
private struct DevImpactTransformDefinition: Decodable {
    let position: [Float]; let rotationDegrees: [Float]; let scale: [Float]
    static let identity = DevImpactTransformDefinition(position: [0,0,0], rotationDegrees: [0,0,0], scale: [1,1,1])
    enum CodingKeys: String, CodingKey { case position, rotationDegrees, scale }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        position = try c.decodeIfPresent([Float].self, forKey: .position) ?? [0,0,0]
        rotationDegrees = try c.decodeIfPresent([Float].self, forKey: .rotationDegrees) ?? [0,0,0]
        scale = try c.decodeIfPresent([Float].self, forKey: .scale) ?? [1,1,1]
        guard position.count == 3, rotationDegrees.count == 3, scale.count == 3 else { throw DecodingError.dataCorruptedError(forKey: .position, in: c, debugDescription: "Transform vectors need three components") }
    }
}
private struct DevImpactPhysicsDefinition: Decodable {
    let type: String; let shape: String; let mass: Float; let restitution: Float; let friction: Float
    let linearDamping: Float; let velocity: [Float]; let radius: Float; let height: Float
    let usesGravity: Bool; let trigger: Bool
    enum CodingKeys: String, CodingKey { case type, shape, mass, restitution, friction, linearDamping, velocity, radius, height, usesGravity, trigger }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        type = try c.decodeIfPresent(String.self, forKey: .type) ?? "static"
        shape = try c.decodeIfPresent(String.self, forKey: .shape) ?? "box"
        mass = try c.decodeIfPresent(Float.self, forKey: .mass) ?? 1
        restitution = try c.decodeIfPresent(Float.self, forKey: .restitution) ?? 0.1
        friction = try c.decodeIfPresent(Float.self, forKey: .friction) ?? 0.5
        linearDamping = try c.decodeIfPresent(Float.self, forKey: .linearDamping) ?? 0.05
        velocity = try c.decodeIfPresent([Float].self, forKey: .velocity) ?? [0,0,0]
        radius = try c.decodeIfPresent(Float.self, forKey: .radius) ?? 0.5
        height = try c.decodeIfPresent(Float.self, forKey: .height) ?? 1
        usesGravity = try c.decodeIfPresent(Bool.self, forKey: .usesGravity) ?? true
        trigger = try c.decodeIfPresent(Bool.self, forKey: .trigger) ?? false
    }
}
private struct DevImpactAnimationDefinition: Decodable {
    let duration: Double; let loop: Bool; let playOnLoad: Bool; let speed: Float; let keyframes: [DevImpactKeyframe]
    enum CodingKeys: String, CodingKey { case duration, loop, playOnLoad, speed, keyframes }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        duration = try c.decode(Double.self, forKey: .duration)
        loop = try c.decodeIfPresent(Bool.self, forKey: .loop) ?? true
        playOnLoad = try c.decodeIfPresent(Bool.self, forKey: .playOnLoad) ?? false
        speed = try c.decodeIfPresent(Float.self, forKey: .speed) ?? 1
        keyframes = try c.decode([DevImpactKeyframe].self, forKey: .keyframes)
    }
}
private struct DevImpactKeyframe: Decodable {
    let time: Double; let position: [Float]; let rotationDegrees: [Float]; let scale: [Float]
    enum CodingKeys: String, CodingKey { case time, position, rotationDegrees, scale }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        time = try c.decode(Double.self, forKey: .time)
        position = try c.decodeIfPresent([Float].self, forKey: .position) ?? [0,0,0]
        rotationDegrees = try c.decodeIfPresent([Float].self, forKey: .rotationDegrees) ?? [0,0,0]
        scale = try c.decodeIfPresent([Float].self, forKey: .scale) ?? [1,1,1]
    }
}
private struct DevImpactAudioDefinition: Decodable {
    let id: String; let file: String; let gain: Float; let loop: Bool; let positional: Bool
    let nodeId: String?; let playOnStart: Bool
    enum CodingKeys: String, CodingKey { case id, file, gain, loop, positional, nodeId, playOnStart }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id); file = try c.decode(String.self, forKey: .file)
        gain = try c.decodeIfPresent(Float.self, forKey: .gain) ?? 1
        loop = try c.decodeIfPresent(Bool.self, forKey: .loop) ?? false
        positional = try c.decodeIfPresent(Bool.self, forKey: .positional) ?? true
        nodeId = try c.decodeIfPresent(String.self, forKey: .nodeId)
        playOnStart = try c.decodeIfPresent(Bool.self, forKey: .playOnStart) ?? false
    }
}

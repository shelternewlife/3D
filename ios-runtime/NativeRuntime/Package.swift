// swift-tools-version: 5.9
import PackageDescription
let package = Package(
    name: "DevImpactNativeRuntime",
    platforms: [.iOS(.v15)],
    products: [.library(name: "DevImpactNativeRuntime", targets: ["DevImpactNativeRuntime"])],
    targets: [.target(name: "DevImpactNativeRuntime", path: "Sources/DevImpactNativeRuntime")]
)

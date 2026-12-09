// swift-tools-version: 5.9
import PackageDescription
let package = Package(
    name: "DevImpactNativeRuntime",
    platforms: [.iOS(.v15)],
    products: [.library(name: "DevImpactNativeRuntime", targets: ["DevImpactNativeRuntime"])],
    dependencies: [
        .package(url: "https://github.com/googleads/swift-package-manager-google-mobile-ads.git", from: "13.13.0"),
        .package(url: "https://github.com/googleads/swift-package-manager-google-user-messaging-platform.git", from: "3.1.0")
    ],
    targets: [
        .target(name: "DevImpactNativeRuntime", dependencies: [
            .product(name: "GoogleMobileAds", package: "swift-package-manager-google-mobile-ads"),
            .product(name: "UserMessagingPlatform", package: "swift-package-manager-google-user-messaging-platform")
        ], path: "Sources/DevImpactNativeRuntime")
    ]
)

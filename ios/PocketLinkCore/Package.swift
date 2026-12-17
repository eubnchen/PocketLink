// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "PocketLinkCore",
    platforms: [
        .iOS(.v17),
        .macOS(.v14)
    ],
    products: [
        .library(
            name: "PocketLinkCore",
            targets: ["PocketLinkCore"]
        )
    ],
    targets: [
        .target(
            name: "PocketLinkCore",
            path: "Sources/PocketLinkCore"
        ),
        .testTarget(
            name: "PocketLinkCoreTests",
            dependencies: ["PocketLinkCore"],
            path: "Tests/PocketLinkCoreTests"
        )
    ]
)

// swift-tools-version: 6.0
import PackageDescription

let package = Package(
  name: "OrkesKit",
  platforms: [.iOS(.v17), .macOS(.v14)],
  products: [
    .library(name: "OrkesKit", targets: ["OrkesKit"]),
  ],
  targets: [
    .target(name: "OrkesKit"),
    .testTarget(
      name: "OrkesKitTests",
      dependencies: ["OrkesKit"],
      resources: [.copy("Resources/noise-vectors.json")]
    ),
  ],
  swiftLanguageModes: [.v6]
)

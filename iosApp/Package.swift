// swift-tools-version: 5.9
import PackageDescription
import Foundation

// Compile the actual Apple transport on a host, independently of SwiftUI and Xcode.
var packages: [Package.Dependency] = []
var modules: [Target.Dependency] = []
#if os(Linux)
if let local = ProcessInfo.processInfo.environment["SPRIGS_SWIFT_CRYPTO_PATH"] {
    packages.append(.package(path: local))
} else {
    packages.append(.package(url: "https://github.com/apple/swift-crypto.git", exact: "3.12.3"))
}
modules.append(.product(name: "Crypto", package: "swift-crypto"))
#endif

let package = Package(
    name: "SprigsPeer", platforms: [.macOS(.v14)],
    dependencies: packages,
    targets: [.executableTarget(
        name: "ApplePeer", dependencies: modules, path: ".",
        exclude: [
            "project.yml", "foundation.yml", "Mac.entitlements", "Push.entitlements", "MacPush.entitlements",
            "Branding.xcconfig", "Lab.plist", "Service.plist", "Sources/en.lproj", "Sources/de.lproj",
            "Sources/AppleFiles.swift", "Sources/AppleDelivery.swift", "Sources/AppleAttachment.swift",
            "Sources/AppleConversation.swift", "Sources/Connected.swift", "Sources/HandleScreens.swift",
            "Sources/NewTopic.swift", "Sources/RelayLab.swift", "Sources/Messenger.swift"
        ],
        sources: ["Sources/Relay", "Sources/AppleProfiles.swift", "Harness"]
    )]
)

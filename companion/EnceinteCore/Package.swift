// swift-tools-version:5.10
// Cœur logique de l'appli (sans UIKit ni AVFoundation) : testable sur le Mac par `swift test`,
// sans simulateur et sans aucun son. L'appli iOS (dossier App/) dépend de ce paquet local.
import PackageDescription

let package = Package(
    name: "EnceinteCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "EnceinteCore", targets: ["EnceinteCore"]),
    ],
    targets: [
        // Tampon de gigue temps réel en C (atomiques C11, aucune allocation ni verrou dans le rendu).
        .target(name: "CGigue"),
        .target(name: "EnceinteCore", dependencies: ["CGigue"]),
        .testTarget(name: "EnceinteCoreTests", dependencies: ["EnceinteCore", "CGigue"]),
    ]
)

import Foundation

/// Journal d'événements gardé d'un lancement à l'autre (Documents/journal.txt), lisible dans Diagnostic
/// et partageable. Sert à comprendre après coup un trajet où le son n'est pas parti tout seul.
final class Journal: @unchecked Sendable {
    static let partage = Journal()

    let fichier: URL
    private let file = DispatchQueue(label: "journal")
    private let format: DateFormatter
    private static let lignesMax = 3000

    private init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        fichier = docs.appendingPathComponent("journal.txt")
        format = DateFormatter()
        format.locale = Locale(identifier: "fr_FR")
        format.dateFormat = "dd/MM HH:mm:ss.SSS"
    }

    func noter(_ texte: String) {
        let ligne = "\(format.string(from: Date())) \(texte)\n"
        file.async { [fichier] in
            guard let data = ligne.data(using: .utf8) else { return }
            if let h = try? FileHandle(forWritingTo: fichier) {
                defer { try? h.close() }
                _ = try? h.seekToEnd()
                try? h.write(contentsOf: data)
            } else {
                try? data.write(to: fichier)
            }
        }
    }

    /// Dernières lignes, la plus récente en premier. Taille du fichier ramenée à `lignesMax` au passage.
    func dernieres(_ n: Int) -> [String] {
        file.sync {
            guard let t = try? String(contentsOf: fichier, encoding: .utf8) else { return [] }
            var lignes = t.split(separator: "\n", omittingEmptySubsequences: true).map(String.init)
            if lignes.count > Self.lignesMax {
                lignes = Array(lignes.suffix(Self.lignesMax))
                try? (lignes.joined(separator: "\n") + "\n").write(to: fichier, atomically: true, encoding: .utf8)
            }
            return Array(lignes.suffix(n).reversed())
        }
    }

    func vider() {
        file.sync { try? FileManager.default.removeItem(at: fichier) }
    }
}

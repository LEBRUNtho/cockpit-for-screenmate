import Foundation
import CGigue

/// Un hôte de la liste : « 100.100.100.100 », « boitier.local », « 192.168.43.1:8888 », « [fd7a::1]:8888 ».
public struct PointAcces: Equatable, Hashable, Sendable, CustomStringConvertible {
    public static let portParDefaut: UInt16 = 8888

    public var hote: String
    public var port: UInt16

    public init(hote: String, port: UInt16 = PointAcces.portParDefaut) {
        self.hote = hote
        self.port = port
    }

    /// Analyse une saisie de l'utilisateur. Renvoie nil si vide ou invalide.
    public static func analyser(_ saisie: String) -> PointAcces? {
        var s = saisie.trimmingCharacters(in: .whitespacesAndNewlines)
        for prefixe in ["ws://", "http://"] where s.lowercased().hasPrefix(prefixe) {
            s.removeFirst(prefixe.count)
        }
        if let barre = s.firstIndex(of: "/") { s = String(s[..<barre]) }
        guard !s.isEmpty, !s.contains(" ") else { return nil }

        if s.hasPrefix("[") { // IPv6 entre crochets, port facultatif
            guard let fin = s.firstIndex(of: "]") else { return nil }
            let h = String(s[s.index(after: s.startIndex)..<fin])
            let apres = s[s.index(after: fin)...]
            guard !h.isEmpty else { return nil }
            if apres.isEmpty { return PointAcces(hote: h) }
            guard apres.hasPrefix(":"), let p = UInt16(apres.dropFirst()), p > 0 else { return nil }
            return PointAcces(hote: h, port: p)
        }
        let morceaux = s.split(separator: ":", omittingEmptySubsequences: false)
        switch morceaux.count {
        case 1:
            return PointAcces(hote: s)
        case 2:
            guard !morceaux[0].isEmpty, let p = UInt16(morceaux[1]), p > 0 else { return nil }
            return PointAcces(hote: String(morceaux[0]), port: p)
        default:
            return PointAcces(hote: s) // IPv6 nue, port par défaut
        }
    }

    var hotePourURL: String { hote.contains(":") ? "[\(hote)]" : hote }

    public func url(chemin: String, schema: String = "ws") -> URL? {
        URL(string: "\(schema)://\(hotePourURL):\(port)\(chemin)")
    }

    public var description: String {
        port == PointAcces.portParDefaut ? hote : "\(hotePourURL):\(port)"
    }
}

/// Machine d'états pure de la reconnexion : quel hôte essayer, après quel délai.
///
/// - Chaque échec passe à l'hôte suivant de la liste.
/// - Le délai croît à chaque tour complet de la liste : 1 s, 2 s, 4 s, 8 s puis 10 s (plafond).
///   Avec un seul hôte : 1, 2, 4, 8, 10, 10… Avec deux : 1, 1, 2, 2, 4, 4…
/// - Une connexion qui a vraiment reçu du son remet le compteur à zéro et garde l'hôte
///   (il sera réessayé en premier).
public struct PlanReconnexion: Equatable, Sendable {
    public private(set) var hotes: [PointAcces]
    public private(set) var index: Int = 0
    public private(set) var echecsConsecutifs: Int = 0
    public var delaiMin: TimeInterval = 1
    public var delaiMax: TimeInterval = 10

    public init(hotes: [PointAcces]) {
        self.hotes = hotes
    }

    public var hoteCourant: PointAcces? { hotes.isEmpty ? nil : hotes[index % hotes.count] }

    /// À appeler quand une connexion a reçu au moins une trame.
    public mutating func succes() {
        echecsConsecutifs = 0
    }

    /// Enregistre un échec ; renvoie le prochain hôte et le délai d'attente avant de l'essayer.
    public mutating func echec() -> (hote: PointAcces, delai: TimeInterval)? {
        guard !hotes.isEmpty else { return nil }
        echecsConsecutifs += 1
        index = (index + 1) % hotes.count
        return (hotes[index], delai(pourEchec: echecsConsecutifs))
    }

    public func delai(pourEchec n: Int) -> TimeInterval {
        guard n > 0, !hotes.isEmpty else { return 0 }
        let tour = (n - 1) / hotes.count
        let d = delaiMin * pow(2, Double(min(tour, 16)))
        return min(d, delaiMax)
    }

    /// Remplace la liste en gardant si possible l'hôte courant ; repart à zéro.
    public mutating func remplacerHotes(_ nouveaux: [PointAcces]) {
        let courant = hoteCourant
        hotes = nouveaux
        index = courant.flatMap { nouveaux.firstIndex(of: $0) } ?? 0
        echecsConsecutifs = 0
    }

    /// Recommence au premier hôte de la liste (démarrage).
    public mutating func reinitialiser() {
        index = 0
        echecsConsecutifs = 0
    }
}

/// Détection de flux figé : aucune trame depuis `seuil` secondes alors que la connexion est ouverte.
public struct SurveillanceFlux: Sendable {
    public var seuil: TimeInterval
    public private(set) var derniereActivite: TimeInterval

    public init(seuil: TimeInterval = 3, maintenant: TimeInterval) {
        self.seuil = seuil
        self.derniereActivite = maintenant
    }

    public mutating func activite(_ maintenant: TimeInterval) { derniereActivite = maintenant }

    public func estFige(_ maintenant: TimeInterval) -> Bool { maintenant - derniereActivite >= seuil }
}

/// Passerelle du Wi-Fi de l'iPhone. En CarPlay sans fil, le Wi-Fi EST le boîtier : c'est le chemin direct,
/// sans Tailscale. L'adresse change d'un démarrage du boîtier à l'autre, d'où la lecture à chaque connexion.
public enum PasserelleWifi {
    public static func adresse(interface: String = "en0") -> String? {
        var t = [CChar](repeating: 0, count: 64)
        return passerelle_wifi(interface, &t, t.count) == 1 ? String(cString: t) : nil
    }
}

import Foundation

/// Format du flux `ws://<boîtier>:8888/audio` (relevé du 05/12/2026).
public enum FormatAudio {
    public static let frequence: Double = 48_000
    public static let canaux = 2
    public static let octetsParEchantillon = 2
    public static let octetsParTrameAudio = canaux * octetsParEchantillon          // 4
    /// Un message WebSocket = 960 trames = 20 ms = 3840 octets.
    public static let tramesParMessage = 960
    public static let octetsParMessage = tramesParMessage * octetsParTrameAudio     // 3840

    public static func trames(pourMillisecondes ms: Double) -> Int {
        Int((ms * frequence / 1000).rounded())
    }

    public static func millisecondes(pourTrames trames: Int) -> Double {
        Double(trames) * 1000 / frequence
    }
}

/// Réglages de latence et calcul du seuil de rattrapage.
public enum Latence {
    public static let minimumMs = 40
    public static let maximumMs = 3000
    public static let parDefautMs = 1000

    public static func borner(_ ms: Int) -> Int { min(max(ms, minimumMs), maximumMs) }

    /// Seuil au-delà duquel on jette l'excédent : cible + marge, marge = cible bornée à [60, 120] ms
    /// (le client du fabricant utilise cible + 120 ms).
    public static func maximumMs(pourCible cible: Int) -> Int {
        let c = borner(cible)
        return c + min(max(c, 60), 1000)
    }
}

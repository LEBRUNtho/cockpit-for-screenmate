import Foundation
import CGigue

/// Statistiques lisibles depuis l'interface.
public struct StatsTampon: Equatable, Sendable {
    public var niveauMs: Double
    public var sousAlimentations: UInt64
    public var rattrapages: UInt64
    public var jeteesMs: Double
    public var refuseesMs: Double
    public var recuesTrames: UInt64
    public var renduesTrames: UInt64
    public var enAttente: Bool

    public init(niveauMs: Double, sousAlimentations: UInt64, rattrapages: UInt64, jeteesMs: Double, refuseesMs: Double,
                recuesTrames: UInt64, renduesTrames: UInt64, enAttente: Bool) {
        self.niveauMs = niveauMs; self.sousAlimentations = sousAlimentations; self.rattrapages = rattrapages
        self.jeteesMs = jeteesMs; self.refuseesMs = refuseesMs; self.recuesTrames = recuesTrames
        self.renduesTrames = renduesTrames; self.enAttente = enAttente
    }

    public static let zero = StatsTampon(niveauMs: 0, sousAlimentations: 0, rattrapages: 0, jeteesMs: 0,
                                         refuseesMs: 0, recuesTrames: 0, renduesTrames: 0, enAttente: true)
}

/// Enveloppe Swift du tampon de gigue C. Le pointeur `brut` est ce que le bloc de rendu audio
/// doit capturer (aucune opération Swift coûteuse ni ARC sur le fil audio).
public final class TamponGigue: @unchecked Sendable {
    public let brut: OpaquePointer

    /// Capacité par défaut : 262 144 trames ≈ 5,5 s (de quoi tenir une réserve de 3 s plus sa marge).
    public init(capaciteTrames: UInt32 = 262_144) {
        guard let p = gigue_creer(capaciteTrames) else { fatalError("gigue_creer : mémoire insuffisante") }
        brut = p
        configurer(cibleMs: Latence.parDefautMs)
    }

    deinit { gigue_detruire(brut) }

    public var capaciteTrames: Int { Int(gigue_capacite(brut)) }

    public func configurer(cibleMs: Int) {
        let c = Latence.borner(cibleMs)
        gigue_configurer(brut,
                         UInt32(FormatAudio.trames(pourMillisecondes: Double(c))),
                         UInt32(FormatAudio.trames(pourMillisecondes: Double(Latence.maximumMs(pourCible: c)))))
    }

    public func reglerGain(_ g: Float) { gigue_regler_gain(brut, g) }
    public func demanderVidage() { gigue_demander_vidage(brut) }
    public func viderHorsRendu() { gigue_vider_hors_rendu(brut) }

    @discardableResult
    public func ecrire(_ echantillons: UnsafePointer<Int16>, trames: Int) -> Int {
        Int(gigue_ecrire_s16(brut, echantillons, UInt32(trames)))
    }

    /// Point d'entrée du fil audio : ne capture que le pointeur brut (pas d'ARC, pas d'allocation).
    @inline(__always)
    public static func rendre(brut: OpaquePointer, gauche: UnsafeMutablePointer<Float>,
                              droite: UnsafeMutablePointer<Float>, trames: UInt32) {
        gigue_rendre(brut, gauche, droite, trames)
    }

    /// Pour les tests et le rendu hors AVAudioEngine.
    public func rendre(gauche: UnsafeMutablePointer<Float>, droite: UnsafeMutablePointer<Float>, trames: Int) {
        gigue_rendre(brut, gauche, droite, UInt32(trames))
    }

    public var stats: StatsTampon {
        var s = gigue_stats_t()
        gigue_lire_stats(brut, &s)
        return StatsTampon(niveauMs: FormatAudio.millisecondes(pourTrames: Int(s.niveau_trames)),
                           sousAlimentations: s.sous_alimentations,
                           rattrapages: s.rattrapages,
                           jeteesMs: FormatAudio.millisecondes(pourTrames: Int(s.trames_jetees)),
                           refuseesMs: FormatAudio.millisecondes(pourTrames: Int(s.trames_refusees)),
                           recuesTrames: s.trames_ecrites,
                           renduesTrames: s.trames_rendues,
                           enAttente: s.en_attente != 0)
    }
}

import Foundation

/// Latence automatique : part d'une cible adaptée au chemin, monte d'un cran à chaque épisode de trous,
/// redescend lentement quand tout va bien.
///
/// Mesure du 05/12/2026 en liaison directe (capture de 145 s côté boîtier, Wi-Fi 2,4 GHz partagé avec
/// l'image CarPlay) : le boîtier lui-même émet avec jusqu'à 127 ms d'irrégularité, et vu des accusés de
/// réception de l'iPhone le retard atteint 204 ms (99 %) et 456 ms (pire cas). Simulation sur cette
/// capture : 3 trous à 120, 160 ou 200 ms, 1 à 250 ms, 0 à 300 ms. D'où un départ à 200 ms (cinq fois
/// moins que le tampon de 1 s d'avant) et une montée par crans de 60 ms qui trouve seule le bon niveau.
public struct LatenceAuto: Equatable, Sendable {
    public struct Profil: Equatable, Sendable {
        public var baseMs: Int
        public var plafondMs: Int
        public var cranMs: Int
        /// Durée sans trou avant de redescendre d'un pas.
        public var calme: TimeInterval
        public var redescenteMs: Int

        public init(baseMs: Int, plafondMs: Int, cranMs: Int, calme: TimeInterval, redescenteMs: Int) {
            self.baseMs = baseMs; self.plafondMs = plafondMs; self.cranMs = cranMs
            self.calme = calme; self.redescenteMs = redescenteMs
        }

        public static let direct = Profil(baseMs: 200, plafondMs: 600, cranMs: 60, calme: 240, redescenteMs: 20)
        public static let distant = Profil(baseMs: 1000, plafondMs: 3000, cranMs: 300, calme: 300, redescenteMs: 50)

        public static func pour(_ chemin: Chemin) -> Profil { chemin == .direct ? .direct : .distant }
    }

    /// Des trous rapprochés (même incident réseau) ne comptent qu'une fois.
    public static let regroupement: TimeInterval = 4

    public let profil: Profil
    public private(set) var cibleMs: Int
    public private(set) var episodes: Int = 0
    private var dernierTrou: TimeInterval?
    private var dernierMouvement: TimeInterval

    /// `apprise` : cible retenue lors d'un trajet précédent sur ce chemin (nil = aucune).
    public init(profil: Profil, apprise: Int? = nil, maintenant: TimeInterval) {
        self.profil = profil
        cibleMs = min(max(apprise ?? profil.baseMs, profil.baseMs), profil.plafondMs)
        dernierMouvement = maintenant
    }

    /// À appeler quand le tampon s'est vidé en cours de lecture. Renvoie vrai si la cible a changé.
    @discardableResult
    public mutating func trou(_ maintenant: TimeInterval) -> Bool {
        if let d = dernierTrou, maintenant - d < Self.regroupement {
            dernierTrou = maintenant
            return false
        }
        dernierTrou = maintenant
        dernierMouvement = maintenant
        episodes += 1
        let avant = cibleMs
        cibleMs = min(cibleMs + profil.cranMs, profil.plafondMs)
        return cibleMs != avant
    }

    /// À appeler régulièrement. Renvoie vrai si la cible a changé (redescente).
    @discardableResult
    public mutating func tic(_ maintenant: TimeInterval) -> Bool {
        guard cibleMs > profil.baseMs, maintenant - dernierMouvement >= profil.calme else { return false }
        dernierMouvement = maintenant
        cibleMs = max(cibleMs - profil.redescenteMs, profil.baseMs)
        return true
    }
}

/// Repère un flux muet (rien ne joue sur le boîtier) : sert à ne pas brûler des données mobiles
/// pour du silence quand le son passe par Tailscale.
public struct DetecteurSilence: Sendable {
    /// En dessous de cette amplitude (sur 32 768), on considère que c'est du silence.
    public var seuil: Int16 = 6
    public private(set) var dernierSon: TimeInterval

    public init(maintenant: TimeInterval) { dernierSon = maintenant }

    public mutating func reinitialiser(_ maintenant: TimeInterval) { dernierSon = maintenant }

    /// Examine un échantillon sur 16 (assez pour ne rater aucun son réel, coût négligeable).
    public mutating func observer(_ echantillons: UnsafePointer<Int16>, trames: Int, maintenant: TimeInterval) {
        var i = 0
        let n = trames * 2
        while i < n {
            let v = echantillons[i]
            if v > seuil || v < -seuil { dernierSon = maintenant; return }
            i += 16
        }
    }

    public func dureeSilence(_ maintenant: TimeInterval) -> TimeInterval { max(0, maintenant - dernierSon) }
}

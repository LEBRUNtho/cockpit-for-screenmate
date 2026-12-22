import Foundation

/// Ce que joue le boîtier : réponse de `GET http://<boîtier>:8889/etat` (protocole figé le 05/12/2026).
public struct EtatMedia: Codable, Equatable, Sendable {
    public struct Capacites: Codable, Equatable, Sendable {
        public var suivant: Bool
        public var precedent: Bool
        public var deplacer: Bool

        public init(suivant: Bool = false, precedent: Bool = false, deplacer: Bool = false) {
            self.suivant = suivant; self.precedent = precedent; self.deplacer = deplacer
        }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            suivant = (try? c.decode(Bool.self, forKey: .suivant)) ?? false
            precedent = (try? c.decode(Bool.self, forKey: .precedent)) ?? false
            deplacer = (try? c.decode(Bool.self, forKey: .deplacer)) ?? false
        }
    }

    public var version: Int
    public var lecture: Bool
    public var titre: String?
    public var artiste: String?
    public var appli: String?
    public var dureeMs: Int?
    public var positionMs: Int?
    /// Instant (horloge du boîtier, millisecondes) où `positionMs` a été relevée.
    public var positionAMs: Int64
    public var vitesse: Double
    /// Empreinte de la pochette : change quand l'image change, nil s'il n'y en a pas.
    public var pochette: String?
    public var peut: Capacites

    enum CodingKeys: String, CodingKey {
        case version, lecture, titre, artiste, appli, vitesse, pochette, peut
        case dureeMs = "duree_ms", positionMs = "position_ms", positionAMs = "position_a_ms"
    }

    public init(version: Int, lecture: Bool, titre: String? = nil, artiste: String? = nil, appli: String? = nil,
                dureeMs: Int? = nil, positionMs: Int? = nil, positionAMs: Int64 = 0, vitesse: Double = 1,
                pochette: String? = nil, peut: Capacites = Capacites()) {
        self.version = version; self.lecture = lecture; self.titre = titre; self.artiste = artiste
        self.appli = appli; self.dureeMs = dureeMs; self.positionMs = positionMs; self.positionAMs = positionAMs
        self.vitesse = vitesse; self.pochette = pochette; self.peut = peut
    }

    /// Décodage tolérant : seul `version` est exigé, le reste a une valeur neutre s'il manque ou vaut null.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decode(Int.self, forKey: .version)
        lecture = (try? c.decode(Bool.self, forKey: .lecture)) ?? false
        titre = Self.texte(try? c.decodeIfPresent(String.self, forKey: .titre))
        artiste = Self.texte(try? c.decodeIfPresent(String.self, forKey: .artiste))
        appli = Self.texte(try? c.decodeIfPresent(String.self, forKey: .appli))
        dureeMs = (try? c.decodeIfPresent(Int.self, forKey: .dureeMs)).flatMap { $0 }.flatMap { $0 > 0 ? $0 : nil }
        positionMs = (try? c.decodeIfPresent(Int.self, forKey: .positionMs)).flatMap { $0 }.flatMap { $0 >= 0 ? $0 : nil }
        positionAMs = (try? c.decode(Int64.self, forKey: .positionAMs)) ?? 0
        let v = (try? c.decode(Double.self, forKey: .vitesse)) ?? 1
        vitesse = v.isFinite && v > 0 ? v : 1
        pochette = Self.texte(try? c.decodeIfPresent(String.self, forKey: .pochette))
        peut = (try? c.decode(Capacites.self, forKey: .peut)) ?? Capacites()
    }

    private static func texte(_ t: String??) -> String? {
        guard let s = t ?? nil else { return nil }
        let net = s.trimmingCharacters(in: .whitespacesAndNewlines)
        return net.isEmpty ? nil : net
    }

    /// Vrai s'il y a quelque chose à afficher (un titre au moins).
    public var aUnContenu: Bool { titre != nil }

    /// Position entendue à l'instant `maintenantBoitierMs` (horloge du boîtier), en millisecondes.
    /// `retardAudioMs` : ce que l'oreille a de retard sur le boîtier (tampon + Bluetooth) ; on le retranche
    /// pour que la barre montre ce qu'on ENTEND, pas ce que le boîtier joue.
    public func position(maintenantBoitierMs: Double, retardAudioMs: Double = 0) -> Double? {
        guard let p = positionMs else { return nil }
        var pos = Double(p)
        if lecture {
            let age = max(0, maintenantBoitierMs - Double(positionAMs))
            pos += age * vitesse - retardAudioMs * vitesse
        }
        if let d = dureeMs { pos = min(pos, Double(d)) }
        return max(0, pos)
    }
}

/// Relie l'horloge du boîtier à celle de l'iPhone sans rien exiger du protocole.
///
/// À chaque réponse, `reçu − position_a` majore l'écart réel entre les deux horloges (une position est
/// toujours relevée AVANT d'être reçue). Le plus petit écart observé est donc la meilleure estimation ;
/// il devient juste dès qu'une réponse porte une position fraîche (changement de lecture, déplacement…).
/// Si `position_a` est une heure murale (millisecondes depuis 1970), on suppose en plus les deux horloges
/// à l'heure à 2 s près, ce qui évite de croire fraîche une position ancienne à la toute première réponse.
public struct HorlogeBoitier: Equatable, Sendable {
    /// iPhone (secondes depuis le démarrage) − boîtier (secondes).
    public private(set) var ecart: Double?
    public static let toleranceMurale: Double = 2

    public init() {}

    public mutating func observer(positionAMs: Int64, recuA local: TimeInterval, heureMurale: TimeInterval) {
        guard positionAMs > 0 else { return }
        var e = local - Double(positionAMs) / 1000
        if positionAMs > 1_000_000_000_000 {          // heure murale : après 2001 en millisecondes
            e = min(e, local - heureMurale + Self.toleranceMurale)
        }
        ecart = min(ecart ?? e, e)
    }

    public func maintenantBoitierMs(local: TimeInterval) -> Double? {
        ecart.map { (local - $0) * 1000 }
    }

    public mutating func reinitialiser() { ecart = nil }
}

/// Quels boutons montrer sur l'écran verrouillé : iOS n'affiche qu'une paire à la fois.
public enum BoutonsSysteme: String, Equatable, Sendable {
    case sauts      // reculer / avancer de 10 s
    case pistes     // précédent / suivant
    case aucun
}

public enum PreferenceBoutons: String, CaseIterable, Sendable {
    case auto, sauts, pistes
}

public enum ChoixCommandes {
    /// Au-delà de cette durée, un contenu est traité comme un podcast ou une vidéo longue.
    public static let dureeLongueMs = 8 * 60 * 1000
    public static let sautSecondes = 10

    public static func choisir(_ etat: EtatMedia?, preference: PreferenceBoutons = .auto) -> BoutonsSysteme {
        guard let etat, etat.aUnContenu else { return .aucun }
        let pistes = etat.peut.suivant || etat.peut.precedent
        let sauts = etat.peut.deplacer
        switch preference {
        case .sauts: return sauts ? .sauts : (pistes ? .pistes : .aucun)
        case .pistes: return pistes ? .pistes : (sauts ? .sauts : .aucun)
        case .auto:
            guard sauts else { return pistes ? .pistes : .aucun }
            guard pistes else { return .sauts }
            // Les deux sont possibles : ±10 s pour le long (ou de durée inconnue), pistes pour la musique.
            if let d = etat.dureeMs, d < dureeLongueMs { return .pistes }
            return .sauts
        }
    }
}

/// Commandes de `POST /commande/…`.
public enum CommandeBoitier: Equatable, Sendable {
    case lecture, pause, basculer, suivant, precedent
    case avancer(secondes: Int)
    case reculer(secondes: Int)
    case aller(ms: Int)

    public var chemin: String {
        switch self {
        case .lecture: return "/commande/lecture"
        case .pause: return "/commande/pause"
        case .basculer: return "/commande/basculer"
        case .suivant: return "/commande/suivant"
        case .precedent: return "/commande/precedent"
        case .avancer(let s): return "/commande/avancer?s=\(max(1, s))"
        case .reculer(let s): return "/commande/reculer?s=\(max(1, s))"
        case .aller(let ms): return "/commande/aller?ms=\(max(0, ms))"
        }
    }
}

public enum ResultatCommande: Equatable, Sendable {
    case ok
    case refuse(String)     // le boîtier a répondu non (409, 422…), avec sa raison
    case injoignable        // pas de service média à cette adresse

    public var reussi: Bool { self == .ok }
}

/// Liens que le boîtier accepte d'ouvrir (YouTube seulement).
public enum LienCockpit {
    public static let hotesAcceptes: Set<String> = ["youtube.com", "www.youtube.com", "m.youtube.com",
                                                    "music.youtube.com", "youtu.be"]

    public static func valider(_ texte: String) -> URL? {
        let net = texte.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let u = URL(string: net), let schema = u.scheme?.lowercased(), schema == "https" || schema == "http",
              let hote = u.host?.lowercased(), hotesAcceptes.contains(hote) else { return nil }
        guard schema == "http", var c = URLComponents(url: u, resolvingAgainstBaseURL: false) else { return u }
        c.scheme = "https"
        return c.url ?? u
    }

    /// Premier lien acceptable dans un texte partagé (« Regarde ça : https://youtu.be/… »).
    public static func extraire(de texte: String) -> URL? {
        if let direct = valider(texte) { return direct }
        for mot in texte.split(whereSeparator: { $0.isWhitespace || $0 == "<" || $0 == ">" || $0 == "\"" }) {
            if let u = valider(String(mot)) { return u }
        }
        return nil
    }
}

/// Constantes du boîtier connues sans réglage (utiles aux extensions, qui n'ont pas accès aux réglages).
public enum Boitier {
    /// En-tête du code d'association affiché par Cockpit (⚙ > Avancé > Code du Compagnon).
    public static let enteteCode = "X-Cockpit-Code"
    private static let verrou = NSLock()
    nonisolated(unsafe) private static var codeCourant: String?

    /// Code saisi dans l'appli. Les extensions ne le connaissent pas (pas de groupe d'applis) : le boîtier les
    /// reconnaît à l'adresse de l'iPhone, une fois que l'appli s'est présentée.
    public static var code: String? {
        get { verrou.lock(); defer { verrou.unlock() }; return codeCourant }
        set { verrou.lock(); codeCourant = (newValue?.isEmpty ?? true) ? nil : newValue; verrou.unlock() }
    }

    public static func signer(_ r: inout URLRequest) {
        if let code { r.setValue(code, forHTTPHeaderField: enteteCode) }
    }

    public static let portMedia = 8889

    /// Adresses à essayer quand on ne sait rien d'autre : le Wi-Fi du boîtier.
    public static func hotesProbables() -> [String] {
        CandidatsDirects.ordonner(sousReseau: InterfaceWifi.sousReseau(), passerelle: PasserelleWifi.adresse(),
                                                bonjour: [], memoire: nil).map(\.adresse.description)
    }
}

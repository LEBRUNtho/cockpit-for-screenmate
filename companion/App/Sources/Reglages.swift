import Foundation
import EnceinteCore

/// Réglages persistants (UserDefaults). Aucune donnée ne sort de l'iPhone.
@MainActor
final class Reglages: ObservableObject {
    static let partage = Reglages()

    /// Adresses de secours (boîtier par Tailscale, facultatif) : aucune au départ. L'adresse directe (Wi-Fi du boîtier) n'est JAMAIS dans
    /// cette liste : elle est tirée au hasard par le boîtier à chaque démarrage et trouvée toute seule.
    static let hotesParDefaut = [String]()

    private let d = UserDefaults.standard
    private enum Cle {
        static let latenceAuto = "latenceAuto"
        static let latence = "latenceMs2"
        static let hotes = "hotes"
        static let code = "codeCockpit"
        static let horsBluetooth = "jouerHorsBluetooth"
        static let economie = "economieDonnees"
        static let dernierDirect = "dernierDirect"
        static let apprise = "cibleApprise."
        static let guideFait = "automatisationFaite"
        static let accueilVu = "accueilVu"
        static let boutons = "boutonsEcranVerrouille"
    }

    /// Latence réglée toute seule selon le chemin (recommandé).
    @Published var latenceAuto: Bool { didSet { d.set(latenceAuto, forKey: Cle.latenceAuto) } }

    /// Latence manuelle (option avancée, utilisée seulement si `latenceAuto` est coupé).
    @Published var latenceMs: Int {
        didSet {
            let b = Latence.borner(latenceMs)
            if b != latenceMs { latenceMs = b; return }
            d.set(latenceMs, forKey: Cle.latence)
        }
    }

    /// Adresses de secours essayées dans l'ordre (« hôte » ou « hôte:port ») après la liaison directe.
    @Published var hotes: [String] { didSet { d.set(hotes, forKey: Cle.hotes) } }

    /// Code affiché par Cockpit (⚙ > Avancé), pour la télécommande. Le son, lui, n'en a pas besoin.
    @Published var code: String { didSet { d.set(code, forKey: Cle.code); Boitier.code = code } }

    /// Essais : jouer même si la sortie n'est ni Bluetooth ni CarPlay (haut-parleur, filaire…).
    @Published var jouerHorsBluetooth: Bool { didSet { d.set(jouerHorsBluetooth, forKey: Cle.horsBluetooth) } }

    /// Par Tailscale, s'arrêter quand rien ne joue sur le boîtier (le flux muet coûte autant que la musique).
    @Published var economieDonnees: Bool { didSet { d.set(economieDonnees, forKey: Cle.economie) } }

    /// L'utilisateur a indiqué avoir créé l'automatisation Raccourcis.
    @Published var automatisationFaite: Bool { didSet { d.set(automatisationFaite, forKey: Cle.guideFait) } }

    @Published var accueilVu: Bool { didSet { d.set(accueilVu, forKey: Cle.accueilVu) } }

    /// Boutons de l'écran verrouillé : choix automatique, ou toujours ±10 s, ou toujours précédent/suivant.
    @Published var boutons: PreferenceBoutons { didSet { d.set(boutons.rawValue, forKey: Cle.boutons) } }

    /// Dernière adresse directe qui a marché (essayée si elle appartient encore au Wi-Fi courant).
    var dernierDirect: String? {
        get { d.string(forKey: Cle.dernierDirect) }
        set { d.set(newValue, forKey: Cle.dernierDirect) }
    }

    private init() {
        latenceAuto = d.object(forKey: Cle.latenceAuto) as? Bool ?? true
        latenceMs = Latence.borner(d.object(forKey: Cle.latence) as? Int ?? Latence.parDefautMs)
        jouerHorsBluetooth = d.bool(forKey: Cle.horsBluetooth)
        economieDonnees = d.object(forKey: Cle.economie) as? Bool ?? true
        automatisationFaite = d.bool(forKey: Cle.guideFait)
        accueilVu = d.bool(forKey: Cle.accueilVu)
        boutons = PreferenceBoutons(rawValue: d.string(forKey: Cle.boutons) ?? "") ?? .auto
        hotes = d.stringArray(forKey: Cle.hotes) ?? Reglages.hotesParDefaut
        code = d.string(forKey: Cle.code) ?? ""
        Boitier.code = code
    }

    var pointsSecours: [PointAcces] { hotes.compactMap(PointAcces.analyser) }

    func reinitialiserHotes() { hotes = Reglages.hotesParDefaut }

    func cibleApprise(_ chemin: Chemin) -> Int? { d.object(forKey: Cle.apprise + chemin.rawValue) as? Int }
    func retenirCible(_ ms: Int, _ chemin: Chemin) { d.set(ms, forKey: Cle.apprise + chemin.rawValue) }
    func oublierCibles() { for c in [Chemin.direct, .tailscale, .autre] { d.removeObject(forKey: Cle.apprise + c.rawValue) } }
}

/// Noms de l'appli, définis à un seul endroit : project.yml (APP_DISPLAY_NAME et APP_NOM_COMPLET).
enum Identite {
    /// « Cockpit Compagnon » : titres, lecture en cours.
    static var nom: String {
        Bundle.main.object(forInfoDictionaryKey: "NomComplet") as? String ?? nomCourt
    }
    /// « Compagnon » : sous l'icône.
    static var nomCourt: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "Compagnon"
    }
    static var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?"
    }
}

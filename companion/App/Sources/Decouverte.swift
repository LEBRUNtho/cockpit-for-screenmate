import Foundation
import EnceinteCore

/// Trouve l'adresse du boîtier sur son propre Wi-Fi (liaison CarPlay sans fil), sans rien saisir.
///
/// Quatre moyens, du plus sûr au plus grossier :
///  1. la passerelle du Wi-Fi lue dans la table de routage (le boîtier EST la passerelle) ;
///  2. Bonjour : pendant une session CarPlay le boîtier s'annonce en `_airplay._tcp` ;
///  3. la dernière adresse directe qui a marché, si elle appartient encore au Wi-Fi courant ;
///  4. en dernier recours, en voiture seulement : un tour des 253 adresses du petit réseau du boîtier.
/// Toute adresse est filtrée par le sous-réseau courant, puis confirmée par une vraie connexion.
@MainActor
final class DecouverteBoitier: NSObject, ObservableObject {
    struct Releve: Equatable {
        var wifi: String = "aucun"
        var passerelle: String = String(localized: "non lue")
        var bonjour: [String] = []
        var memoire: String = "aucune"
        var balayage: String = String(localized: "pas fait")
    }

    @Published private(set) var releve = Releve()

    private let reglages: Reglages
    private let navigateur = NetServiceBrowser()
    private var services: [NetService] = []
    private var adressesBonjour: [String: [String]] = [:]
    private var ecoute = false
    private var trouvesParBalayage: [String] = []
    private var reseauBalaye: SousReseau?
    private var balayageEnCours = false
    private let file = DispatchQueue(label: "compagnon.decouverte", qos: .utility)

    init(reglages: Reglages) {
        self.reglages = reglages
        super.init()
        navigateur.delegate = self
    }

    // MARK: - Bonjour

    func demarrerEcoute() {
        guard !ecoute, !Demo.active else { return }
        ecoute = true
        navigateur.searchForServices(ofType: "_airplay._tcp.", inDomain: "local.")
    }

    func arreterEcoute() {
        guard ecoute else { return }
        ecoute = false
        navigateur.stop()
        services.forEach { $0.stop() }
        services.removeAll()
        adressesBonjour.removeAll()
    }

    // MARK: - Candidats

    /// Adresses directes à essayer maintenant, la plus sûre d'abord.
    func candidats() -> [CandidatsDirects.Candidat] {
        let reseau = InterfaceWifi.sousReseau()
        let passerelle = PasserelleWifi.adresse()
        if reseau != reseauBalaye { trouvesParBalayage = []; }
        // Les annonces dont le nom contient « screenmate » passent devant les autres appareils AirPlay.
        let bonjour = adressesBonjour.sorted { a, b in
            let pa = a.key.lowercased().contains("screenmate"), pb = b.key.lowercased().contains("screenmate")
            return pa == pb ? a.key < b.key : pa
        }.flatMap(\.value)
        let liste = CandidatsDirects.ordonner(sousReseau: reseau, passerelle: passerelle, bonjour: bonjour,
                                              memoire: reglages.dernierDirect, balayage: trouvesParBalayage)
        var r = releve
        r.wifi = reseau.map { "\($0.adresse) (\(max(0, $0.taille)) adresses)" } ?? String(localized: "aucun")
        r.passerelle = passerelle ?? (reseau == nil ? String(localized: "pas de Wi-Fi") : String(localized: "non lue (refusée par iOS ?)"))
        r.bonjour = adressesBonjour.map { "\($0.key) : \($0.value.joined(separator: ", "))" }.sorted()
        r.memoire = reglages.dernierDirect ?? String(localized: "aucune")
        if r != releve { releve = r }
        return liste
    }

    /// Dernier recours : essaie toutes les adresses du Wi-Fi courant sur le port du boîtier.
    /// Une seule fois par réseau, et seulement si le réseau est petit (254 adresses au plus).
    func balayerSiUtile(fin: @escaping @MainActor (Bool) -> Void) {
        guard !balayageEnCours, !Demo.active, let reseau = InterfaceWifi.sousReseau(), reseau != reseauBalaye else { fin(false); return }
        let cibles = reseau.voisinsPossibles().map { PointAcces(hote: $0.description) }
        guard !cibles.isEmpty else { releve.balayage = String(localized: "réseau trop grand"); fin(false); return }
        balayageEnCours = true
        reseauBalaye = reseau
        releve.balayage = String(localized: "en cours…")
        SondeTCP.essayer(cibles, parPaquetsDe: 48, delai: 0.8, file: file) { trouves in
            Task { @MainActor in
                self.balayageEnCours = false
                self.trouvesParBalayage = trouves.map(\.hote)
                self.releve.balayage = trouves.isEmpty ? "rien trouvé" : "trouvé : " + trouves.map(\.hote).joined(separator: ", ")
                fin(!trouves.isEmpty)
            }
        }
    }
}

extension DecouverteBoitier: NetServiceBrowserDelegate, NetServiceDelegate {
    nonisolated func netServiceBrowser(_ browser: NetServiceBrowser, didFind service: NetService, moreComing: Bool) {
        MainActor.assumeIsolated {
            guard services.count < 12 else { return }
            service.delegate = self
            services.append(service)
            service.resolve(withTimeout: 5)
        }
    }

    nonisolated func netServiceBrowser(_ browser: NetServiceBrowser, didRemove service: NetService, moreComing: Bool) {
        MainActor.assumeIsolated {
            adressesBonjour[service.name] = nil
            services.removeAll { $0 == service }
        }
    }

    nonisolated func netServiceDidResolveAddress(_ sender: NetService) {
        MainActor.assumeIsolated {
            var liste: [String] = []
            for donnees in sender.addresses ?? [] {
                donnees.withUnsafeBytes { brut in
                    guard brut.count >= MemoryLayout<sockaddr_in>.size,
                          let sa = brut.baseAddress?.assumingMemoryBound(to: sockaddr_in.self),
                          sa.pointee.sin_family == sa_family_t(AF_INET) else { return }
                    liste.append(AdresseIPv4(valeur: UInt32(bigEndian: sa.pointee.sin_addr.s_addr)).description)
                }
            }
            if !liste.isEmpty { adressesBonjour[sender.name] = liste }
        }
    }

    nonisolated func netService(_ sender: NetService, didNotResolve errorDict: [String: NSNumber]) {}
    nonisolated func netServiceBrowser(_ browser: NetServiceBrowser, didNotSearch errorDict: [String: NSNumber]) {
        MainActor.assumeIsolated { ecoute = false }
    }
}

/// Mode démonstration (simulateur uniquement) : états figés pour les captures d'écran, AUCUN son, aucun réseau.
/// Lancement : `-demo lecture|arret|tailscale|recherche|appel|horsvoiture`, `-ecran reglages|guide|diagnostic`.
enum Demo {
    static let scenario: String? = {
        #if targetEnvironment(simulator)
        return UserDefaults.standard.string(forKey: "demo") ?? "arret"
        #else
        return nil
        #endif
    }()
    static var active: Bool { scenario != nil }
    static var ecran: String? { UserDefaults.standard.string(forKey: "ecran") }
}

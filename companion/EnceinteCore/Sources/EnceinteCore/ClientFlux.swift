import Foundation
import Network

/// État du client réseau, publié sur la file réseau.
public enum EtatClient: Equatable, Sendable {
    case arrete
    case connexion(PointAcces)
    case connecte(PointAcces)
    case attente(prochain: PointAcces, delai: TimeInterval, raison: String)
}

/// Client WebSocket du flux PCM, sur Network.framework (NWConnection + NWProtocolWebSocket).
///
/// Pourquoi pas URLSessionWebSocketTask : NWConnection donne la main sur TCP (TCP_NODELAY,
/// délai de connexion, keepalive), sur la classe de service, et livre chaque message dès sa
/// réception sur NOTRE file série, sans passer par la file de délégué d'URLSession ; et
/// Network.framework n'est pas soumis à ATS (pas d'exception HTTP à justifier).
///
/// Tout (état, minuteries, réception) vit sur `file` : aucun verrou.
public final class ClientFlux: @unchecked Sendable {
    public struct Reglages: Sendable {
        public var chemin = "/audio"
        public var delaiConnexion: TimeInterval = 4      // TCP + poignée de main WebSocket
        public var seuilFige: TimeInterval = 3           // aucune trame depuis 3 s -> reconnecter
        public var delaiMin: TimeInterval = 1
        public var delaiMax: TimeInterval = 10
        public init() {}
    }

    public let file: DispatchQueue
    public var surEtat: ((EtatClient) -> Void)?
    /// Appelé sur `file` pour chaque message binaire reçu.
    public var surDonnees: ((Data) -> Void)?

    public private(set) var etat: EtatClient = .arrete
    public private(set) var connexionsReussies: UInt64 = 0
    public private(set) var reconnexions: UInt64 = 0

    private var reglages: Reglages
    private var plan = PlanReconnexion(hotes: [])
    private var actif = false
    private var connexion: NWConnection?
    private var generation: UInt64 = 0
    private var surveillance = SurveillanceFlux(maintenant: 0)
    private var aRecuDesDonnees = false
    private var minuterieSurveillance: DispatchSourceTimer?
    private var minuterieReessai: DispatchWorkItem?

    public init(reglages: Reglages = Reglages(), file: DispatchQueue = DispatchQueue(label: "enceinte.reseau", qos: .userInteractive)) {
        self.reglages = reglages
        self.file = file
    }

    /// Hôte actuellement connecté (ou en cours de connexion).
    public var hoteActuel: PointAcces? {
        switch etat {
        case .connexion(let h), .connecte(let h): return h
        default: return nil
        }
    }

    // MARK: - API (appelable de n'importe quel fil)

    public func demarrer(hotes: [PointAcces]) {
        file.async { [self] in
            plan = PlanReconnexion(hotes: hotes)
            plan.delaiMin = reglages.delaiMin
            plan.delaiMax = reglages.delaiMax
            actif = true
            minuterieReessai?.cancel(); minuterieReessai = nil
            fermerConnexion()                     // redémarrage en cours de lecture (changement de réseau)
            demarrerSurveillance()
            connecter(plan.hoteCourant)
        }
    }

    public func arreter() {
        file.async { [self] in
            actif = false
            minuterieReessai?.cancel(); minuterieReessai = nil
            minuterieSurveillance?.cancel(); minuterieSurveillance = nil
            fermerConnexion()
            publier(.arrete)
        }
    }

    public func remplacerHotes(_ hotes: [PointAcces]) {
        file.async { [self] in
            plan.remplacerHotes(hotes)
        }
    }

    /// Force une reconnexion immédiate (ex. retour au premier plan, changement de réseau).
    public func reconnecterMaintenant() {
        file.async { [self] in
            guard actif else { return }
            minuterieReessai?.cancel(); minuterieReessai = nil
            if case .connecte = etat { return }
            fermerConnexion()
            connecter(plan.hoteCourant)
        }
    }

    // MARK: - Interne (sur `file`)

    private func publier(_ e: EtatClient) {
        guard e != etat else { return }
        etat = e
        surEtat?(e)
    }

    private func maintenant() -> TimeInterval { ProcessInfo.processInfo.systemUptime }

    private func demarrerSurveillance() {
        minuterieSurveillance?.cancel()
        let t = DispatchSource.makeTimerSource(queue: file)
        t.schedule(deadline: .now() + 0.25, repeating: 0.25, leeway: .milliseconds(50))
        t.setEventHandler { [weak self] in self?.verifier() }
        t.resume()
        minuterieSurveillance = t
    }

    private func verifier() {
        guard actif, connexion != nil else { return }
        let t = maintenant()
        switch etat {
        case .connexion:
            if t - surveillance.derniereActivite >= reglages.delaiConnexion {
                echouer("délai de connexion dépassé")
            }
        case .connecte:
            if surveillance.estFige(t) { echouer("flux figé (aucune trame depuis \(Int(reglages.seuilFige)) s)") }
        default:
            break
        }
    }

    private func parametres() -> NWParameters {
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        tcp.connectionTimeout = Int(reglages.delaiConnexion.rounded(.up))
        tcp.enableKeepalive = true
        tcp.keepaliveIdle = 2
        tcp.keepaliveInterval = 1
        tcp.keepaliveCount = 3
        let ws = NWProtocolWebSocket.Options()
        ws.autoReplyPing = true
        ws.maximumMessageSize = 1 << 20
        let p = NWParameters(tls: nil, tcp: tcp)
        p.defaultProtocolStack.applicationProtocols.insert(ws, at: 0)
        p.serviceClass = .responsiveData
        return p
    }

    private func connecter(_ hote: PointAcces?) {
        guard actif else { return }
        guard let hote, let url = hote.url(chemin: reglages.chemin) else {
            publier(.attente(prochain: PointAcces(hote: "?"), delai: reglages.delaiMax, raison: "aucun hôte"))
            return
        }
        generation &+= 1
        let gen = generation
        aRecuDesDonnees = false
        surveillance = SurveillanceFlux(seuil: reglages.seuilFige, maintenant: maintenant())
        let c = NWConnection(to: .url(url), using: parametres())
        connexion = c
        publier(.connexion(hote))
        c.stateUpdateHandler = { [weak self] st in
            guard let self, gen == self.generation else { return }
            switch st {
            case .ready:
                self.surveillance.activite(self.maintenant())
                self.connexionsReussies &+= 1
                self.publier(.connecte(hote))
                self.recevoir(c, gen: gen)
            case .waiting(let err):
                // Pas de route (VPN coupé, Wi-Fi absent…) : on n'attend pas, on passe au suivant.
                self.echouer("en attente : \(err.localizedDescription)")
            case .failed(let err):
                self.echouer("échec : \(err.localizedDescription)")
            case .cancelled:
                break
            default:
                break
            }
        }
        c.start(queue: file)
    }

    private func recevoir(_ c: NWConnection, gen: UInt64) {
        c.receiveMessage { [weak self] contenu, contexte, _, erreur in
            guard let self, gen == self.generation else { return }
            if let erreur {
                self.echouer("réception : \(erreur.localizedDescription)")
                return
            }
            if let meta = contexte?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata,
               meta.opcode == .close {
                self.echouer("fermé par le boîtier")
                return
            }
            if let contenu, !contenu.isEmpty {
                self.surveillance.activite(self.maintenant())
                if !self.aRecuDesDonnees {
                    self.aRecuDesDonnees = true
                    self.plan.succes()
                }
                self.surDonnees?(contenu)
            }
            if contenu == nil && contexte == nil {
                self.echouer("connexion terminée")
                return
            }
            self.recevoir(c, gen: gen)
        }
    }

    private func fermerConnexion() {
        generation &+= 1
        if let c = connexion {
            c.stateUpdateHandler = nil
            c.cancel()
        }
        connexion = nil
    }

    private func echouer(_ raison: String) {
        guard actif else { return }
        fermerConnexion()
        reconnexions &+= 1
        guard let (prochain, delai) = plan.echec() else {
            publier(.attente(prochain: PointAcces(hote: "?"), delai: reglages.delaiMax, raison: "aucun hôte"))
            return
        }
        publier(.attente(prochain: prochain, delai: delai, raison: raison))
        minuterieReessai?.cancel()
        let w = DispatchWorkItem { [weak self] in
            guard let self, self.actif else { return }
            self.minuterieReessai = nil
            self.connecter(prochain)
        }
        minuterieReessai = w
        file.asyncAfter(deadline: .now() + delai, execute: w)
    }
}

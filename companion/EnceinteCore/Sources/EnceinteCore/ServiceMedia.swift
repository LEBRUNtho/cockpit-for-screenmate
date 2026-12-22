import Foundation

/// Client du service média du boîtier (HTTP, port 8889) : état en attente longue, commandes, pochette,
/// ouverture d'un lien. Tout échec est silencieux : sans service, l'appli retombe sur « Son de Cockpit ».
/// Rien ici ne touche au chemin audio temps réel (autre connexion, autre file, priorité basse).
public final class ServiceMedia: @unchecked Sendable {
    public struct Instantane: Equatable, Sendable {
        public var etat: EtatMedia
        /// Instant de réception (secondes depuis le démarrage de l'appareil) et heure murale correspondante.
        public var recuA: TimeInterval
        public var heureMurale: TimeInterval
    }

    /// Appelé à chaque changement ; nil = service absent ou injoignable. Fil quelconque.
    public var surChangement: (@Sendable (Instantane?) -> Void)?

    public let port: Int
    private let session: URLSession
    private let verrou = NSLock()
    private var hoteCourant: String?
    private var tache: Task<Void, Never>?
    public var delaiAttenteLongue: TimeInterval = 35
    public var delaiCommande: TimeInterval = 4
    public var pauseApresEchec: TimeInterval = 4
    public var pauseMaximale: TimeInterval = 30

    public init(port: Int = Boitier.portMedia, configuration: URLSessionConfiguration? = nil) {
        self.port = port
        let c = configuration ?? {
            let c = URLSessionConfiguration.ephemeral
            c.requestCachePolicy = .reloadIgnoringLocalCacheData
            c.urlCache = nil
            c.httpShouldSetCookies = false
            c.waitsForConnectivity = false
            c.networkServiceType = .background
            return c
        }()
        session = URLSession(configuration: c)
    }

    deinit { tache?.cancel(); session.invalidateAndCancel() }

    public var hote: String? { verrou.lock(); defer { verrou.unlock() }; return hoteCourant }

    /// Suit ce boîtier (nil = arrêter). Sans effet si c'est déjà le cas.
    public func suivre(hote: String?) {
        verrou.lock()
        guard hote != hoteCourant else { verrou.unlock(); return }
        hoteCourant = hote
        tache?.cancel()
        tache = nil
        if let hote {
            tache = Task.detached(priority: .utility) { [weak self] in await self?.boucle(hote) }
        }
        verrou.unlock()
        if hote == nil { surChangement?(nil) }
    }

    private func boucle(_ hote: String) async {
        var version: Int?
        var echecs = 0
        var annonceAbsent = false
        while !Task.isCancelled {
            do {
                let e = try await Self.lireEtat(session: session, hote: hote, port: port, depuis: version, delai: delaiAttenteLongue)
                if Task.isCancelled { return }
                echecs = 0
                annonceAbsent = false
                if e.version != version {
                    version = e.version
                    surChangement?(Instantane(etat: e, recuA: ProcessInfo.processInfo.systemUptime,
                                              heureMurale: Date().timeIntervalSince1970))
                }
            } catch {
                if Task.isCancelled { return }
                version = nil
                if !annonceAbsent { annonceAbsent = true; surChangement?(nil) }
                echecs += 1
                let pause = min(pauseMaximale, pauseApresEchec * pow(2, Double(min(echecs - 1, 4))))
                try? await Task.sleep(nanoseconds: UInt64(pause * 1_000_000_000))
            }
        }
    }

    // MARK: - Commandes (sur le boîtier suivi)

    public func commander(_ c: CommandeBoitier) async -> ResultatCommande {
        guard let hote else { return .injoignable }
        return await Self.commander(c, hote: hote, port: port, session: session, delai: delaiCommande)
    }

    public func ouvrir(_ lien: URL) async -> ResultatCommande {
        guard let hote else { return .injoignable }
        return await Self.ouvrir(lien, hote: hote, port: port, session: session, delai: delaiCommande + 4)
    }

    public func pochette() async -> Data? {
        guard let hote, let u = Self.url(hote: hote, port: port, chemin: "/pochette") else { return nil }
        var r = URLRequest(url: u); r.timeoutInterval = 8; Boitier.signer(&r)
        guard let (d, rep) = try? await session.data(for: r), (rep as? HTTPURLResponse)?.statusCode == 200, !d.isEmpty else { return nil }
        return d
    }

    // MARK: - Requêtes sans état (extensions, widgets, intents hors appli)

    public static let sessionCourte: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.urlCache = nil
        c.waitsForConnectivity = false
        return URLSession(configuration: c)
    }()

    public static func url(hote: String, port: Int, chemin: String) -> URL? {
        let h = hote.contains(":") && !hote.hasPrefix("[") ? "[\(hote)]" : hote
        return URL(string: "http://\(h):\(port)\(chemin)")
    }

    public static func lireEtat(session: URLSession = sessionCourte, hote: String, port: Int = Boitier.portMedia,
                                depuis: Int? = nil, delai: TimeInterval = 3) async throws -> EtatMedia {
        guard let u = url(hote: hote, port: port, chemin: depuis.map { "/etat?depuis=\($0)" } ?? "/etat") else { throw URLError(.badURL) }
        var r = URLRequest(url: u)
        r.timeoutInterval = delai
        Boitier.signer(&r)
        let (d, rep) = try await session.data(for: r)
        let statut = (rep as? HTTPURLResponse)?.statusCode
        if statut == 401 || statut == 429 { throw URLError(.userAuthenticationRequired) }
        guard statut == 200 else { throw URLError(.badServerResponse) }
        return try JSONDecoder().decode(EtatMedia.self, from: d)
    }

    private struct Reponse: Decodable { var ok: Bool?; var raison: String? }

    private static func poster(_ chemin: String, corps: Data?, hote: String, port: Int, session: URLSession,
                               delai: TimeInterval) async -> ResultatCommande {
        guard let u = url(hote: hote, port: port, chemin: chemin) else { return .injoignable }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.timeoutInterval = delai
        Boitier.signer(&r)
        if let corps {
            r.httpBody = corps
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        guard let (d, rep) = try? await session.data(for: r), let http = rep as? HTTPURLResponse else { return .injoignable }
        let lu = try? JSONDecoder().decode(Reponse.self, from: d)
        if http.statusCode == 200, lu?.ok != false { return .ok }
        if http.statusCode == 404 { return .injoignable }      // boîtier pas encore à jour pour cette commande
        return .refuse(lu?.raison ?? "refusé (\(http.statusCode))")
    }

    public static func commander(_ c: CommandeBoitier, hote: String, port: Int = Boitier.portMedia,
                                 session: URLSession = sessionCourte, delai: TimeInterval = 4) async -> ResultatCommande {
        await poster(c.chemin, corps: nil, hote: hote, port: port, session: session, delai: delai)
    }

    public static func ouvrir(_ lien: URL, hote: String, port: Int = Boitier.portMedia,
                              session: URLSession = sessionCourte, delai: TimeInterval = 8) async -> ResultatCommande {
        let corps = try? JSONSerialization.data(withJSONObject: ["url": lien.absoluteString])
        return await poster("/ouvrir", corps: corps, hote: hote, port: port, session: session, delai: delai)
    }

    /// Premier hôte de la liste dont le service média répond.
    public static func premierJoignable(_ hotes: [String], port: Int = Boitier.portMedia, delai: TimeInterval = 2) async -> (hote: String, etat: EtatMedia)? {
        for h in hotes {
            if let e = try? await lireEtat(hote: h, port: port, delai: delai) { return (h, e) }
        }
        return nil
    }

    /// Envoie une commande au premier boîtier joignable (extensions et widgets).
    public static func commanderOuQuePuisse(_ c: CommandeBoitier, hotes: [String], port: Int = Boitier.portMedia) async -> ResultatCommande {
        guard let (h, _) = await premierJoignable(hotes, port: port) else { return .injoignable }
        return await commander(c, hote: h, port: port)
    }

    public static func ouvrirOuQuePuisse(_ lien: URL, hotes: [String], port: Int = Boitier.portMedia) async -> ResultatCommande {
        guard let (h, _) = await premierJoignable(hotes, port: port) else { return .injoignable }
        return await ouvrir(lien, hote: h, port: port)
    }
}

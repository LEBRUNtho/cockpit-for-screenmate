import XCTest
import Network
@testable import EnceinteCore

/// Faux boîtier local : WebSocket sur 127.0.0.1:38888 (UN seul port fixe, hors plage éphémère),
/// envoie des trames de 3840 octets toutes les 20 ms, ou se tait (flux figé), ou ferme.
final class FauxBoitier {
    enum Mode { case normal, figeApres(Int), fermeApres(Int) }

    static let port: UInt16 = 38888
    let file = DispatchQueue(label: "faux-boitier")
    private var ecouteur: NWListener?
    private var clients: [NWConnection] = []
    var mode: Mode
    private(set) var connexionsAcceptees = 0

    init(mode: Mode = .normal) throws {
        self.mode = mode
        let ws = NWProtocolWebSocket.Options()
        ws.autoReplyPing = true
        let p = NWParameters.tcp
        p.allowLocalEndpointReuse = true
        p.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: Self.port)!)
        p.defaultProtocolStack.applicationProtocols.insert(ws, at: 0)
        let l = try NWListener(using: p)
        let pret = DispatchSemaphore(value: 0)
        l.stateUpdateHandler = { st in if case .ready = st { pret.signal() } }
        l.newConnectionHandler = { [weak self] c in self?.accepter(c) }
        l.start(queue: file)
        ecouteur = l
        if pret.wait(timeout: .now() + 5) == .timedOut { throw NSError(domain: "faux-boitier", code: 1) }
    }

    private func accepter(_ c: NWConnection) {
        connexionsAcceptees += 1
        clients.append(c)
        c.stateUpdateHandler = { [weak self] st in
            if case .ready = st { self?.emettre(c, n: 0) }
        }
        c.start(queue: file)
    }

    private func emettre(_ c: NWConnection, n: Int) {
        switch mode {
        case .figeApres(let k) where n >= k: return            // connexion ouverte, plus rien
        case .fermeApres(let k) where n >= k: c.cancel(); return
        default: break
        }
        let meta = NWProtocolWebSocket.Metadata(opcode: .binary)
        let ctx = NWConnection.ContentContext(identifier: "pcm", metadata: [meta])
        var trame = Data(count: FormatAudio.octetsParMessage)
        trame[0] = UInt8(truncatingIfNeeded: n)
        c.send(content: trame, contentContext: ctx, isComplete: true, completion: .contentProcessed { [weak self] err in
            guard err == nil else { return }
            self?.file.asyncAfter(deadline: .now() + 0.02) { self?.emettre(c, n: n + 1) }
        })
    }

    func arreter() {
        file.sync {
            clients.forEach { $0.cancel() }
            clients.removeAll()
            ecouteur?.cancel()
            ecouteur = nil
        }
        Thread.sleep(forTimeInterval: 0.2) // laisse le port se libérer avant le test suivant
    }
}

/// Faux serveur HTTP minimal sur 127.0.0.1:38889 pour /media/start et /media/stop.
final class FauxHTTP {
    static let port: UInt16 = 38889
    let file = DispatchQueue(label: "faux-http")
    private var ecouteur: NWListener?
    private(set) var chemins: [String] = []

    init() throws {
        let p = NWParameters.tcp
        p.allowLocalEndpointReuse = true
        p.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: Self.port)!)
        let l = try NWListener(using: p)
        let pret = DispatchSemaphore(value: 0)
        l.stateUpdateHandler = { st in if case .ready = st { pret.signal() } }
        l.newConnectionHandler = { [weak self] c in
            guard let self else { return }
            c.start(queue: self.file)
            c.receive(minimumIncompleteLength: 1, maximumLength: 4096) { data, _, _, _ in
                let texte = String(decoding: data ?? Data(), as: UTF8.self)
                let ligne = texte.split(separator: "\r\n").first.map(String.init) ?? ""
                self.chemins.append(ligne.split(separator: " ").dropFirst().first.map(String.init) ?? "")
                c.send(content: Data("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".utf8),
                       completion: .contentProcessed { _ in c.cancel() })
            }
        }
        l.start(queue: file)
        ecouteur = l
        if pret.wait(timeout: .now() + 5) == .timedOut { throw NSError(domain: "faux-http", code: 1) }
    }

    var cheminsRecus: [String] { file.sync { chemins } }

    func arreter() {
        file.sync { ecouteur?.cancel(); ecouteur = nil }
        Thread.sleep(forTimeInterval: 0.2)
    }
}

final class ClientFluxTests: XCTestCase {
    private let local = PointAcces(hote: "127.0.0.1", port: FauxBoitier.port)
    private let mort = PointAcces(hote: "127.0.0.1", port: 38887) // rien n'écoute : refus immédiat

    private func client(seuilFige: TimeInterval = 3) -> ClientFlux {
        var r = ClientFlux.Reglages()
        r.seuilFige = seuilFige
        r.delaiConnexion = 2
        r.delaiMin = 0.2
        r.delaiMax = 1
        return ClientFlux(reglages: r)
    }

    /// Attend une condition évaluée sur la file du client.
    private func attendre(_ c: ClientFlux, _ delai: TimeInterval, _ cond: @escaping () -> Bool) -> Bool {
        let limite = Date().addingTimeInterval(delai)
        while Date() < limite {
            if c.file.sync(execute: cond) { return true }
            Thread.sleep(forTimeInterval: 0.02)
        }
        return false
    }

    func testRecoitDesTramesEntieresDuFauxBoitier() throws {
        let serveur = try FauxBoitier()
        defer { serveur.arreter() }
        let c = client()
        let tampon = TamponGigue()
        let decoupeur = DecoupeurTrames()
        var tailles: [Int] = []
        c.surDonnees = { d in
            tailles.append(d.count)
            decoupeur.pousser(d) { p, n in tampon.ecrire(p, trames: n) }
        }
        c.demarrer(hotes: [local])
        XCTAssertTrue(attendre(c, 5) { tailles.count >= 10 })
        c.arreter()
        _ = c.file.sync { 0 }
        XCTAssertTrue(c.file.sync { tailles.allSatisfy { $0 == 3840 } })
        XCTAssertGreaterThanOrEqual(tampon.stats.recuesTrames, 9600)
        XCTAssertEqual(c.file.sync { c.etat }, .arrete)
    }

    func testBasculeVersLeDeuxiemeHoteQuandLePremierEstMort() throws {
        let serveur = try FauxBoitier()
        defer { serveur.arreter() }
        let c = client()
        var etats: [EtatClient] = []
        var recues = 0
        c.surEtat = { etats.append($0) }
        c.surDonnees = { _ in recues += 1 }
        c.demarrer(hotes: [mort, local])
        XCTAssertTrue(attendre(c, 5) { recues >= 3 })
        c.arreter()
        let e = c.file.sync { etats }
        XCTAssertEqual(e.first, .connexion(mort))
        XCTAssertTrue(e.contains { if case .attente(let p, let d, _) = $0 { return p == self.local && d == 0.2 }; return false })
        XCTAssertTrue(e.contains(.connecte(local)))
    }

    func testReconnexionApresFermetureParLeBoitier() throws {
        let serveur = try FauxBoitier(mode: .fermeApres(5))
        defer { serveur.arreter() }
        let c = client()
        var recues = 0
        c.surDonnees = { _ in recues += 1 }
        c.demarrer(hotes: [local])
        XCTAssertTrue(attendre(c, 8) { recues >= 12 })     // au moins 3 connexions successives
        c.arreter()
        XCTAssertGreaterThanOrEqual(serveur.file.sync { serveur.connexionsAcceptees }, 3)
        XCTAssertGreaterThanOrEqual(c.file.sync { c.reconnexions }, 2)
    }

    func testFluxFigeDeclencheUneReconnexion() throws {
        let serveur = try FauxBoitier(mode: .figeApres(3))
        defer { serveur.arreter() }
        let c = client(seuilFige: 0.6)
        var raisons: [String] = []
        c.surEtat = { if case .attente(_, _, let r) = $0 { raisons.append(r) } }
        c.demarrer(hotes: [local])
        XCTAssertTrue(attendre(c, 6) { serveur.file.sync { serveur.connexionsAcceptees } >= 2 })
        c.arreter()
        XCTAssertTrue(c.file.sync { raisons.contains { $0.contains("figé") } }, "raisons : \(raisons)")
    }

    func testCommandeMediaEssaieLesHotesDansLOrdre() throws {
        let http = try FauxHTTP()
        defer { http.arreter() }
        let ok = PointAcces(hote: "127.0.0.1", port: FauxHTTP.port)
        let fait = expectation(description: "commande")
        var gagnant: PointAcces?
        CommandeMedia.envoyer(.demarrer, hotes: [mort, ok], delai: 1.5) { h in gagnant = h; fait.fulfill() }
        wait(for: [fait], timeout: 6)
        XCTAssertEqual(gagnant, ok)

        let fait2 = expectation(description: "stop")
        CommandeMedia.envoyer(.arreter, hotes: [ok]) { _ in fait2.fulfill() }
        wait(for: [fait2], timeout: 4)
        XCTAssertEqual(http.cheminsRecus, ["/media/start", "/media/stop"])

        let fait3 = expectation(description: "aucun")
        var resultat: PointAcces? = PointAcces(hote: "x")
        CommandeMedia.envoyer(.arreter, hotes: [mort], delai: 1) { h in resultat = h; fait3.fulfill() }
        wait(for: [fait3], timeout: 4)
        XCTAssertNil(resultat)
    }
}

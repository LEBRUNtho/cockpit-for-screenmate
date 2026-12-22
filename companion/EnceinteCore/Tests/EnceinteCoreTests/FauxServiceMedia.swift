import Foundation
import Network

/// Faux service média du boîtier, sur un port local libre : mêmes routes et mêmes réponses que le
/// protocole figé du 05/12/2026 (GET /etat avec attente longue, GET /pochette, POST /commande/…, POST /ouvrir).
final class FauxServiceMedia: @unchecked Sendable {
    private let ecouteur: NWListener
    private let file = DispatchQueue(label: "faux-boitier")
    private var json: String
    private var version: Int
    private var enAttente: [(NWConnection, DispatchWorkItem)] = []
    private(set) var port: Int = 0
    private var _recus: [String] = []
    private var _corps: [String] = []
    var pochette: Data?
    var refus: [String: (Int, String)] = [:]      // chemin (sans paramètres) -> (code, raison)
    var attenteMax: TimeInterval = 2
    var codeExige: String?                        // nil = pas de contrôle

    var recus: [String] { file.sync { _recus } }
    var corps: [String] { file.sync { _corps } }

    init(etat: String, version: Int = 1, port imposé: Int? = nil) throws {
        json = etat
        self.version = version
        let p = NWParameters.tcp
        p.allowLocalEndpointReuse = true
        ecouteur = try NWListener(using: p, on: imposé.flatMap { NWEndpoint.Port(rawValue: UInt16($0)) } ?? .any)
        let pret = DispatchSemaphore(value: 0)
        ecouteur.stateUpdateHandler = { if case .ready = $0 { pret.signal() } }
        ecouteur.newConnectionHandler = { [weak self] c in self?.accepter(c) }
        ecouteur.start(queue: file)
        _ = pret.wait(timeout: .now() + 3)
        port = Int(ecouteur.port?.rawValue ?? 0)
    }

    deinit { ecouteur.cancel() }

    func arreter() { ecouteur.cancel(); file.sync { enAttente.forEach { $0.0.cancel() }; enAttente.removeAll() } }

    /// Change l'état : libère les attentes longues.
    func publier(_ etat: String, version: Int) {
        file.async {
            self.json = etat
            self.version = version
            let liste = self.enAttente
            self.enAttente.removeAll()
            for (c, w) in liste { w.cancel(); self.repondre(c, 200, "application/json", Data(etat.utf8)) }
        }
    }

    private func accepter(_ c: NWConnection) {
        c.start(queue: file)
        lire(c, Data())
    }

    private func lire(_ c: NWConnection, _ acc: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] d, _, fin, err in
            guard let self else { return }
            var tout = acc
            if let d { tout.append(d) }
            if let coupure = tout.range(of: Data("\r\n\r\n".utf8)) {
                let entete = String(decoding: tout[..<coupure.lowerBound], as: UTF8.self)
                var longueur = 0
                for l in entete.split(separator: "\r\n") where l.lowercased().hasPrefix("content-length:") {
                    longueur = Int(l.split(separator: ":")[1].trimmingCharacters(in: .whitespaces)) ?? 0
                }
                let reste = tout[coupure.upperBound...]
                if reste.count >= longueur {
                    self.traiter(c, entete, String(decoding: reste.prefix(longueur), as: UTF8.self))
                    return
                }
            }
            if fin || err != nil { c.cancel(); return }
            self.lire(c, tout)
        }
    }

    private func traiter(_ c: NWConnection, _ entete: String, _ corps: String) {
        let premiere = entete.split(separator: "\r\n").first.map(String.init) ?? ""
        let m = premiere.split(separator: " ")
        guard m.count >= 2 else { repondre(c, 400, "text/plain", Data()); return }
        let methode = String(m[0]), cible = String(m[1])
        let chemin = cible.split(separator: "?").first.map(String.init) ?? cible
        _recus.append("\(methode) \(cible)")
        if !corps.isEmpty { _corps.append(corps) }

        if let exige = codeExige,
           !entete.split(separator: "\r\n").contains(where: { $0.lowercased() == "x-cockpit-code: \(exige.lowercased())" }) {
            repondre(c, 401, "application/json", Data("{\"ok\":false,\"raison\":\"iPhone non associé\"}".utf8))
            return
        }
        if methode == "GET", chemin == "/etat" {
            if let q = cible.split(separator: "?").dropFirst().first, q.hasPrefix("depuis="), Int(q.dropFirst(7)) == version {
                let w = DispatchWorkItem { [weak self] in
                    guard let self else { return }
                    self.enAttente.removeAll { $0.0 === c }
                    self.repondre(c, 200, "application/json", Data(self.json.utf8))
                }
                enAttente.append((c, w))
                file.asyncAfter(deadline: .now() + attenteMax, execute: w)
            } else {
                repondre(c, 200, "application/json", Data(json.utf8))
            }
        } else if methode == "GET", chemin == "/pochette" {
            if let p = pochette { repondre(c, 200, "image/jpeg", p) } else { repondre(c, 404, "text/plain", Data()) }
        } else if methode == "POST", chemin.hasPrefix("/commande/") || chemin == "/ouvrir" {
            if let (code, raison) = refus[chemin] {
                repondre(c, code, "application/json", Data("{\"ok\":false,\"raison\":\"\(raison)\"}".utf8))
            } else {
                repondre(c, 200, "application/json", Data("{\"ok\":true}".utf8))
            }
        } else {
            repondre(c, 404, "text/plain", Data())
        }
    }

    private func repondre(_ c: NWConnection, _ code: Int, _ type: String, _ corps: Data) {
        var d = Data("HTTP/1.1 \(code) X\r\nContent-Type: \(type)\r\nContent-Length: \(corps.count)\r\nConnection: close\r\n\r\n".utf8)
        d.append(corps)
        c.send(content: d, completion: .contentProcessed { _ in c.cancel() })
    }
}

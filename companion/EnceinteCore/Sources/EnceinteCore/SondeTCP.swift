import Foundation
import Network

/// Essai de connexion TCP court : « ce boîtier répond-il à cette adresse ? », sans rien lui demander.
public enum SondeTCP {
    /// `fin` est appelé une seule fois, sur `file`.
    public static func essayer(_ point: PointAcces, delai: TimeInterval, file: DispatchQueue,
                               fin: @escaping (Bool) -> Void) {
        guard let port = NWEndpoint.Port(rawValue: point.port) else { file.async { fin(false) }; return }
        let tcp = NWProtocolTCP.Options()
        tcp.connectionTimeout = max(1, Int(delai.rounded(.up)))
        let c = NWConnection(host: NWEndpoint.Host(point.hote), port: port, using: NWParameters(tls: nil, tcp: tcp))
        var termine = false
        func conclure(_ ok: Bool) {
            guard !termine else { return }
            termine = true
            c.stateUpdateHandler = nil
            c.cancel()
            fin(ok)
        }
        c.stateUpdateHandler = { etat in
            switch etat {
            case .ready: conclure(true)
            case .failed, .waiting, .cancelled: conclure(false)
            default: break
            }
        }
        c.start(queue: file)
        file.asyncAfter(deadline: .now() + delai) { conclure(false) }
    }

    /// Essaie plusieurs adresses par paquets ; `fin` reçoit celles qui ont répondu, dans l'ordre d'entrée.
    public static func essayer(_ points: [PointAcces], parPaquetsDe paquet: Int = 32, delai: TimeInterval,
                               file: DispatchQueue, arretAuPremier: Bool = true,
                               fin: @escaping ([PointAcces]) -> Void) {
        var trouves: [PointAcces] = []
        func suite(_ debut: Int) {
            guard debut < points.count, !(arretAuPremier && !trouves.isEmpty) else { fin(trouves); return }
            let lot = Array(points[debut..<min(debut + paquet, points.count)])
            var restants = lot.count
            var resultats = [Bool](repeating: false, count: lot.count)
            for (i, p) in lot.enumerated() {
                essayer(p, delai: delai, file: file) { ok in
                    resultats[i] = ok
                    restants -= 1
                    if restants == 0 {
                        trouves += zip(lot, resultats).filter(\.1).map(\.0)
                        suite(debut + lot.count)
                    }
                }
            }
        }
        file.async { suite(0) }
    }
}

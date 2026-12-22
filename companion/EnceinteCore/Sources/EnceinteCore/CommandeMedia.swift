import Foundation
import Network

/// Commandes média du boîtier : `GET /media/start` et `GET /media/stop`.
///
/// Le client du fabricant (pcm.html) envoie /media/start quand on appuie sur Start et
/// /media/stop quand on appuie sur Stop, en « tire et oublie » (réponse ignorée).
///
/// Requête HTTP/1.1 écrite à la main sur NWConnection : pas d'URLSession, donc pas d'ATS
/// à contourner pour une adresse 100.x en clair, et un délai court maîtrisé.
public enum CommandeMedia: String, Sendable {
    case demarrer = "start"
    case arreter = "stop"

    public var chemin: String { "/media/\(rawValue)" }

    /// Essaie les hôtes dans l'ordre ; `fin` reçoit l'hôte qui a répondu 2xx (ou nil).
    public static func envoyer(_ commande: CommandeMedia,
                               hotes: [PointAcces],
                               delai: TimeInterval = 2.5,
                               file: DispatchQueue = DispatchQueue(label: "enceinte.media"),
                               fin: (@Sendable (PointAcces?) -> Void)? = nil) {
        var reste = hotes[...]
        func suivant() {
            guard let h = reste.popFirst() else { fin?(nil); return }
            requete(commande, vers: h, delai: delai, file: file) { ok in
                if ok { fin?(h) } else { suivant() }
            }
        }
        file.async { suivant() }
    }

    /// Une requête vers un hôte. `fin` est appelé exactement une fois, sur `file`.
    static func requete(_ commande: CommandeMedia, vers h: PointAcces, delai: TimeInterval,
                        file: DispatchQueue, fin: @escaping (Bool) -> Void) {
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        tcp.connectionTimeout = Int(delai.rounded(.up))
        let c = NWConnection(host: NWEndpoint.Host(h.hote), port: NWEndpoint.Port(rawValue: h.port)!,
                             using: NWParameters(tls: nil, tcp: tcp))
        var termine = false
        func terminer(_ ok: Bool) {
            guard !termine else { return }
            termine = true
            c.stateUpdateHandler = nil
            c.cancel()
            fin(ok)
        }
        let texte = "GET \(commande.chemin) HTTP/1.1\r\nHost: \(h.hotePourURL):\(h.port)\r\n" +
                    "Cache-Control: no-store\r\nConnection: close\r\nUser-Agent: Enceinte\r\n\r\n"
        c.stateUpdateHandler = { st in
            switch st {
            case .ready:
                c.send(content: Data(texte.utf8), completion: .contentProcessed { err in
                    if err != nil { terminer(false); return }
                    c.receive(minimumIncompleteLength: 12, maximumLength: 4096) { data, _, _, _ in
                        terminer(CommandeMedia.reponseOK(data))
                    }
                })
            case .failed, .waiting:
                terminer(false)
            default:
                break
            }
        }
        c.start(queue: file)
        file.asyncAfter(deadline: .now() + delai) { terminer(false) }
    }

    /// « HTTP/1.x 2xx … » ?
    public static func reponseOK(_ data: Data?) -> Bool {
        guard let data, let ligne = String(data: data.prefix(64), encoding: .ascii) else { return false }
        let parties = ligne.split(separator: " ", maxSplits: 2)
        guard parties.count >= 2, parties[0].hasPrefix("HTTP/1."), let code = Int(parties[1]) else { return false }
        return (200..<300).contains(code)
    }
}

import Foundation

/// Par où le son arrive du boîtier.
public enum Chemin: String, Equatable, Sendable {
    /// Wi-Fi du boîtier (liaison CarPlay sans fil) : court, sans données mobiles.
    case direct
    /// Réseau privé Tailscale : passe par Internet (données mobiles en voiture).
    case tailscale
    /// Autre adresse (nom public, IPv6…).
    case autre

    /// Classe une adresse saisie ou découverte.
    public static func de(hote: String) -> Chemin {
        let h = hote.lowercased()
        if let ip = AdresseIPv4(h) {
            if ip.dans(AdresseIPv4(100, 64, 0, 0), bits: 10) { return .tailscale }
            if ip.estPrivee { return .direct }
            return .autre
        }
        if h.hasSuffix(".ts.net") { return .tailscale }
        if h.hasSuffix(".local") || h.hasPrefix("fe80:") { return .direct }
        if h.hasPrefix("fd7a:115c:a1e0:") { return .tailscale }
        return .autre
    }
}

/// Adresse IPv4 en entier hôte (calculs de sous-réseau sans dépendre de inet_*).
public struct AdresseIPv4: Equatable, Hashable, Sendable, CustomStringConvertible {
    public let valeur: UInt32

    public init(valeur: UInt32) { self.valeur = valeur }

    public init(_ a: UInt8, _ b: UInt8, _ c: UInt8, _ d: UInt8) {
        valeur = UInt32(a) << 24 | UInt32(b) << 16 | UInt32(c) << 8 | UInt32(d)
    }

    public init?(_ texte: String) {
        let m = texte.split(separator: ".", omittingEmptySubsequences: false)
        guard m.count == 4 else { return nil }
        var v: UInt32 = 0
        for morceau in m {
            guard !morceau.isEmpty, morceau.count <= 3, morceau.allSatisfy(\.isASCII),
                  morceau.allSatisfy(\.isNumber), let n = UInt32(morceau), n <= 255 else { return nil }
            v = v << 8 | n
        }
        valeur = v
    }

    public func dans(_ reseau: AdresseIPv4, bits: Int) -> Bool {
        let masque: UInt32 = bits <= 0 ? 0 : ~UInt32(0) << UInt32(32 - min(bits, 32))
        return valeur & masque == reseau.valeur & masque
    }

    /// 10/8, 172.16/12, 192.168/16, 169.254/16 (jamais routées sur Internet).
    public var estPrivee: Bool {
        dans(AdresseIPv4(10, 0, 0, 0), bits: 8) || dans(AdresseIPv4(172, 16, 0, 0), bits: 12)
            || dans(AdresseIPv4(192, 168, 0, 0), bits: 16) || dans(AdresseIPv4(169, 254, 0, 0), bits: 16)
    }

    public var description: String {
        "\(valeur >> 24).\(valeur >> 16 & 255).\(valeur >> 8 & 255).\(valeur & 255)"
    }
}

/// Le Wi-Fi de l'iPhone à un instant donné : son adresse et son masque.
public struct SousReseau: Equatable, Sendable {
    public let adresse: AdresseIPv4
    public let masque: UInt32

    public init(adresse: AdresseIPv4, masque: UInt32) {
        self.adresse = adresse
        self.masque = masque
    }

    public init(adresse: AdresseIPv4, bits: Int) {
        self.init(adresse: adresse, masque: bits <= 0 ? 0 : ~UInt32(0) << UInt32(32 - min(bits, 32)))
    }

    public var reseau: UInt32 { adresse.valeur & masque }
    public var diffusion: UInt32 { reseau | ~masque }

    /// Vrai pour une adresse d'un AUTRE appareil de ce Wi-Fi (ni nous, ni l'adresse du réseau, ni la diffusion).
    public func contientVoisin(_ ip: AdresseIPv4) -> Bool {
        ip.valeur & masque == reseau && ip != adresse && ip.valeur != reseau && ip.valeur != diffusion
    }

    /// Nombre d'appareils possibles (254 pour un /24).
    public var taille: Int { masque == 0 ? Int.max : Int(~masque) - 1 }

    /// Tous les voisins possibles, les plus probables d'abord (.1, .254, puis le reste) ; vide si le réseau
    /// est trop grand pour être balayé (plus de 254 adresses).
    public func voisinsPossibles() -> [AdresseIPv4] {
        guard taille > 0, taille <= 254 else { return [] }
        var liste: [AdresseIPv4] = []
        let premier = reseau + 1, dernier = diffusion - 1
        for v in [premier, dernier] where contientVoisin(AdresseIPv4(valeur: v)) { liste.append(AdresseIPv4(valeur: v)) }
        var v = premier + 1
        while v < dernier {
            let ip = AdresseIPv4(valeur: v)
            if contientVoisin(ip) { liste.append(ip) }
            v += 1
        }
        return liste
    }
}

/// Classement des adresses directes à essayer, de la plus sûre à la moins sûre.
public enum CandidatsDirects {
    public enum Source: String, Sendable { case passerelle, bonjour, memoire, balayage }

    public struct Candidat: Equatable, Sendable {
        public let adresse: AdresseIPv4
        public let source: Source
        public init(adresse: AdresseIPv4, source: Source) { self.adresse = adresse; self.source = source }
    }

    /// Ne garde que les adresses du Wi-Fi courant (une adresse d'un ancien réseau est écartée), sans doublon.
    public static func ordonner(sousReseau: SousReseau?, passerelle: String?, bonjour: [String],
                                memoire: String?, balayage: [String] = []) -> [Candidat] {
        guard let sousReseau else { return [] }
        var vus = Set<AdresseIPv4>()
        var liste: [Candidat] = []
        func ajouter(_ texte: String?, _ source: Source) {
            guard let texte, let ip = AdresseIPv4(texte), sousReseau.contientVoisin(ip), vus.insert(ip).inserted else { return }
            liste.append(Candidat(adresse: ip, source: source))
        }
        ajouter(passerelle, .passerelle)
        bonjour.forEach { ajouter($0, .bonjour) }
        ajouter(memoire, .memoire)
        balayage.forEach { ajouter($0, .balayage) }
        return liste
    }
}

/// Lecture de l'adresse et du masque d'une interface (en0 = Wi-Fi de l'iPhone).
public enum InterfaceWifi {
    public static func sousReseau(interface: String = "en0") -> SousReseau? {
        var tete: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&tete) == 0, let premier = tete else { return nil }
        defer { freeifaddrs(tete) }
        var p: UnsafeMutablePointer<ifaddrs>? = premier
        while let i = p {
            defer { p = i.pointee.ifa_next }
            guard String(cString: i.pointee.ifa_name) == interface,
                  let a = i.pointee.ifa_addr, a.pointee.sa_family == sa_family_t(AF_INET),
                  let m = i.pointee.ifa_netmask else { continue }
            let adresse = a.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { UInt32(bigEndian: $0.pointee.sin_addr.s_addr) }
            let masque = m.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { UInt32(bigEndian: $0.pointee.sin_addr.s_addr) }
            guard adresse != 0 else { continue }
            return SousReseau(adresse: AdresseIPv4(valeur: adresse), masque: masque)
        }
        return nil
    }
}

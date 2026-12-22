import Foundation

/// Transforme les messages binaires reçus (normalement 3840 octets, mais on ne le suppose pas)
/// en trames audio entières (4 octets = 1 échantillon gauche + 1 droit, s16 petit-boutiste).
/// Un éventuel reste (0 à 3 octets) est gardé pour le message suivant.
/// Utilisé sur un seul fil (la file réseau) : pas de synchronisation.
public final class DecoupeurTrames {
    public private(set) var messages: UInt64 = 0
    public private(set) var messagesAtypiques: UInt64 = 0   // taille ≠ 3840
    public private(set) var tramesSorties: UInt64 = 0
    public private(set) var reste: [UInt8] = []

    private var tampon: [Int16] = []

    public init() {}

    public func reinitialiser() {
        reste.removeAll(keepingCapacity: true)
    }

    /// Appelle `sortie` avec un pointeur sur des Int16 entrelacés (natifs) et un nombre de trames.
    public func pousser(_ donnees: Data, sortie: (UnsafePointer<Int16>, Int) -> Void) {
        messages &+= 1
        if donnees.count != FormatAudio.octetsParMessage { messagesAtypiques &+= 1 }
        let total = reste.count + donnees.count
        let trames = total / FormatAudio.octetsParTrameAudio
        let utiles = trames * FormatAudio.octetsParTrameAudio
        guard trames > 0 else {
            reste.append(contentsOf: donnees)
            return
        }
        if tampon.count < trames * 2 { tampon = [Int16](repeating: 0, count: trames * 2) }

        tampon.withUnsafeMutableBytes { dest in
            let base = dest.baseAddress!
            var ecrits = 0
            if !reste.isEmpty {
                reste.withUnsafeBytes { r in base.copyMemory(from: r.baseAddress!, byteCount: r.count) }
                ecrits = reste.count
            }
            let aCopier = utiles - ecrits
            donnees.withUnsafeBytes { src in
                (base + ecrits).copyMemory(from: src.baseAddress!, byteCount: aCopier)
            }
            let nouveauReste = Array(donnees.suffix(donnees.count - aCopier))
            reste = nouveauReste
        }
        #if _endian(big)
        for i in 0..<(trames * 2) { tampon[i] = Int16(littleEndian: tampon[i]) }
        #endif
        tramesSorties &+= UInt64(trames)
        tampon.withUnsafeBufferPointer { sortie($0.baseAddress!, trames) }
    }
}

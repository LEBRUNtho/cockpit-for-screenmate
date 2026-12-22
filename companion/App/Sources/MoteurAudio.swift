import AVFoundation
import EnceinteCore

/// Session audio + AVAudioEngine avec un AVAudioSourceNode qui tire dans le tampon de gigue.
///
/// Le nœud rend en permanence (du silence si le tampon est vide ou si le réseau est coupé) :
/// tant que la session est active et le moteur tourne, iOS considère l'appli comme « en lecture »
/// et ne la suspend pas.
final class MoteurAudio {
    private let tampon: TamponGigue
    private var moteur = AVAudioEngine()
    private var source: AVAudioSourceNode?
    private let format = AVAudioFormat(standardFormatWithSampleRate: FormatAudio.frequence, channels: 2)!

    init(tampon: TamponGigue) {
        self.tampon = tampon
        construire()
    }

    var tourne: Bool { moteur.isRunning }

    /// Moteur observé pour la notification AVAudioEngineConfigurationChange.
    var moteurObserve: AVAudioEngine { moteur }

    private func construire() {
        let brut = tampon.brut
        let noeud = AVAudioSourceNode(format: format) { _, _, nbTrames, listeAudio -> OSStatus in
            let liste = UnsafeMutableAudioBufferListPointer(listeAudio)
            guard let g = liste[0].mData?.assumingMemoryBound(to: Float.self) else { return noErr }
            let d = liste.count > 1 ? (liste[1].mData?.assumingMemoryBound(to: Float.self) ?? g) : g
            TamponGigue.rendre(brut: brut, gauche: g, droite: d, trames: nbTrames)
            return noErr
        }
        moteur.attach(noeud)
        moteur.connect(noeud, to: moteur.mainMixerNode, format: format)
        moteur.prepare()
        source = noeud
    }

    /// Après « media services were reset » : tout l'audio est à reconstruire.
    func reconstruire() {
        moteur.stop()
        if let source { moteur.detach(source) }
        moteur = AVAudioEngine()
        construire()
    }

    func configurerSession() throws {
        let s = AVAudioSession.sharedInstance()
        // .playback non mixable : on devient l'appli « en lecture » (boutons du volant, écran
        // verrouillé) et iOS envoie le son à la sortie courante (Bluetooth de la Tesla).
        try s.setCategory(.playback, mode: .default, options: [])
        try? s.setPreferredSampleRate(FormatAudio.frequence)
        try? s.setPreferredIOBufferDuration(0.010)
    }

    /// Active la session puis démarre le moteur.
    func demarrer() throws {
        try configurerSession()
        try AVAudioSession.sharedInstance().setActive(true)
        if !moteur.isRunning {
            moteur.prepare()
            try moteur.start()
        }
    }

    /// Relance le moteur seul (après changement de configuration), sans toucher à la session.
    func relancerMoteur() throws {
        if !moteur.isRunning {
            moteur.prepare()
            try moteur.start()
        }
    }

    /// Veille pendant que le boîtier est en pause : plus aucun son rendu (iOS et la voiture voient « en pause »),
    /// la session reste active pour repartir tout de suite.
    func mettreEnVeille() {
        if moteur.isRunning { moteur.pause() }
    }

    func arreter() {
        moteur.stop()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    // MARK: - Sortie audio

    /// Types de sortie où l'on a le droit de jouer par défaut.
    static let sortiesVoiture: Set<AVAudioSession.Port> = [.bluetoothA2DP, .bluetoothLE, .bluetoothHFP, .carAudio]

    static func sortieActuelle() -> (description: String, nom: String, voiture: Bool) {
        let sorties = AVAudioSession.sharedInstance().currentRoute.outputs
        guard !sorties.isEmpty else { return (String(localized: "aucune"), String(localized: "aucune sortie"), false) }
        let texte = sorties.map { "\($0.portName) (\(nomType($0.portType)))" }.joined(separator: ", ")
        let voiture = sorties.contains { sortiesVoiture.contains($0.portType) }
        return (texte, sorties[0].portName, voiture)
    }

    private static func nomType(_ p: AVAudioSession.Port) -> String {
        switch p {
        case .bluetoothA2DP: return "Bluetooth"
        case .bluetoothLE: return "Bluetooth LE"
        case .bluetoothHFP: return String(localized: "Bluetooth mains libres")
        case .carAudio: return "CarPlay"
        case .builtInSpeaker: return String(localized: "haut-parleur")
        case .builtInReceiver: return String(localized: "écouteur interne")
        case .headphones: return String(localized: "casque filaire")
        case .airPlay: return "AirPlay"
        case .HDMI: return "HDMI"
        case .usbAudio: return "USB"
        case .lineOut: return String(localized: "sortie ligne")
        default: return p.rawValue
        }
    }
}

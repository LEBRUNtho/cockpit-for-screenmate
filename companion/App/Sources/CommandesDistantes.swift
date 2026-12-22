import MediaPlayer
import UIKit
import EnceinteCore

/// Ce qui s'affiche sur l'écran verrouillé, dans le centre de contrôle, la Dynamic Island et la voiture.
struct Metadonnees: Equatable {
    var titre: String
    var artiste: String?
    var pochette: UIImage?

    /// Tant que le boîtier ne dit pas ce qu'il joue : le nom de l'appli et sa pochette.
    static var parDefaut: Metadonnees {
        Metadonnees(titre: String(localized: "Son de Cockpit"), artiste: Identite.nom, pochette: UIImage(named: "Pochette"))
    }
}

/// Boutons de l'écran verrouillé, du centre de contrôle et du volant (AVRCP).
///
/// iOS ne montre qu'une paire de boutons autour de lecture/pause : soit reculer/avancer de 10 s, soit
/// précédent/suivant. On n'active donc qu'une paire à la fois (`BoutonsSysteme`) ; l'autre reste dans l'appli.
@MainActor
final class CommandesDistantes {
    struct Actions {
        var lecture: () -> Bool
        var pause: () -> Bool
        var bascule: () -> Bool
        var arret: () -> Bool
        var sauter: (Int) -> Bool
        var suivant: () -> Bool
        var precedent: () -> Bool
        var aller: (Double) -> Bool
    }

    private let centre = MPRemoteCommandCenter.shared()
    private var cibles: [(MPRemoteCommand, Any)] = []
    private var configuration: String?

    func installer(_ a: Actions) {
        desinstaller()
        func lier(_ c: MPRemoteCommand, _ action: @escaping (MPRemoteCommandEvent) -> Bool) {
            let t = c.addTarget { e in action(e) ? .success : .commandFailed }
            cibles.append((c, t))
        }
        lier(centre.playCommand) { _ in a.lecture() }
        lier(centre.pauseCommand) { _ in a.pause() }
        lier(centre.togglePlayPauseCommand) { _ in a.bascule() }
        lier(centre.stopCommand) { _ in a.arret() }
        let pas = NSNumber(value: ChoixCommandes.sautSecondes)
        centre.skipForwardCommand.preferredIntervals = [pas]
        centre.skipBackwardCommand.preferredIntervals = [pas]
        lier(centre.skipForwardCommand) { e in a.sauter(Int(((e as? MPSkipIntervalCommandEvent)?.interval ?? 10).rounded())) }
        lier(centre.skipBackwardCommand) { e in a.sauter(-Int(((e as? MPSkipIntervalCommandEvent)?.interval ?? 10).rounded())) }
        lier(centre.nextTrackCommand) { _ in a.suivant() }
        lier(centre.previousTrackCommand) { _ in a.precedent() }
        lier(centre.changePlaybackPositionCommand) { e in
            guard let p = (e as? MPChangePlaybackPositionCommandEvent)?.positionTime else { return false }
            return a.aller(p)
        }
        for c in [centre.playCommand, centre.pauseCommand, centre.togglePlayPauseCommand] { c.isEnabled = true }
        for c in [centre.seekForwardCommand, centre.seekBackwardCommand, centre.changePlaybackRateCommand,
                  centre.ratingCommand, centre.likeCommand, centre.dislikeCommand, centre.bookmarkCommand] as [MPRemoteCommand] {
            c.isEnabled = false
        }
        configuration = nil
        configurer(boutons: .aucun, peut: .init(), deplacable: false, avecService: false)
    }

    func desinstaller() {
        for (c, t) in cibles { c.removeTarget(t) }
        cibles.removeAll()
    }

    /// Active la paire de boutons voulue. Sans service média : seul l'arrêt accompagne lecture/pause (flux en direct).
    func configurer(boutons: BoutonsSysteme, peut: EtatMedia.Capacites, deplacable: Bool, avecService: Bool) {
        let cle = "\(boutons.rawValue)-\(peut.suivant)-\(peut.precedent)-\(deplacable)-\(avecService)"
        guard cle != configuration else { return }
        configuration = cle
        centre.skipForwardCommand.isEnabled = boutons == .sauts
        centre.skipBackwardCommand.isEnabled = boutons == .sauts
        centre.nextTrackCommand.isEnabled = boutons == .pistes && peut.suivant
        centre.previousTrackCommand.isEnabled = boutons == .pistes && peut.precedent
        centre.changePlaybackPositionCommand.isEnabled = deplacable
        // Avec le service, lecture/pause suffisent (l'arrêt complet reste dans l'appli et dans Raccourcis).
        centre.stopCommand.isEnabled = !avecService
    }

    func publier(_ m: Metadonnees, enLecture: Bool, position: Double? = nil, duree: Double? = nil,
                 vitesse: Double = 1, direct: Bool = true) {
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: m.titre,
            MPNowPlayingInfoPropertyIsLiveStream: direct,
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.audio.rawValue,
            MPNowPlayingInfoPropertyPlaybackRate: enLecture ? vitesse : 0.0,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: 1.0,
        ]
        if let a = m.artiste { info[MPMediaItemPropertyArtist] = a }
        if let duree, duree > 0 { info[MPMediaItemPropertyPlaybackDuration] = duree }
        if let position { info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = position }
        if let p = m.pochette {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: p.size) { _ in p }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = enLecture ? .playing : .paused
    }
}

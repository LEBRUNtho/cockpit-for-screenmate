import AppIntents
import Foundation
import WidgetKit
import EnceinteCore

/// Intents compilés à la fois dans l'appli et dans l'extension des widgets (un bouton de widget ou du
/// centre de contrôle a besoin du type des deux côtés).
///
/// - Les commandes du BOÎTIER (lecture/pause, ±10 s) partent en HTTP de n'importe quel processus : elles
///   marchent même si l'appli ne tourne pas.
/// - Démarrer / arrêter le SON sur l'iPhone doit se faire dans l'appli : `AudioPlaybackIntent` y est
///   exécuté par le système, et `Crochets` y est branché au lancement.
enum Crochets {
    /// Branché par l'appli : passe par le lecteur (état affiché à jour tout de suite).
    @MainActor static var commander: ((CommandeBoitier) async -> ResultatCommande)?
    @MainActor static var basculerSon: (() -> Bool)?

    @MainActor
    static func envoyer(_ c: CommandeBoitier) async -> ResultatCommande {
        let r: ResultatCommande
        if let commander { r = await commander(c) }
        else { r = await ServiceMedia.commanderOuQuePuisse(c, hotes: Boitier.hotesProbables()) }
        WidgetCenter.shared.reloadAllTimelines()
        return r
    }
}

enum ErreurCompagnon: Error, CustomLocalizedStringResourceConvertible {
    case audioIndisponible(String)
    case boitierInjoignable
    case refuse(String)
    case lienInvalide

    var localizedStringResource: LocalizedStringResource {
        switch self {
        case .audioIndisponible(let m): return "Impossible de démarrer : \(m)"
        case .boitierInjoignable: return "Cockpit ne répond pas."
        case .refuse(let raison): return "Cockpit a refusé : \(raison)"
        case .lienInvalide: return "Ce n'est pas un lien YouTube."
        }
    }

    static func verifier(_ r: ResultatCommande) throws {
        switch r {
        case .ok: return
        case .refuse(let raison): throw ErreurCompagnon.refuse(raison)
        case .injoignable: throw ErreurCompagnon.boitierInjoignable
        }
    }
}

/// Lecture / pause de ce que joue Cockpit.
struct LecturePauseIntent: AppIntent {
    static let title: LocalizedStringResource = "Lecture / Pause"
    static let description = IntentDescription("Met en pause ou relance ce que joue Cockpit.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @MainActor
    func perform() async throws -> some IntentResult {
        try ErreurCompagnon.verifier(await Crochets.envoyer(.basculer))
        return .result()
    }
}

struct AvancerIntent: AppIntent {
    static let title: LocalizedStringResource = "Avancer"
    static let description = IntentDescription("Avance la lecture de Cockpit de quelques secondes.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @Parameter(title: "Secondes", default: 10, inclusiveRange: (1, 600))
    var secondes: Int

    static var parameterSummary: some ParameterSummary { Summary("Avancer de \(\.$secondes) secondes") }

    init() {}
    init(secondes: Int) { self.secondes = secondes }

    @MainActor
    func perform() async throws -> some IntentResult {
        try ErreurCompagnon.verifier(await Crochets.envoyer(.avancer(secondes: secondes)))
        return .result()
    }
}

struct ReculerIntent: AppIntent {
    static let title: LocalizedStringResource = "Reculer"
    static let description = IntentDescription("Recule la lecture de Cockpit de quelques secondes.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @Parameter(title: "Secondes", default: 10, inclusiveRange: (1, 600))
    var secondes: Int

    static var parameterSummary: some ParameterSummary { Summary("Reculer de \(\.$secondes) secondes") }

    init() {}
    init(secondes: Int) { self.secondes = secondes }

    @MainActor
    func perform() async throws -> some IntentResult {
        try ErreurCompagnon.verifier(await Crochets.envoyer(.reculer(secondes: secondes)))
        return .result()
    }
}

/// « Basculer » : démarre le son sur l'iPhone s'il est arrêté, l'arrête sinon (bouton Action, centre de contrôle).
struct BasculerIntent: AudioPlaybackIntent {
    static let title: LocalizedStringResource = "Basculer"
    static let description = IntentDescription("Démarre le son de Cockpit s'il est arrêté, l'arrête sinon.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<Bool> {
        guard let basculer = Crochets.basculerSon else { throw ErreurCompagnon.audioIndisponible(String(localized: "l'appli n'est pas lancée")) }
        return .result(value: basculer())
    }
}

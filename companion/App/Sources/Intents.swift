import AppIntents
import EnceinteCore

/// « Démarrer » : lance la réception SANS ouvrir l'appli (iPhone verrouillé, automatisation Raccourcis
/// « quand la Tesla se connecte en Bluetooth »).
///
/// AudioPlaybackIntent (iOS 17+) signale au système que l'intent démarre de l'audio : il a le
/// droit d'activer une session .playback depuis l'arrière-plan. openAppWhenRun = false,
/// authenticationPolicy .alwaysAllowed : rien à déverrouiller.
struct DemarrerIntent: AudioPlaybackIntent {
    static let title: LocalizedStringResource = "Démarrer"
    static let description = IntentDescription("Reçoit le son du boîtier Cockpit et le joue sur la voiture, sans ouvrir l'appli.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    /// Coupé par défaut : monter en voiture ne doit pas relancer tout seul la dernière vidéo.
    @Parameter(title: "Relancer aussi la lecture sur le boîtier", default: false)
    var relancerBoitier: Bool

    static var parameterSummary: some ParameterSummary {
        Summary("Démarrer le son de Cockpit") { \.$relancerBoitier }
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        guard Lecteur.partage.demarrer(relancerBoitier: relancerBoitier) else {
            throw ErreurCompagnon.audioIndisponible(Lecteur.partage.message ?? String(localized: "audio indisponible"))
        }
        return .result()
    }
}

/// « Arrêter » : met fin à la réception et met le boîtier en pause.
struct ArreterIntent: AppIntent {
    static let title: LocalizedStringResource = "Arrêter"
    static let description = IntentDescription("Arrête le son de Cockpit et met le boîtier en pause.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @MainActor
    func perform() async throws -> some IntentResult {
        Lecteur.partage.arreter()
        return .result()
    }
}

/// « État » : pour Siri (« où en est Compagnon ? ») et pour les conditions dans un raccourci.
struct EtatIntent: AppIntent {
    static let title: LocalizedStringResource = "État du son"
    static let description = IntentDescription("Dit si le son de Cockpit est en cours, et par quel chemin. Renvoie vrai si la lecture est en cours.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<Bool> & ProvidesDialog {
        let lecteur = Lecteur.partage
        return .result(value: lecteur.etat == .lecture, dialog: IntentDialog(stringLiteral: lecteur.resume))
    }
}

struct SuivantIntent: AppIntent {
    static let title: LocalizedStringResource = "Suivant"
    static let description = IntentDescription("Passe à la vidéo ou au morceau suivant sur Cockpit.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @MainActor
    func perform() async throws -> some IntentResult {
        try ErreurCompagnon.verifier(await Crochets.envoyer(.suivant))
        return .result()
    }
}

struct PrecedentIntent: AppIntent {
    static let title: LocalizedStringResource = "Précédent"
    static let description = IntentDescription("Revient à la vidéo ou au morceau précédent sur Cockpit.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @MainActor
    func perform() async throws -> some IntentResult {
        try ErreurCompagnon.verifier(await Crochets.envoyer(.precedent))
        return .result()
    }
}

/// « Qu'est-ce qui joue ? » : titre et auteur de ce que joue Cockpit, même si l'appli ne reçoit pas le son.
struct QuoiJoueIntent: AppIntent {
    static let title: LocalizedStringResource = "Qu'est-ce qui joue ?"
    static let description = IntentDescription("Donne le titre de ce que joue Cockpit.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        guard let (_, e) = await Lecteur.partage.lireEtatBoitier() else { throw ErreurCompagnon.boitierInjoignable }
        guard let titre = e.titre else { return .result(value: "", dialog: "Rien ne joue sur Cockpit.") }
        let phrase = [titre, e.artiste.map { String(localized: "de \($0)") }].compactMap { $0 }.joined(separator: ", ") + (e.lecture ? "." : String(localized: ", en pause."))
        return .result(value: titre, dialog: IntentDialog(stringLiteral: phrase))
    }
}

/// « Lire un lien sur Cockpit » : ouvre une vidéo YouTube sur le boîtier.
struct LireLienIntent: AppIntent {
    static let title: LocalizedStringResource = "Lire un lien sur Cockpit"
    static let description = IntentDescription("Ouvre un lien YouTube sur Cockpit. Sans lien fourni, prend celui du presse-papiers.")
    static let openAppWhenRun = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed

    @Parameter(title: "Lien")
    var lien: URL

    static var parameterSummary: some ParameterSummary { Summary("Lire \(\.$lien) sur Cockpit") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard let valide = LienCockpit.valider(lien.absoluteString) else { throw ErreurCompagnon.lienInvalide }
        try ErreurCompagnon.verifier(await Lecteur.partage.envoyerLien(valide))
        return .result(dialog: "Cockpit ouvre la vidéo.")
    }
}

struct RaccourcisCompagnon: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: DemarrerIntent(),
                    phrases: ["Démarrer \(.applicationName)",
                              "Lance \(.applicationName)",
                              "Allume \(.applicationName)"],
                    shortTitle: "Démarrer",
                    systemImageName: "play.fill")
        AppShortcut(intent: ArreterIntent(),
                    phrases: ["Arrêter \(.applicationName)",
                              "Coupe \(.applicationName)",
                              "Éteins \(.applicationName)"],
                    shortTitle: "Arrêter",
                    systemImageName: "stop.fill")
        AppShortcut(intent: BasculerIntent(),
                    phrases: ["Basculer \(.applicationName)"],
                    shortTitle: "Basculer",
                    systemImageName: "power")
        AppShortcut(intent: LecturePauseIntent(),
                    phrases: ["Pause sur \(.applicationName)",
                              "Lecture sur \(.applicationName)",
                              "Mets \(.applicationName) en pause"],
                    shortTitle: "Lecture / Pause",
                    systemImageName: "playpause.fill")
        AppShortcut(intent: AvancerIntent(),
                    phrases: ["Avance \(.applicationName)"],
                    shortTitle: "Avancer",
                    systemImageName: "goforward.10")
        AppShortcut(intent: ReculerIntent(),
                    phrases: ["Recule \(.applicationName)"],
                    shortTitle: "Reculer",
                    systemImageName: "gobackward.10")
        AppShortcut(intent: SuivantIntent(),
                    phrases: ["Suivant sur \(.applicationName)"],
                    shortTitle: "Suivant",
                    systemImageName: "forward.end.fill")
        AppShortcut(intent: PrecedentIntent(),
                    phrases: ["Précédent sur \(.applicationName)"],
                    shortTitle: "Précédent",
                    systemImageName: "backward.end.fill")
        AppShortcut(intent: QuoiJoueIntent(),
                    phrases: ["Qu'est-ce qui joue sur \(.applicationName)",
                              "Qu'est-ce que joue \(.applicationName)"],
                    shortTitle: "Qu'est-ce qui joue ?",
                    systemImageName: "music.note.list")
        AppShortcut(intent: LireLienIntent(),
                    phrases: ["Lire un lien sur \(.applicationName)"],
                    shortTitle: "Lire un lien",
                    systemImageName: "paperplane.fill")
    }
    static let shortcutTileColor: ShortcutTileColor = .blue
}

import AppIntents
import SwiftUI
import WidgetKit
import EnceinteCore

/// Widgets de Cockpit Compagnon. Sans groupe d'applis, ils ne lisent rien de l'appli : chacun interroge
/// le boîtier lui-même (Wi-Fi du boîtier) au moment où iOS le redessine.
@main
struct TuilesCompagnon: WidgetBundle {
    var body: some Widget {
        TuileLecture()
        if #available(iOS 18.0, *) {
            CommandeLecturePause()
            CommandeSon()
        }
    }
}

struct Instant: TimelineEntry {
    var date: Date
    var etat: EtatMedia?
    var joignable: Bool
    var pochette: Data?

    static let exemple = Instant(date: .now, etat: EtatMedia(version: 1, lecture: true, titre: String(localized: "Le podcast du jour"),
                                                              artiste: String(localized: "Une chaîne"), peut: .init(deplacer: true)), joignable: true)
}

struct Fournisseur: TimelineProvider {
    func placeholder(in context: Context) -> Instant { .exemple }

    func getSnapshot(in context: Context, completion: @escaping (Instant) -> Void) {
        if context.isPreview { completion(.exemple); return }
        Task { completion(await lire(avecPochette: context.family == .systemMedium)) }
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<Instant>) -> Void) {
        Task {
            let i = await lire(avecPochette: context.family == .systemMedium)
            // iOS limite les rafraîchissements : on demande 5 min en lecture, 20 min sinon. L'appli et les
            // boutons du widget forcent un rafraîchissement quand quelque chose change.
            let suite = Date().addingTimeInterval(i.etat?.lecture == true ? 300 : 1200)
            completion(Timeline(entries: [i], policy: .after(suite)))
        }
    }

    private func lire(avecPochette: Bool) async -> Instant {
        guard let (hote, etat) = await ServiceMedia.premierJoignable(Boitier.hotesProbables(), delai: 2) else {
            return Instant(date: .now, etat: nil, joignable: false)
        }
        var image: Data?
        if avecPochette, etat.pochette != nil, let u = ServiceMedia.url(hote: hote, port: Boitier.portMedia, chemin: "/pochette") {
            var r = URLRequest(url: u); r.timeoutInterval = 4
            if let (d, rep) = try? await ServiceMedia.sessionCourte.data(for: r), (rep as? HTTPURLResponse)?.statusCode == 200 { image = d }
        }
        return Instant(date: .now, etat: etat, joignable: true, pochette: image)
    }
}

private let bleu = Color(red: 0.243, green: 0.416, blue: 0.882)
private let fond = Color(red: 0.082, green: 0.090, blue: 0.110)

struct TuileLecture: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "lecture", provider: Fournisseur()) { VueTuile(instant: $0) }
            .configurationDisplayName("Cockpit")
            .description("Ce que joue Cockpit, avec lecture et pause.")
            .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular, .accessoryCircular, .accessoryInline])
    }
}

struct VueTuile: View {
    @Environment(\.widgetFamily) private var famille
    let instant: Instant

    private var titre: String {
        guard instant.joignable else { return String(localized: "Cockpit éteint") }
        return instant.etat?.titre ?? String(localized: "Rien ne joue")
    }
    private var sousTitre: String? {
        guard instant.joignable, let e = instant.etat, e.aUnContenu else { return instant.joignable ? String(localized: "Cockpit est prêt") : String(localized: "ou hors de portée") }
        return e.artiste ?? e.appli
    }
    private var enLecture: Bool { instant.etat?.lecture == true }
    private var commandable: Bool { instant.joignable && instant.etat?.aUnContenu == true }
    private var symbole: String { enLecture ? "pause.fill" : "play.fill" }

    var body: some View {
        switch famille {
        case .accessoryInline:
            Label(titre, systemImage: enLecture ? "play.fill" : "pause.fill")
        case .accessoryCircular:
            Button(intent: LecturePauseIntent()) {
                ZStack { AccessoryWidgetBackground(); Image(systemName: commandable ? symbole : "wifi.slash").font(.title2) }
            }
            .buttonStyle(.plain).disabled(!commandable)
            .accessibilityLabel(enLecture ? "Pause sur Cockpit" : "Lecture sur Cockpit")
            .containerBackground(.clear, for: .widget)
        case .accessoryRectangular:
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(titre).font(.headline).lineLimit(2)
                    if let s = sousTitre { Text(s).font(.caption).lineLimit(1).opacity(0.8) }
                }
                Spacer(minLength: 0)
                if commandable {
                    Button(intent: LecturePauseIntent()) { Image(systemName: symbole).font(.title3) }
                        .buttonStyle(.plain)
                        .accessibilityLabel(enLecture ? "Pause" : "Lecture")
                }
            }
            .containerBackground(.clear, for: .widget)
        case .systemMedium:
            HStack(spacing: 14) {
                Group {
                    if let d = instant.pochette, let image = UIImage(data: d) {
                        Image(uiImage: image).resizable().scaledToFill()
                    } else {
                        ZStack { Color.white.opacity(0.08); Image(systemName: "play.rectangle.fill").font(.title).foregroundStyle(.white.opacity(0.5)) }
                    }
                }
                .frame(width: 112, height: 112).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 6) {
                    textes
                    Spacer(minLength: 0)
                    if commandable {
                        HStack(spacing: 10) {
                            if instant.etat?.peut.deplacer == true { rond("gobackward.10", "Reculer de 10 secondes", ReculerIntent(secondes: 10)) }
                            Button(intent: LecturePauseIntent()) {
                                Image(systemName: symbole).font(.headline).foregroundStyle(.white)
                                    .frame(width: 44, height: 36).background(bleu, in: Capsule())
                            }
                            .buttonStyle(.plain).accessibilityLabel(enLecture ? "Pause" : "Lecture")
                            if instant.etat?.peut.deplacer == true { rond("goforward.10", "Avancer de 10 secondes", AvancerIntent(secondes: 10)) }
                        }
                    }
                }
                Spacer(minLength: 0)
            }
            .containerBackground(fond, for: .widget)
        default:
            VStack(alignment: .leading, spacing: 6) {
                textes
                Spacer(minLength: 0)
                HStack {
                    Spacer()
                    if commandable {
                        Button(intent: LecturePauseIntent()) {
                            Image(systemName: symbole).font(.title3).foregroundStyle(.white)
                                .frame(width: 44, height: 44).background(bleu, in: Circle())
                        }
                        .buttonStyle(.plain).accessibilityLabel(enLecture ? "Pause" : "Lecture")
                    } else {
                        Image(systemName: instant.joignable ? "moon.zzz.fill" : "wifi.slash").font(.title3).foregroundStyle(.white.opacity(0.45))
                    }
                }
            }
            .containerBackground(fond, for: .widget)
        }
    }

    private var textes: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text("COCKPIT").font(.caption2.weight(.bold)).foregroundStyle(bleu)
            Text(titre).font(.subheadline.weight(.semibold)).foregroundStyle(.white).lineLimit(3)
            if let s = sousTitre { Text(s).font(.caption).foregroundStyle(.white.opacity(0.6)).lineLimit(1) }
        }
    }

    private func rond(_ symbole: String, _ nom: LocalizedStringKey, _ intent: some AppIntent) -> some View {
        Button(intent: intent) {
            Image(systemName: symbole).font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                .frame(width: 36, height: 36).background(Color.white.opacity(0.12), in: Circle())
        }
        .buttonStyle(.plain).accessibilityLabel(nom)
    }
}

// MARK: - Centre de contrôle, écran verrouillé, bouton Action (iOS 18)

@available(iOS 18.0, *)
struct CommandeLecturePause: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "io.github.lebruntho.companion.commande.lecture") {
            ControlWidgetButton(action: LecturePauseIntent()) {
                Label("Lecture / Pause Cockpit", systemImage: "playpause.fill")
            }
        }
        .displayName("Lecture / Pause")
        .description("Met en pause ou relance ce que joue Cockpit.")
    }
}

@available(iOS 18.0, *)
struct CommandeSon: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "io.github.lebruntho.companion.commande.son") {
            ControlWidgetButton(action: BasculerIntent()) {
                Label("Son de Cockpit", systemImage: "hifispeaker.fill")
            }
        }
        .displayName("Son de Cockpit")
        .description("Démarre le son de Cockpit sur l'iPhone, ou l'arrête.")
    }
}

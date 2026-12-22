import SwiftUI
import EnceinteCore

/// Écran principal : un seul grand geste (démarrer / arrêter) et l'état dit en mots simples.
/// Tout le reste est rangé derrière la roue dentée.
struct VuePrincipale: View {
    @EnvironmentObject private var lecteur: Lecteur
    @EnvironmentObject private var reglages: Reglages
    @State private var feuille: Feuille?

    enum Feuille: String, Identifiable { case reglages, guide, envoi, minuteur, accueil; var id: String { rawValue } }

    /// Le boîtier dit ce qu'il joue : l'écran devient un lecteur.
    private var mediaAffiche: EtatMedia? {
        guard lecteur.etat == .lecture, let m = lecteur.media, m.aUnContenu else { return nil }
        return m
    }

    var body: some View {
        GeometryReader { geo in
            // iPhone Duo déplié (ou paysage) : deux colonnes. Plié : une colonne.
            let large = geo.size.width >= 600
            ZStack {
                Theme.fond.ignoresSafeArea()
                VStack(spacing: 0) {
                    entete
                    if large {
                        HStack(spacing: 28) {
                            VStack(spacing: 14) {
                                Spacer(minLength: 0)
                                if let m = mediaAffiche { VueLecteur(media: m, compact: true); arretDiscret }
                                else { bouton(diametre: min(geo.size.height * 0.48, 260)) }
                                Spacer(minLength: 0)
                            }
                            .frame(maxWidth: .infinity)
                            ScrollView {
                                VStack(alignment: .leading, spacing: 18) { phrases(centre: false); pastilles; raccourcis; cartes }
                                    .padding(.vertical, 12)
                                    .frame(minHeight: geo.size.height - 80, alignment: .center)
                            }
                            .scrollBounceBehavior(.basedOnSize)
                            .frame(maxWidth: .infinity)
                        }
                        .padding(.horizontal, 28)
                    } else {
                        ScrollView {
                            VStack(spacing: 22) {
                                if let m = mediaAffiche {
                                    VueLecteur(media: m).padding(.top, 8)
                                    arretDiscret
                                } else {
                                    bouton(diametre: min(geo.size.width * 0.56, 230)).padding(.top, 18)
                                    phrases(centre: true)
                                }
                                pastilles
                                raccourcis
                                cartes
                            }
                            .padding(.horizontal, 20)
                            .padding(.bottom, 24)
                        }
                        .scrollBounceBehavior(.basedOnSize)
                    }
                }
            }
        }
        .sheet(item: $feuille) { f in
            switch f {
            case .reglages: VueReglages()
            case .guide: NavigationStack { VueGuide() }
            case .envoi: VueEnvoi()
            case .minuteur: VueMinuteur()
            case .accueil: VueAccueil()
            }
        }
        .onAppear(perform: premiereOuverture)
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in lecteur.verifierBoitier() }
    }

    // MARK: - En-tête

    private var entete: some View {
        HStack(spacing: 10) {
            Marque()
            Text(Identite.nom).font(.headline).foregroundStyle(Theme.texte)
            Spacer()
            Button { feuille = .reglages } label: {
                Image(systemName: "gearshape.fill")
                    .font(.title3)
                    .foregroundStyle(Theme.discret)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel("Réglages")
        }
        .padding(.leading, 20)
        .padding(.trailing, 10)
        .padding(.top, 6)
    }

    // MARK: - Le grand bouton

    private var actif: Bool { lecteur.etat == .lecture }
    private var sonEnCours: Bool { actif && lecteur.chemin != nil && lecteur.sortieVoiture }

    private func bouton(diametre: CGFloat) -> some View {
        Button {
            if lecteur.etat == .arrete { lecteur.demarrer() } else if lecteur.etat == .lecture { lecteur.arreter() } else { lecteur.demarrer() }
        } label: {
            ZStack {
                if sonEnCours { Ondes(diametre: diametre) }
                Circle()
                    .fill(actif ? AnyShapeStyle(Theme.carte) : AnyShapeStyle(Theme.bleu))
                    .overlay(Circle().strokeBorder(Theme.bleu, lineWidth: actif ? 4 : 0))
                    .shadow(color: Theme.bleu.opacity(actif ? 0.0 : 0.35), radius: 18, y: 8)
                    .frame(width: diametre * 0.78, height: diametre * 0.78)
                Image(systemName: symbole)
                    .font(.system(size: diametre * 0.26, weight: .semibold))
                    .foregroundStyle(actif ? Theme.bleu : .white)
                    .offset(x: symbole == "play.fill" ? diametre * 0.02 : 0)
            }
            .frame(width: diametre, height: diametre)
            .contentShape(Circle())
        }
        .buttonStyle(Enfonce())
        .accessibilityLabel(titreBouton)
        .accessibilityHint(lecteur.etat == .lecture ? "Coupe le son de Cockpit et met le boîtier en pause." : "Envoie le son de Cockpit sur la voiture.")
    }

    private var symbole: String {
        switch lecteur.etat {
        case .lecture: return "stop.fill"
        case .arrete, .pause, .interrompu: return "play.fill"
        }
    }

    private var titreBouton: String {
        switch lecteur.etat {
        case .lecture: return String(localized: "Arrêter")
        case .pause, .interrompu: return String(localized: "Reprendre")
        case .arrete: return String(localized: "Démarrer")
        }
    }

    // MARK: - L'état en mots simples

    private func phrases(centre: Bool) -> some View {
        let (titre, detail) = textes
        return VStack(alignment: centre ? .center : .leading, spacing: 8) {
            Text(titre)
                .font(.title2.weight(.semibold))
                .foregroundStyle(Theme.texte)
                .multilineTextAlignment(centre ? .center : .leading)
            Text(detail)
                .font(.callout)
                .foregroundStyle(Theme.discret)
                .multilineTextAlignment(centre ? .center : .leading)
            if let m = lecteur.message {
                Label(m, systemImage: "info.circle")
                    .font(.footnote)
                    .foregroundStyle(Theme.alerte)
                    .multilineTextAlignment(.leading)
                    .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity, alignment: centre ? .center : .leading)
        .accessibilityElement(children: .combine)
    }

    private var textes: (String, String) {
        switch lecteur.etat {
        case .arrete:
            return (String(localized: "Prêt"), String(localized: "Appuie pour entendre Cockpit sur les enceintes de la voiture."))
        case .pause:
            return (String(localized: "En pause"), String(localized: "Le bouton lecture du volant relance le son."))
        case .interrompu:
            return (String(localized: "En pause pendant l'appel"), String(localized: "Cockpit est en pause lui aussi. Tout reprend à la fin de l'appel."))
        case .lecture:
            if lecteur.voiturePerdue {
                return (String(localized: "La voiture s'est déconnectée"), String(localized: "Cockpit est en pause. Arrêt complet dans quelques secondes si elle ne revient pas."))
            }
            guard case .connecte = lecteur.etatReseau else {
                return (String(localized: "Recherche du boîtier…"), String(localized: "Cockpit doit être allumé. Le son arrive dès qu'il répond."))
            }
            if !lecteur.sortieVoiture && !reglages.jouerHorsBluetooth {
                return (String(localized: "En attente de la voiture"), String(localized: "Le son reste coupé tant que l'iPhone n'est pas relié au Bluetooth de la voiture."))
            }
            let ou = lecteur.sortieVoiture ? lecteur.nomSortie : String(localized: "l'iPhone")
            return (String(localized: "Le son de Cockpit sort sur \(ou)"), lecteur.chemin == .direct
                    ? String(localized: "Liaison directe avec le boîtier, sans données mobiles.")
                    : String(localized: "Par Tailscale, en attendant le Wi-Fi du boîtier. Utilise les données mobiles."))
        }
    }

    /// En mode lecteur, l'arrêt complet devient un bouton discret (lecture/pause occupe la place centrale).
    private var arretDiscret: some View {
        VStack(spacing: 6) {
            Button { lecteur.arreter() } label: {
                Label("Arrêter le son sur l'iPhone", systemImage: "stop.fill")
                    .font(.footnote.weight(.semibold)).foregroundStyle(Theme.discret)
                    .padding(.vertical, 8).padding(.horizontal, 14)
                    .background(Theme.carte, in: Capsule())
            }
            .buttonStyle(.plain)
            if lecteur.voiturePerdue || !lecteur.sortieVoiture || lecteur.message != nil {
                Text(lecteur.message ?? textes.0).font(.footnote).foregroundStyle(Theme.alerte).multilineTextAlignment(.center)
            }
        }
    }

    /// Deux raccourcis rangés sous les repères : envoyer un lien, minuteur.
    private var raccourcis: some View {
        HStack(spacing: 10) {
            Button { feuille = .envoi } label: {
                Label("Envoyer un lien", systemImage: "paperplane.fill").frame(maxWidth: .infinity, minHeight: 28)
            }
            if lecteur.etat == .lecture {
                Button { feuille = .minuteur } label: {
                    Label(texteMinuteur, systemImage: lecteur.minuteur == nil ? "moon.zzz" : "moon.zzz.fill")
                        .frame(maxWidth: .infinity, minHeight: 28)
                }
            }
        }
        .font(.subheadline.weight(.medium))
        .lineLimit(1).minimumScaleFactor(0.8)
        .buttonStyle(.bordered)
        .tint(Theme.bleu)
    }

    private var texteMinuteur: String {
        switch lecteur.minuteur {
        case .jusqua(let fin)?:
            let minutes = max(1, Int((fin.timeIntervalSinceNow / 60).rounded(.up)))
            return String(localized: "Arrêt : \(minutes) min")
        case .finDeVideo?: return String(localized: "Arrêt en fin")
        case nil: return String(localized: "Minuteur")
        }
    }

    // MARK: - Trois repères

    private var pastilles: some View {
        HStack(spacing: 10) {
            Repere(symbole: symboleLiaison, titre: "Liaison", valeur: texteLiaison, alerte: lecteur.chemin == .tailscale || lecteur.chemin == .autre || (!actif && lecteur.presence == .absent))
            Repere(symbole: lecteur.sortieVoiture ? "car.fill" : "iphone", titre: "Sortie",
                   valeur: lecteur.sortieVoiture ? lecteur.nomSortie : String(localized: "Pas de voiture"), alerte: actif && !lecteur.sortieVoiture)
            Repere(symbole: "timer", titre: "Décalage", valeur: actif && lecteur.chemin != nil ? texteDecalage : "—", alerte: false)
        }
    }

    private var symboleLiaison: String {
        switch lecteur.chemin {
        case .direct: return "wifi"
        case .tailscale, .autre: return "globe"
        case nil:
            if actif { return "magnifyingglass" }
            switch lecteur.presence {
            case .present(.direct): return "wifi"
            case .present: return "globe"
            case .absent: return "wifi.slash"
            case .inconnue: return "wifi.slash"
            }
        }
    }

    private var texteLiaison: String {
        switch lecteur.chemin {
        case .direct: return String(localized: "Directe")
        case .tailscale: return "Tailscale"
        case .autre: return "Internet"
        case nil:
            if actif { return String(localized: "Recherche") }
            switch lecteur.presence {
            case .present(.direct): return String(localized: "Boîtier proche")
            case .present: return String(localized: "Boîtier joignable")
            case .absent: return String(localized: "Boîtier absent")
            case .inconnue: return "—"
            }
        }
    }

    private var texteDecalage: String {
        String(format: "≈ %.1f s", locale: .current, Double(lecteur.cibleMs) / 1000)
    }

    // MARK: - Cartes du bas

    @ViewBuilder private var cartes: some View {
        if !reglages.automatisationFaite {
            Button { feuille = .guide } label: {
                Carte {
                    HStack(spacing: 14) {
                        Image(systemName: "wand.and.stars")
                            .font(.title2).foregroundStyle(Theme.bleu).frame(width: 36)
                        VStack(alignment: .leading, spacing: 3) {
                            Text("Démarrage automatique").font(.headline).foregroundStyle(Theme.texte)
                            Text("Deux minutes de réglage, puis plus rien à toucher en montant en voiture.")
                                .font(.footnote).foregroundStyle(Theme.discret).multilineTextAlignment(.leading)
                        }
                        Spacer(minLength: 0)
                        Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(Theme.discret)
                    }
                }
            }
            .buttonStyle(.plain)
        }
    }

    // MARK: - Première ouverture

    private func premiereOuverture() {
        if let e = Demo.ecran, feuille == nil {
            feuille = Feuille(rawValue: e == "diagnostic" ? "reglages" : e)
        }
        guard !Demo.active else { return }
        lecteur.verifierBoitier()
        // Premier lancement : accueil guidé (réseau local demandé appli ouverte, plutôt qu'en plein trajet).
        if !reglages.accueilVu { feuille = .accueil }
    }
}

/// Un repère : pictogramme, intitulé, valeur.
private struct Repere: View {
    let symbole: String
    let titre: LocalizedStringKey
    let valeur: String
    let alerte: Bool

    var body: some View {
        VStack(spacing: 6) {
            Image(systemName: symbole)
                .font(.title3)
                .foregroundStyle(alerte ? Theme.alerte : Theme.bleu)
                .frame(height: 24)
            Text(valeur)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.texte)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Text(titre).font(.caption).foregroundStyle(Theme.discret)
        }
        .padding(.vertical, 14)
        .padding(.horizontal, 6)
        .frame(maxWidth: .infinity)
        .background(Theme.carte, in: RoundedRectangle(cornerRadius: Theme.rayon, style: .continuous))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(titre) : \(valeur)")
    }
}

/// Ondes qui s'éloignent du bouton quand le son sort (figées si « réduire les animations » est activé).
private struct Ondes: View {
    let diametre: CGFloat
    @Environment(\.accessibilityReduceMotion) private var sansMouvement
    @State private var phase = false

    var body: some View {
        ZStack {
            ForEach(0..<3, id: \.self) { i in
                Circle()
                    .stroke(Theme.bleu.opacity(sansMouvement ? 0.25 - Double(i) * 0.07 : (phase ? 0 : 0.45)), lineWidth: 3)
                    .frame(width: diametre * 0.78, height: diametre * 0.78)
                    .scaleEffect(sansMouvement ? 1.08 + CGFloat(i) * 0.08 : (phase ? 1.28 : 1.0))
                    .animation(sansMouvement ? nil : .easeOut(duration: 2.4).repeatForever(autoreverses: false).delay(Double(i) * 0.8), value: phase)
            }
        }
        .onAppear { phase = true }
        .accessibilityHidden(true)
    }
}

private struct Enfonce: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.95 : 1)
            .animation(.spring(response: 0.25, dampingFraction: 0.7), value: configuration.isPressed)
    }
}

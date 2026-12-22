import MediaPlayer
import SwiftUI
import EnceinteCore

/// Le lecteur : pochette, titre, progression, commandes. Affiché à la place du grand bouton quand le
/// boîtier dit ce qu'il joue.
struct VueLecteur: View {
    @EnvironmentObject private var lecteur: Lecteur
    let media: EtatMedia
    /// Vrai : pochette à gauche, commandes à droite (iPhone déplié).
    var compact = false

    var body: some View {
        VStack(spacing: compact ? 12 : 16) {
            HStack(spacing: 14) {
                Vignette(image: lecteur.pochette, cote: 64)
                VStack(alignment: .leading, spacing: 4) {
                    Text(media.titre ?? String(localized: "Son de Cockpit"))
                        .font(.headline).foregroundStyle(Theme.texte)
                        .lineLimit(3).multilineTextAlignment(.leading).minimumScaleFactor(0.85)
                    Text([media.artiste, media.appli].compactMap { $0 }.joined(separator: " · "))
                        .font(.subheadline).foregroundStyle(Theme.discret).lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .accessibilityElement(children: .combine)

            Progression(media: media)

            HStack(spacing: 0) {
                Commande(symbole: "backward.end.fill", nom: "Précédent", actif: media.peut.precedent, taille: 22) { lecteur.pistePrecedente() }
                Commande(symbole: "gobackward.10", nom: "Reculer de 10 secondes", actif: media.peut.deplacer, taille: 26) { lecteur.sauter(secondes: -10) }
                Button { lecteur.basculeDistante() } label: {
                    Image(systemName: media.lecture ? "pause.fill" : "play.fill")
                        .font(.system(size: 30, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 72, height: 72)
                        .background(Theme.bleu, in: Circle())
                }
                .buttonStyle(.plain)
                .frame(maxWidth: .infinity)
                .accessibilityLabel(media.lecture ? "Pause" : "Lecture")
                Commande(symbole: "goforward.10", nom: "Avancer de 10 secondes", actif: media.peut.deplacer, taille: 26) { lecteur.sauter(secondes: 10) }
                Commande(symbole: "forward.end.fill", nom: "Suivant", actif: media.peut.suivant, taille: 22) { lecteur.pisteSuivante() }
            }

            // Curseur de volume du système ; rien à montrer au simulateur.
            if !Demo.active {
                VolumeSysteme()
                    .frame(height: 28)
                    .accessibilityLabel("Volume de l'iPhone")
            }
        }
        .padding(16)
        .background(Theme.carte, in: RoundedRectangle(cornerRadius: Theme.rayon, style: .continuous))
    }
}

private struct Commande: View {
    let symbole: String
    let nom: LocalizedStringKey
    let actif: Bool
    let taille: CGFloat
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbole)
                .font(.system(size: taille, weight: .medium))
                .foregroundStyle(actif ? Theme.texte : Theme.discret.opacity(0.35))
                .frame(maxWidth: .infinity, minHeight: 56)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!actif)
        .accessibilityLabel(nom)
    }
}

struct Vignette: View {
    let image: UIImage?
    let cote: CGFloat

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                ZStack { Theme.trait; Image(systemName: "play.rectangle.fill").font(.title2).foregroundStyle(Theme.discret) }
            }
        }
        .frame(width: cote * 16 / 9 > 150 ? 150 : cote * 16 / 9, height: cote)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .accessibilityHidden(true)
    }
}

/// Barre de progression : montre ce qu'on ENTEND (retard audio retranché), déplaçable si le boîtier l'accepte.
private struct Progression: View {
    @EnvironmentObject private var lecteur: Lecteur
    let media: EtatMedia
    @State private var glisse: Double?

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.5)) { _ in
            let p = lecteur.positionActuelle()
            let duree = p?.duree
            let position = glisse ?? p?.position ?? 0
            VStack(spacing: 4) {
                if let duree, duree > 0 {
                    Slider(value: Binding(get: { min(position, duree) }, set: { glisse = $0 }), in: 0...duree) { enCours in
                        if !enCours, let g = glisse { lecteur.aller(secondes: g); glisse = nil }
                    }
                    .tint(Theme.bleu)
                    .disabled(!media.peut.deplacer)
                    .accessibilityLabel("Position")
                    .accessibilityValue("\(Self.temps(position)) sur \(Self.temps(duree))")
                    HStack {
                        Text(Self.temps(position))
                        Spacer()
                        Text("-" + Self.temps(max(0, duree - position)))
                    }
                    .font(.caption.monospacedDigit()).foregroundStyle(Theme.discret)
                } else {
                    HStack(spacing: 6) {
                        Circle().fill(media.lecture ? Color.red : Theme.discret).frame(width: 7, height: 7)
                        Text(media.lecture ? "En direct" : "En pause").font(.caption.weight(.semibold)).foregroundStyle(Theme.discret)
                        Spacer()
                    }
                }
            }
        }
    }

    static func temps(_ s: Double) -> String {
        let t = Int(s.rounded(.down)), h = t / 3600, m = t % 3600 / 60, sec = t % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, sec) : String(format: "%d:%02d", m, sec)
    }
}

/// Curseur de volume du système (celui des boutons latéraux). Vide au simulateur.
private struct VolumeSysteme: UIViewRepresentable {
    func makeUIView(context: Context) -> MPVolumeView {
        let v = MPVolumeView(frame: .zero)
        v.tintColor = UIColor(Theme.bleu)
        return v
    }
    func updateUIView(_ uiView: MPVolumeView, context: Context) {}
}

// MARK: - Envoyer un lien, historique

struct VueEnvoi: View {
    @EnvironmentObject private var lecteur: Lecteur
    @StateObject private var historique = Historique.partage
    @Environment(\.dismiss) private var fermer
    @State private var saisie = ""
    @State private var enCours = false
    @State private var retour: String?
    @State private var reussi = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("https://youtu.be/…", text: $saisie)
                        .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                        .onSubmit { envoyer(saisie) }
                    HStack {
                        PasteButton(payloadType: String.self) { textes in
                            if let t = textes.first { saisie = LienCockpit.extraire(de: t)?.absoluteString ?? t }
                        }
                        .labelStyle(.titleAndIcon)
                        Spacer()
                        Button { envoyer(saisie) } label: {
                            if enCours { ProgressView() } else { Text("Lire sur Cockpit").fontWeight(.semibold) }
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(enCours || LienCockpit.extraire(de: saisie) == nil)
                    }
                    if let retour {
                        Label(retour, systemImage: reussi ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                            .font(.footnote).foregroundStyle(reussi ? Color.green : Theme.alerte)
                    }
                } header: {
                    Text("Lien YouTube")
                } footer: {
                    Text("Depuis YouTube ou Safari, c'est plus court : Partager, puis « Lire sur Cockpit ».")
                }

                if !historique.entrees.isEmpty {
                    Section {
                        ForEach(historique.entrees) { e in
                            Button { if let l = e.lien { envoyer(l) } } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(e.titre ?? e.lien ?? String(localized: "Sans titre")).foregroundStyle(Theme.texte).lineLimit(2)
                                        Text([e.artiste, e.date.formatted(.relative(presentation: .named))].compactMap { $0 }.joined(separator: " · "))
                                            .font(.caption).foregroundStyle(Theme.discret)
                                    }
                                    Spacer(minLength: 8)
                                    if e.lien != nil { Image(systemName: "play.circle").foregroundStyle(Theme.bleu) }
                                }
                            }
                            .disabled(e.lien == nil || enCours)
                        }
                        .onDelete { i in i.map { historique.entrees[$0] }.forEach(historique.supprimer) }
                        Button("Effacer l'historique", role: .destructive) { historique.effacer() }
                    } header: {
                        Text("Dernières vidéos")
                    } footer: {
                        Text("Gardé sur cet iPhone seulement. Les vidéos envoyées d'ici peuvent être relancées d'un toucher.")
                    }
                }
            }
            .navigationTitle("Envoyer à Cockpit")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("OK") { fermer() } } }
        }
    }

    private func envoyer(_ texte: String) {
        guard let lien = LienCockpit.extraire(de: texte) else {
            retour = String(localized: "Ce n'est pas un lien YouTube."); reussi = false; return
        }
        enCours = true
        retour = nil
        Task {
            let r = await lecteur.envoyerLien(lien)
            enCours = false
            switch r {
            case .ok: retour = String(localized: "Envoyé : Cockpit ouvre la vidéo."); reussi = true; saisie = ""
            case .refuse(let raison): retour = String(localized: "Cockpit a refusé : \(raison)"); reussi = false
            case .injoignable: retour = String(localized: "Cockpit ne répond pas (boîtier éteint, ou pas encore à jour)."); reussi = false
            }
        }
    }
}

// MARK: - Minuteur d'arrêt

struct VueMinuteur: View {
    @EnvironmentObject private var lecteur: Lecteur
    @Environment(\.dismiss) private var fermer

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    ForEach([15, 30, 60], id: \.self) { m in
                        Button { lecteur.reglerMinuteur(minutes: m); fermer() } label: {
                            Label("Dans \(m) minutes", systemImage: "timer").foregroundStyle(Theme.texte)
                        }
                    }
                    if lecteur.media?.dureeMs != nil {
                        Button { lecteur.reglerMinuteurFinDeVideo(); fermer() } label: {
                            Label("À la fin de la vidéo", systemImage: "flag.checkered").foregroundStyle(Theme.texte)
                        }
                    }
                } footer: {
                    Text("À l'échéance, Cockpit est mis en pause et le son s'arrête sur l'iPhone.")
                }
                if lecteur.minuteur != nil {
                    Section {
                        Button("Annuler le minuteur", role: .destructive) { lecteur.reglerMinuteur(minutes: nil); fermer() }
                    }
                }
            }
            .navigationTitle("Minuteur d'arrêt")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("OK") { fermer() } } }
        }
        .presentationDetents([.medium])
    }
}

// MARK: - Premier lancement

struct VueAccueil: View {
    @EnvironmentObject private var lecteur: Lecteur
    @EnvironmentObject private var reglages: Reglages
    @Environment(\.dismiss) private var fermer
    @State private var reseauDemande = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    HStack(spacing: 14) {
                        Marque(taille: 48)
                        Text("Le son de Cockpit sur les enceintes de la voiture, sans y penser.")
                            .font(.title3.weight(.semibold)).foregroundStyle(Theme.texte)
                    }
                    Carte {
                        VStack(alignment: .leading, spacing: 10) {
                            Label("1. Trouver le boîtier", systemImage: "wifi").font(.headline).foregroundStyle(Theme.texte)
                            Text("iOS va demander l'accès au réseau local : accepte. Il sert à joindre Cockpit sur son propre Wi-Fi, sans données mobiles.")
                                .font(.callout).foregroundStyle(Theme.discret)
                            Button(reseauDemande ? "Demandé" : "Autoriser le réseau local") {
                                reseauDemande = true
                                lecteur.decouverte.demarrerEcoute()
                                lecteur.verifierBoitier()
                            }
                            .buttonStyle(.borderedProminent).tint(Theme.bleu).disabled(reseauDemande)
                        }
                    }
                    Carte {
                        VStack(alignment: .leading, spacing: 10) {
                            Label("2. Démarrer tout seul", systemImage: "wand.and.stars").font(.headline).foregroundStyle(Theme.texte)
                            Text("Une automatisation Raccourcis lance le son dès que l'iPhone se relie au Bluetooth de la voiture. Deux minutes, une seule fois.")
                                .font(.callout).foregroundStyle(Theme.discret)
                            NavigationLink("Voir le pas à pas") { VueGuide() }
                                .buttonStyle(.bordered)
                        }
                    }
                    Carte {
                        VStack(alignment: .leading, spacing: 8) {
                            Label("Ce qu'iOS ne permet pas", systemImage: "info.circle").font(.headline).foregroundStyle(Theme.texte)
                            Text("Une appli ne peut pas se lancer seule sans cette automatisation, ni apparaître dans CarPlay sans un droit accordé par Apple. Tout le reste est automatique.")
                                .font(.footnote).foregroundStyle(Theme.discret)
                        }
                    }
                }
                .padding(20)
            }
            .background(Theme.fond.ignoresSafeArea())
            .navigationTitle("Bienvenue")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Commencer") { reglages.accueilVu = true; fermer() } } }
        }
        .interactiveDismissDisabled()
    }
}

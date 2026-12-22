import Combine
import SwiftUI
import EnceinteCore

/// Réglages : l'automatisation d'abord, le son ensuite, la technique tout au fond.
struct VueReglages: View {
    @EnvironmentObject private var lecteur: Lecteur
    @EnvironmentObject private var reglages: Reglages
    @Environment(\.dismiss) private var fermer
    @State private var latence = Double(Latence.parDefautMs)
    @State private var chemin: [Destination] = []

    enum Destination: Hashable { case guide, adresses, diagnostic }

    var body: some View {
        NavigationStack(path: $chemin) {
            Form {
                Section {
                    NavigationLink(value: Destination.guide) {
                        Label {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Démarrage automatique")
                                Text(reglages.automatisationFaite ? "Réglé" : "À régler, deux minutes")
                                    .font(.footnote).foregroundStyle(reglages.automatisationFaite ? Theme.discret : Theme.alerte)
                            }
                        } icon: { Image(systemName: "wand.and.stars") }
                    }
                } footer: {
                    Text("L'arrêt est déjà automatique : quand la voiture se déconnecte, et pendant les appels.")
                }

                Section {
                    Toggle("Décalage réglé tout seul", isOn: $reglages.latenceAuto)
                    if !reglages.latenceAuto {
                        VStack(alignment: .leading) {
                            Text("Tampon : \(Int(latence)) ms").monospacedDigit()
                            Slider(value: $latence, in: Double(Latence.minimumMs)...Double(Latence.maximumMs), step: 20) { enCours in
                                if !enCours { reglages.latenceMs = Int(latence) }
                            }
                        }
                    }
                } header: {
                    Text("Son")
                } footer: {
                    Text(reglages.latenceAuto
                         ? "En liaison directe, le son part avec environ 0,2 s de réserve ; par Tailscale, 1 s. Si le son hache, la réserve monte d'un cran toute seule, puis redescend doucement quand tout va bien. Le Bluetooth de la voiture ajoute son propre retard, que l'appli ne peut pas réduire."
                         : "Plus bas : son plus proche de l'image, mais des coupures si le réseau hoquette.")
                }

                Section {
                    Picker("Boutons de l'écran verrouillé", selection: $reglages.boutons) {
                        Text("Automatique").tag(PreferenceBoutons.auto)
                        Text("Reculer / avancer de 10 s").tag(PreferenceBoutons.sauts)
                        Text("Précédent / suivant").tag(PreferenceBoutons.pistes)
                    }
                } header: {
                    Text("Télécommande")
                } footer: {
                    Text("iOS n'affiche qu'une paire de boutons autour de lecture/pause. En automatique : ±10 s pour les podcasts et les vidéos longues, précédent/suivant pour la musique. Les boutons du volant suivent le même choix ; les deux paires restent toujours dans l'appli.\n\nLe volume est celui de l'iPhone : boutons latéraux, centre de contrôle ou molette de la voiture. L'appli ne touche pas au volume du boîtier.")
                }

                Section {
                    TextField("ABCDE-FGH23", text: $reglages.code)
                        .monospaced()
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                } header: {
                    Text("Code de Cockpit")
                } footer: {
                    Text("Affiché sur le boîtier : ⚙ > Avancé > Code du Compagnon. Il protège la télécommande et le titre en cours. Le son marche sans.")
                }

                Section {
                    LabeledContent("Boîtier", value: texteBoitier)
                    if let m = lecteur.media {
                        LabeledContent("Télécommande", value: m.aUnContenu ? String(localized: "Active") : String(localized: "Prête, rien ne joue"))
                    } else if lecteur.etat == .lecture {
                        LabeledContent("Télécommande", value: String(localized: "À associer"))
                    }
                } header: {
                    Text("État")
                } footer: {
                    Text("Widgets (écran d'accueil et écran verrouillé), commandes du centre de contrôle et bouton Action : cherche « Cockpit » en les ajoutant. Depuis YouTube : Partager, puis « Lire sur Cockpit ».")
                }

                Section {
                    Toggle("Économiser les données mobiles", isOn: $reglages.economieDonnees)
                } footer: {
                    Text("Par Tailscale, le son consomme environ 700 Mo par heure, même quand rien ne joue. Avec cette option, l'appli s'arrête après 3 minutes de silence. La liaison directe ne consomme aucune donnée mobile.")
                }

                Section("Avancé") {
                    NavigationLink(value: Destination.adresses) {
                        Label("Adresses de secours", systemImage: "point.3.connected.trianglepath.dotted")
                    }
                    NavigationLink(value: Destination.diagnostic) {
                        Label("Diagnostic", systemImage: "waveform.path.ecg")
                    }
                    Toggle("Jouer aussi sans la voiture", isOn: $reglages.jouerHorsBluetooth)
                }

                Section {
                    HStack { Text("Version"); Spacer(); Text(Identite.version).foregroundStyle(.secondary) }
                } footer: {
                    Text("\(Identite.nom) joue sur la voiture le son du boîtier Cockpit. Rien ne sort de l'iPhone à part ce dialogue avec le boîtier.")
                }
            }
            .navigationTitle("Réglages")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("OK") { fermer() } } }
            .navigationDestination(for: Destination.self) { d in
                switch d {
                case .guide: VueGuide()
                case .adresses: VueAdresses()
                case .diagnostic: VueDiagnostic()
                }
            }
            .onAppear {
                latence = Double(reglages.latenceMs)
                if Demo.ecran == "diagnostic", chemin.isEmpty { chemin = [.diagnostic] }
            }
        }
    }
}

extension VueReglages {
    /// Le boîtier est-il joignable, et par où ?
    var texteBoitier: String {
        switch lecteur.chemin {
        case .direct?: return String(localized: "Relié par son Wi-Fi")
        case .tailscale?: return String(localized: "Relié par Tailscale")
        case .autre?: return String(localized: "Relié")
        case nil:
            switch lecteur.presence {
            case .present(.direct): return String(localized: "Joignable par son Wi-Fi")
            case .present: return String(localized: "Joignable par Tailscale")
            case .absent: return String(localized: "Ne répond pas")
            case .inconnue: return String(localized: "Pas encore vérifié")
            }
        }
    }
}

/// Adresses de secours (Tailscale). L'adresse directe n'y figure pas : elle est trouvée toute seule.
struct VueAdresses: View {
    @EnvironmentObject private var reglages: Reglages
    @State private var nouvelle = ""

    var body: some View {
        Form {
            Section {
                ForEach(reglages.hotes, id: \.self) { h in
                    HStack {
                        Text(h).monospaced()
                        Spacer()
                        if let p = PointAcces.analyser(h) {
                            Text(etiquette(Chemin.de(hote: p.hote))).font(.footnote).foregroundStyle(.secondary)
                        } else {
                            Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange)
                        }
                    }
                }
                .onDelete { reglages.hotes.remove(atOffsets: $0) }
                .onMove { reglages.hotes.move(fromOffsets: $0, toOffset: $1) }

                HStack {
                    TextField("Adresse ou adresse:port", text: $nouvelle)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                        .onSubmit(ajouter)
                    Button("Ajouter", action: ajouter).disabled(PointAcces.analyser(nouvelle) == nil)
                }
            } footer: {
                Text("Essayées dans l'ordre quand le Wi-Fi du boîtier n'est pas joignable. Le Wi-Fi du boîtier, lui, est trouvé tout seul : inutile de saisir son adresse, elle change à chaque démarrage du boîtier. Port 8888 par défaut.")
            }
            Section {
                Button("Effacer les adresses", role: .destructive) { reglages.reinitialiserHotes() }
            }
        }
        .navigationTitle("Adresses de secours")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { EditButton() }
    }

    private func etiquette(_ c: Chemin) -> String {
        switch c {
        case .direct: return String(localized: "réseau local")
        case .tailscale: return "Tailscale"
        case .autre: return "Internet"
        }
    }

    private func ajouter() {
        guard let p = PointAcces.analyser(nouvelle) else { return }
        if !reglages.hotes.contains(p.description) { reglages.hotes.append(p.description) }
        nouvelle = ""
    }
}

/// Tout le détail technique, pour comprendre un souci sans brancher l'iPhone au Mac.
struct VueDiagnostic: View {
    @EnvironmentObject private var lecteur: Lecteur
    @EnvironmentObject private var reglages: Reglages
    @State private var releve = DecouverteBoitier.Releve()
    @State private var journal: [String] = []
    private let horloge = Timer.publish(every: 2, on: .main, in: .common).autoconnect()

    var body: some View {
        Form {
            Section("Liaison") {
                ligne("État", texteReseau)
                ligne("Chemin", texteChemin)
                ligne("Reconnexions", "\(lecteur.reconnexions)")
                ligne("Sortie audio", lecteur.sortie)
            }
            Section("Tampon") {
                ligne("Réserve visée", "\(lecteur.cibleMs) ms" + (reglages.latenceAuto ? String(localized: " (automatique)") : String(localized: " (manuelle)")))
                ligne("Réserve actuelle", String(format: "%.0f ms%@", lecteur.stats.niveauMs, lecteur.stats.enAttente ? String(localized: " (remplissage)") : ""))
                ligne("Trous", "\(lecteur.stats.sousAlimentations)")
                ligne("Rattrapages", String(format: String(localized: "%llu (%.0f ms jetées)"), lecteur.stats.rattrapages, lecteur.stats.jeteesMs))
                ligne("Retenu, direct", reglages.cibleApprise(.direct).map { "\($0) ms" } ?? String(localized: "rien"))
                ligne("Retenu, Tailscale", reglages.cibleApprise(.tailscale).map { "\($0) ms" } ?? String(localized: "rien"))
                Button("Oublier les réserves retenues") { reglages.oublierCibles() }
            }
            Section {
                ligne("Wi-Fi de l'iPhone", releve.wifi)
                ligne("Passerelle lue", releve.passerelle)
                ligne("Annonces Bonjour", releve.bonjour.isEmpty ? String(localized: "aucune") : releve.bonjour.joined(separator: "\n"))
                ligne("Dernière adresse directe", releve.memoire)
                ligne("Tour complet du réseau", releve.balayage)
            } header: {
                Text("Recherche du boîtier")
            } footer: {
                Text("La passerelle est le moyen normal. Si iOS refuse de la donner, l'annonce Bonjour du boîtier (pendant une session CarPlay) ou l'adresse mémorisée prennent le relais ; en dernier recours, en voiture, l'appli essaie toutes les adresses du petit réseau du boîtier.")
            }
            Section {
                ShareLink(item: Journal.partage.fichier) {
                    Label("Envoyer le journal complet", systemImage: "square.and.arrow.up")
                }
                if journal.isEmpty {
                    Text("Rien pour l'instant.").foregroundStyle(.secondary)
                } else {
                    ForEach(Array(journal.enumerated()), id: \.offset) { _, l in
                        Text(l).font(.caption.monospaced()).textSelection(.enabled)
                    }
                }
            } header: {
                Text("Journal (le plus récent en haut)")
            } footer: {
                Text("Démarrages, connexions, sorties audio, relances : gardé d'une ouverture à l'autre, pour comprendre un trajet où le son n'est pas parti tout seul.")
            }
        }
        .navigationTitle("Diagnostic")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear(perform: relever)
        .onReceive(horloge) { _ in relever() }
    }

    private func relever() {
        _ = lecteur.decouverte.candidats()
        releve = lecteur.decouverte.releve
        journal = Journal.partage.dernieres(80)
        if Demo.active {
            releve = .init(wifi: "192.168.49.149 (254 adresses)", passerelle: "192.168.49.14",
                           bonjour: ["Screenmate : 192.168.49.14"], memoire: "192.168.49.14", balayage: String(localized: "pas fait"))
        }
    }

    private var texteReseau: String {
        switch lecteur.etatReseau {
        case .arrete: return String(localized: "déconnecté")
        case .connexion(let h): return String(localized: "connexion à \(h.description)…")
        case .connecte(let h): return String(localized: "connecté à \(h.description)")
        case .attente(let h, let d, let r): return String(localized: "\(r) ; nouvel essai sur \(h.description) dans \(Int(d.rounded())) s")
        }
    }

    private var texteChemin: String {
        switch lecteur.chemin {
        case .direct:
            let par: String
            switch lecteur.sourceDirecte {
            case .passerelle: par = String(localized: "trouvé par la passerelle")
            case .bonjour: par = String(localized: "trouvé par Bonjour")
            case .memoire: par = String(localized: "adresse mémorisée")
            case .balayage: par = String(localized: "trouvé par le tour du réseau")
            case nil: par = String(localized: "adresse saisie à la main")
            }
            return String(localized: "direct (Wi-Fi du boîtier), \(par)")
        case .tailscale: return String(localized: "par Tailscale")
        case .autre: return String(localized: "par Internet")
        case nil: return String(localized: "aucun")
        }
    }

    private func ligne(_ titre: LocalizedStringKey, _ valeur: String) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline) {
                Text(titre)
                Spacer()
                Text(valeur).foregroundStyle(.secondary).monospacedDigit().multilineTextAlignment(.trailing)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(titre)
                Text(valeur).foregroundStyle(.secondary).monospacedDigit()
            }
        }
    }
}

import SwiftUI

/// Pas à pas pour créer l'automatisation Raccourcis « Tesla connectée en Bluetooth → Démarrer ».
/// iOS ne laisse aucune appli installer une automatisation à la place de l'utilisateur : on le guide.
struct VueGuide: View {
    @EnvironmentObject private var reglages: Reglages
    @Environment(\.dismiss) private var fermer
    @Environment(\.openURL) private var ouvrir

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("Une fois ce réglage fait, monter en voiture suffit : dès que l'iPhone se relie au Bluetooth de la Tesla, \(Identite.nomCourt) démarre tout seul, iPhone verrouillé, dans la poche.")
                    .font(.callout).foregroundStyle(Theme.discret)

                Etape(numero: 1, titre: "Ouvre Raccourcis, onglet Automatisation",
                      texte: "Touche le « + » en haut à droite, puis choisis « Bluetooth » dans la liste.") {
                    Maquette {
                        LigneMaquette(symbole: "bolt.horizontal.circle.fill", couleur: .orange, titre: String(localized: "Automatisation"), detail: String(localized: "onglet du bas"), repere: false)
                        LigneMaquette(symbole: "plus", couleur: Theme.bleu, titre: String(localized: "Nouvelle automatisation"), detail: nil, repere: true)
                        LigneMaquette(symbole: "dot.radiowaves.left.and.right", couleur: .blue, titre: String(localized: "Bluetooth"), detail: String(localized: "Ex. : « Quand mon iPhone se connecte… »"), repere: true)
                    }
                }

                Etape(numero: 2, titre: "Choisis la Tesla",
                      texte: "Appareil : ta Tesla. Garde « Est connecté » coché. Tout en bas, choisis « Exécuter immédiatement » et laisse « M'avertir lors de l'exécution » éteint. Puis « Suivant ».") {
                    Maquette {
                        LigneMaquette(symbole: "car.fill", couleur: .gray, titre: String(localized: "Appareil"), detail: String(localized: "Tesla Model Y"), repere: true)
                        LigneMaquette(symbole: "checkmark.circle.fill", couleur: Theme.bleu, titre: String(localized: "Est connecté"), detail: nil, repere: false)
                        LigneMaquette(symbole: "checkmark.circle.fill", couleur: Theme.bleu, titre: String(localized: "Exécuter immédiatement"), detail: String(localized: "sans demander de confirmation"), repere: true)
                    }
                }

                Etape(numero: 3, titre: "Ajoute l'action « Démarrer »",
                      texte: "Touche « Nouvelle automatisation vide », puis « Ajouter une action ». Cherche « \(Identite.nomCourt) » et choisis « Démarrer ». Termine par « OK ».") {
                    Maquette {
                        LigneMaquette(symbole: "magnifyingglass", couleur: .gray, titre: Identite.nomCourt, detail: String(localized: "dans la recherche d'actions"), repere: false)
                        LigneMaquette(symbole: "play.fill", couleur: Theme.bleu, titre: String(localized: "Démarrer"), detail: Identite.nom, repere: true)
                    }
                }

                Carte {
                    VStack(alignment: .leading, spacing: 8) {
                        Label("Rien à prévoir pour l'arrêt", systemImage: "checkmark.seal.fill")
                            .font(.headline).foregroundStyle(Theme.texte)
                        Text("Quand la Tesla se déconnecte, \(Identite.nomCourt) met Cockpit en pause puis s'arrête de lui-même. Pendant un appel, il se met en pause et reprend à la fin.")
                            .font(.footnote).foregroundStyle(Theme.discret)
                        Text("Dans l'action « Démarrer », l'option « Relancer aussi la lecture sur le boîtier » reste éteinte par défaut : la dernière vidéo ne repart pas toute seule quand tu montes en voiture.")
                            .font(.footnote).foregroundStyle(Theme.discret)
                    }
                }

                Button {
                    if let u = URL(string: "shortcuts://") { ouvrir(u) }
                } label: {
                    Label("Ouvrir Raccourcis", systemImage: "arrow.up.forward.app")
                        .font(.headline).frame(maxWidth: .infinity, minHeight: 50)
                }
                .buttonStyle(.borderedProminent)
                .tint(Theme.bleu)

                Toggle(isOn: $reglages.automatisationFaite) {
                    Text("C'est fait").font(.headline).foregroundStyle(Theme.texte)
                }
                .tint(Theme.bleu)
                .padding(16)
                .background(Theme.carte, in: RoundedRectangle(cornerRadius: Theme.rayon, style: .continuous))
            }
            .padding(20)
        }
        .background(Theme.fond.ignoresSafeArea())
        .navigationTitle("Démarrage automatique")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Fermer") { fermer() } } }
    }
}

private struct Etape<Schema: View>: View {
    let numero: Int
    let titre: LocalizedStringKey
    let texte: LocalizedStringKey
    @ViewBuilder var schema: Schema

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Text("\(numero)")
                    .font(.headline.monospacedDigit()).foregroundStyle(.white)
                    .frame(width: 28, height: 28)
                    .background(Theme.bleu, in: Circle())
                    .accessibilityLabel("Étape \(numero)")
                Text(titre).font(.headline).foregroundStyle(Theme.texte)
            }
            Text(texte).font(.callout).foregroundStyle(Theme.discret)
            schema
        }
    }
}

/// Schéma d'un écran de Raccourcis : quelques lignes, celle à toucher est entourée.
private struct Maquette<Lignes: View>: View {
    @ViewBuilder var lignes: Lignes
    var body: some View {
        VStack(spacing: 0) { lignes }
            .background(Theme.carte, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(Theme.trait))
            .accessibilityHidden(true)
    }
}

private struct LigneMaquette: View {
    let symbole: String
    let couleur: Color
    let titre: String
    let detail: String?
    let repere: Bool

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: symbole).foregroundStyle(couleur).frame(width: 26)
            VStack(alignment: .leading, spacing: 1) {
                Text(titre).font(.subheadline.weight(.medium)).foregroundStyle(Theme.texte)
                if let detail { Text(detail).font(.caption).foregroundStyle(Theme.discret) }
            }
            Spacer(minLength: 0)
            if repere {
                Image(systemName: "hand.tap.fill").foregroundStyle(Theme.bleu)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(repere ? Theme.bleu.opacity(0.10) : .clear)
    }
}

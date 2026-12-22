import SwiftUI

@main
struct CompagnonApp: App {
    init() {
        // Crée le lecteur dès le lancement (y compris lancement en arrière-plan par un intent ou
        // par une commande distante) pour que les boutons du volant soient branchés.
        _ = Lecteur.partage
        // Les intents communs (widgets, centre de contrôle, Raccourcis) passent par le lecteur quand l'appli tourne.
        Crochets.commander = { await Lecteur.partage.commanderMemeArrete($0) }
        Crochets.basculerSon = {
            let lecteur = Lecteur.partage
            if lecteur.etat == .arrete { return lecteur.demarrer() }
            lecteur.arreter()
            return false
        }
    }

    var body: some Scene {
        WindowGroup {
            VuePrincipale()
                .environmentObject(Lecteur.partage)
                .environmentObject(Reglages.partage)
                .tint(Theme.bleu)
        }
    }
}

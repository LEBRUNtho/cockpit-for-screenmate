import Foundation
import WidgetKit
import EnceinteCore

/// Dernières vidéos envoyées ou jouées. Reste sur l'iPhone, effaçable d'un geste.
@MainActor
final class Historique: ObservableObject {
    static let partage = Historique()
    static let maximum = 15

    struct Entree: Codable, Identifiable, Equatable {
        var id = UUID()
        var titre: String?
        var artiste: String?
        var lien: String?
        var date: Date
    }

    @Published private(set) var entrees: [Entree] = []
    private let cle = "historique"

    private init() {
        if Demo.active {
            entrees = [Entree(titre: String(localized: "Comment fonctionne une batterie de voiture électrique"), artiste: String(localized: "La chaîne des curieux"), lien: "https://youtu.be/demo1", date: Date().addingTimeInterval(-900)),
                       Entree(titre: String(localized: "Les Quatre Saisons : L'Hiver"), artiste: String(localized: "Orchestre de chambre"), lien: nil, date: Date().addingTimeInterval(-7200)),
                       Entree(titre: String(localized: "Traverser les Alpes à vélo"), artiste: String(localized: "Carnets de route"), lien: "https://youtu.be/demo3", date: Date().addingTimeInterval(-90000))]
            return
        }
        if let d = UserDefaults.standard.data(forKey: cle), let l = try? JSONDecoder().decode([Entree].self, from: d) { entrees = l }
    }

    private func enregistrer() {
        entrees = Array(entrees.prefix(Self.maximum))
        guard !Demo.active else { return }
        UserDefaults.standard.set(try? JSONEncoder().encode(entrees), forKey: cle)
    }

    /// Un lien vient d'être envoyé au boîtier.
    func noterEnvoi(_ lien: URL) {
        entrees.removeAll { $0.lien == lien.absoluteString }
        entrees.insert(Entree(lien: lien.absoluteString, date: Date()), at: 0)
        enregistrer()
    }

    /// Le boîtier annonce un titre : il complète le dernier lien envoyé (dans les 2 minutes), sinon s'ajoute.
    func noterLecture(titre: String, artiste: String?) {
        if let i = entrees.firstIndex(where: { $0.titre == titre }) {
            var e = entrees.remove(at: i); e.date = Date(); e.artiste = artiste ?? e.artiste
            entrees.insert(e, at: 0)
        } else if let premier = entrees.first, premier.titre == nil, premier.lien != nil, Date().timeIntervalSince(premier.date) < 120 {
            entrees[0].titre = titre; entrees[0].artiste = artiste
        } else {
            entrees.insert(Entree(titre: titre, artiste: artiste, date: Date()), at: 0)
        }
        enregistrer()
    }

    func supprimer(_ e: Entree) { entrees.removeAll { $0.id == e.id }; enregistrer() }
    func effacer() { entrees = []; enregistrer() }
}

/// Demande aux widgets de se redessiner (sans effet s'il n'y en a pas).
enum Tuiles {
    static func rafraichir() { WidgetCenter.shared.reloadAllTimelines() }
}

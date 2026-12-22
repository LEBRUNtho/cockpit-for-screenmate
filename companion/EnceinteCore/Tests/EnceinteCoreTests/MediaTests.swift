import XCTest
@testable import EnceinteCore

private let exemple = """
{"version":7,"lecture":true,"titre":"Le podcast du jour","artiste":"Une chaîne","appli":"YouTube",
 "duree_ms":3600000,"position_ms":120000,"position_a_ms":5000000,"vitesse":1.0,"pochette":"abc123",
 "peut":{"suivant":true,"precedent":false,"deplacer":true}}
"""

final class EtatMediaTests: XCTestCase {
    private func decoder(_ s: String) throws -> EtatMedia { try JSONDecoder().decode(EtatMedia.self, from: Data(s.utf8)) }

    func testDecodageComplet() throws {
        let e = try decoder(exemple)
        XCTAssertEqual(e.version, 7)
        XCTAssertTrue(e.lecture)
        XCTAssertEqual(e.titre, "Le podcast du jour")
        XCTAssertEqual(e.artiste, "Une chaîne")
        XCTAssertEqual(e.appli, "YouTube")
        XCTAssertEqual(e.dureeMs, 3_600_000)
        XCTAssertEqual(e.positionMs, 120_000)
        XCTAssertEqual(e.positionAMs, 5_000_000)
        XCTAssertEqual(e.pochette, "abc123")
        XCTAssertEqual(e.peut, .init(suivant: true, precedent: false, deplacer: true))
        XCTAssertTrue(e.aUnContenu)
    }

    func testDecodageDesNullsEtDesChampsAbsents() throws {
        let e = try decoder(#"{"version":1,"lecture":false,"titre":null,"artiste":null,"appli":null,"duree_ms":null,"position_ms":null,"position_a_ms":0,"vitesse":1,"pochette":null,"peut":{"suivant":false,"precedent":false,"deplacer":false}}"#)
        XCTAssertNil(e.titre); XCTAssertNil(e.dureeMs); XCTAssertNil(e.positionMs); XCTAssertNil(e.pochette)
        XCTAssertFalse(e.aUnContenu)
        let minimal = try decoder(#"{"version":3}"#)
        XCTAssertEqual(minimal.vitesse, 1)
        XCTAssertEqual(minimal.peut, .init())
        XCTAssertFalse(minimal.lecture)
    }

    func testValeursAberrantesNeutralisees() throws {
        let e = try decoder(#"{"version":2,"lecture":true,"titre":"   ","duree_ms":0,"position_ms":-5,"vitesse":0}"#)
        XCTAssertNil(e.titre, "un titre vide ne compte pas")
        XCTAssertNil(e.dureeMs); XCTAssertNil(e.positionMs)
        XCTAssertEqual(e.vitesse, 1)
    }

    /// Réponse relevée telle quelle sur le vrai boîtier le 05/12/2026 (GET /etat par Tailscale).
    func testReponseDuVraiBoitier() throws {
        let e = try decoder(#"{"version":15,"lecture":true,"titre":"When you have no patience","artiste":"Zach Star Himself","appli":"YouTube ReVanced","duree_ms":184000,"position_ms":7252,"position_a_ms":1796494124819,"vitesse":1.00,"pochette":"a83716f9","peut":{"suivant":true,"precedent":true,"deplacer":true}}"#)
        XCTAssertEqual(e.version, 15)
        XCTAssertEqual(e.dureeMs, 184_000)
        XCTAssertEqual(e.positionAMs, 1_796_494_124_819)
        XCTAssertEqual(e.pochette, "a83716f9")
        // Vidéo de 3 min avec suivant possible : précédent/suivant ; l'horloge est une heure murale.
        XCTAssertEqual(ChoixCommandes.choisir(e), .pistes)
        var h = HorlogeBoitier()
        h.observer(positionAMs: e.positionAMs, recuA: 100, heureMurale: 1_796_494_125.3)
        // Relevé vieux de 0,5 s : dans la tolérance de 2 s, on le tient pour frais (erreur bornée, corrigée au prochain changement).
        XCTAssertEqual(e.position(maintenantBoitierMs: h.maintenantBoitierMs(local: 100)!)!, 7252, accuracy: 2)
    }

    func testSansVersionCEstUneErreur() {
        XCTAssertThrowsError(try decoder(#"{"lecture":true}"#))
        XCTAssertThrowsError(try decoder("pas du json"))
    }

    func testPositionExtrapoleeEnLecture() throws {
        let e = try decoder(exemple)
        XCTAssertEqual(e.position(maintenantBoitierMs: 5_000_000), 120_000)
        XCTAssertEqual(e.position(maintenantBoitierMs: 5_030_000), 150_000)
        XCTAssertEqual(e.position(maintenantBoitierMs: 4_000_000), 120_000, "une horloge en retard ne fait pas reculer")
    }

    func testPositionFigeeEnPause() throws {
        var e = try decoder(exemple)
        e.lecture = false
        XCTAssertEqual(e.position(maintenantBoitierMs: 9_000_000, retardAudioMs: 400), 120_000)
    }

    func testPositionTientCompteDuRetardAudioEtDeLaVitesse() throws {
        var e = try decoder(exemple)
        XCTAssertEqual(e.position(maintenantBoitierMs: 5_010_000, retardAudioMs: 450), 129_550)
        e.vitesse = 1.5
        XCTAssertEqual(e.position(maintenantBoitierMs: 5_010_000), 135_000)
    }

    func testPositionBorneeParLaDureeEtParZero() throws {
        var e = try decoder(exemple)
        XCTAssertEqual(e.position(maintenantBoitierMs: 99_000_000), 3_600_000)
        e.positionMs = 100
        XCTAssertEqual(e.position(maintenantBoitierMs: 5_000_000, retardAudioMs: 900), 0)
        e.positionMs = nil
        XCTAssertNil(e.position(maintenantBoitierMs: 5_000_000))
    }
}

final class HorlogeBoitierTests: XCTestCase {
    func testHorlogeDepuisLeDemarrageDuBoitier() {
        var h = HorlogeBoitier()
        XCTAssertNil(h.maintenantBoitierMs(local: 10))
        // Première réponse : position relevée il y a longtemps (40 s), on ne peut pas le savoir.
        h.observer(positionAMs: 60_000, recuA: 1100, heureMurale: 1.7e9)
        XCTAssertEqual(h.ecart, 1040)
        // Une réponse d'attente longue arrive juste après un changement : position fraîche.
        h.observer(positionAMs: 105_000, recuA: 1105.05, heureMurale: 1.7e9)
        XCTAssertEqual(h.ecart!, 1000.05, accuracy: 1e-6)
        // Une réponse plus vieille ensuite ne dégrade pas l'estimation.
        h.observer(positionAMs: 105_000, recuA: 1130, heureMurale: 1.7e9)
        XCTAssertEqual(h.ecart!, 1000.05, accuracy: 1e-6)
        XCTAssertEqual(h.maintenantBoitierMs(local: 1200)!, 199_950, accuracy: 1)
    }

    func testHeureMuraleSupposeeJusteADeuxSecondesPres() {
        var h = HorlogeBoitier()
        let mur = 1_800_000_000.0
        // Position relevée il y a 5 minutes (heure murale), reçue maintenant : sans la borne on la croirait fraîche.
        h.observer(positionAMs: Int64((mur - 300) * 1000), recuA: 500, heureMurale: mur)
        let maintenant = h.maintenantBoitierMs(local: 500)!
        XCTAssertEqual(maintenant / 1000, mur - 2, accuracy: 0.001)
        // Puis une position fraîche : l'estimation se cale dessus (boîtier en retard de 0,4 s sur l'iPhone).
        h.observer(positionAMs: Int64((mur + 10 - 0.4) * 1000), recuA: 510, heureMurale: mur + 10)
        XCTAssertEqual(h.maintenantBoitierMs(local: 510)! / 1000, mur + 10 - 0.4, accuracy: 0.001)
    }

    func testPositionAZeroIgnoree() {
        var h = HorlogeBoitier()
        h.observer(positionAMs: 0, recuA: 5, heureMurale: 1.7e9)
        XCTAssertNil(h.ecart)
    }
}

final class ChoixCommandesTests: XCTestCase {
    private func etat(duree: Int?, suivant: Bool, precedent: Bool = false, deplacer: Bool, titre: String? = "Titre") -> EtatMedia {
        EtatMedia(version: 1, lecture: true, titre: titre, dureeMs: duree, peut: .init(suivant: suivant, precedent: precedent, deplacer: deplacer))
    }

    func testSansServiceOuSansTitreAucunBouton() {
        XCTAssertEqual(ChoixCommandes.choisir(nil), .aucun)
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: 3_600_000, suivant: true, deplacer: true, titre: nil)), .aucun)
    }

    func testPodcastOuVideoLongueDonneLesSauts() {
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: 3_600_000, suivant: true, deplacer: true)), .sauts)
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: nil, suivant: true, deplacer: true)), .sauts, "durée inconnue : traité comme long")
    }

    func testMorceauCourtDonneLesPistes() {
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: 200_000, suivant: true, deplacer: true)), .pistes)
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: 200_000, suivant: false, deplacer: true)), .sauts, "pas de piste suivante : sauts")
    }

    func testSelonCeQueLeBoitierAutorise() {
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: 3_600_000, suivant: true, deplacer: false)), .pistes)
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: nil, suivant: false, deplacer: false)), .aucun)
    }

    func testPreferenceForcee() {
        let long = etat(duree: 3_600_000, suivant: true, deplacer: true)
        XCTAssertEqual(ChoixCommandes.choisir(long, preference: .pistes), .pistes)
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: 200_000, suivant: true, deplacer: true), preference: .sauts), .sauts)
        XCTAssertEqual(ChoixCommandes.choisir(etat(duree: 200_000, suivant: true, deplacer: false), preference: .sauts), .pistes, "préférence impossible : repli")
    }

    func testCheminsDesCommandes() {
        XCTAssertEqual(CommandeBoitier.lecture.chemin, "/commande/lecture")
        XCTAssertEqual(CommandeBoitier.avancer(secondes: 10).chemin, "/commande/avancer?s=10")
        XCTAssertEqual(CommandeBoitier.reculer(secondes: 0).chemin, "/commande/reculer?s=1")
        XCTAssertEqual(CommandeBoitier.aller(ms: 95_000).chemin, "/commande/aller?ms=95000")
    }
}

final class LienCockpitTests: XCTestCase {
    func testLiensAcceptes() {
        XCTAssertNotNil(LienCockpit.valider("https://www.youtube.com/watch?v=abc"))
        XCTAssertNotNil(LienCockpit.valider("https://youtu.be/abc?t=12"))
        XCTAssertNotNil(LienCockpit.valider("https://music.youtube.com/watch?v=abc"))
        XCTAssertEqual(LienCockpit.valider(" http://m.youtube.com/watch?v=abc ")?.scheme, "https")
    }

    func testLiensRefuses() {
        XCTAssertNil(LienCockpit.valider("https://exemple.fr/video"))
        XCTAssertNil(LienCockpit.valider("https://youtube.com.exemple.fr/watch"))
        XCTAssertNil(LienCockpit.valider("javascript:alert(1)"))
        XCTAssertNil(LienCockpit.valider("youtube"))
    }

    func testExtractionDansUnTextePartage() {
        XCTAssertEqual(LienCockpit.extraire(de: "Regarde ça : https://youtu.be/abc merci")?.host, "youtu.be")
        XCTAssertNil(LienCockpit.extraire(de: "rien ici https://exemple.fr"))
    }
}

final class ServiceMediaTests: XCTestCase {
    private func attendre(_ delai: TimeInterval = 3, _ condition: @escaping () -> Bool) -> Bool {
        let fin = Date().addingTimeInterval(delai)
        while Date() < fin { if condition() { return true }; Thread.sleep(forTimeInterval: 0.02) }
        return condition()
    }

    private final class Recu: @unchecked Sendable {
        private let v = NSLock(); private var liste: [ServiceMedia.Instantane?] = []
        func ajouter(_ i: ServiceMedia.Instantane?) { v.lock(); liste.append(i); v.unlock() }
        var tout: [ServiceMedia.Instantane?] { v.lock(); defer { v.unlock() }; return liste }
    }

    func testLectureDeLEtatPuisAttenteLongue() throws {
        let faux = try FauxServiceMedia(etat: exemple, version: 7)
        defer { faux.arreter() }
        let service = ServiceMedia(port: faux.port)
        let recu = Recu()
        service.surChangement = { recu.ajouter($0) }
        service.suivre(hote: "127.0.0.1")
        XCTAssertTrue(attendre { recu.tout.count == 1 })
        XCTAssertEqual(recu.tout.first??.etat.titre, "Le podcast du jour")
        // Le deuxième appel est retenu par le serveur (depuis=7) ; un changement le libère.
        XCTAssertTrue(attendre { faux.recus.contains("GET /etat?depuis=7") })
        faux.publier(exemple.replacingOccurrences(of: "\"version\":7", with: "\"version\":8").replacingOccurrences(of: "\"lecture\":true", with: "\"lecture\":false"), version: 8)
        XCTAssertTrue(attendre { recu.tout.count == 2 })
        XCTAssertEqual(recu.tout.last??.etat.lecture, false)
        service.suivre(hote: nil)
    }

    func testCodeDAssociation() throws {
        let faux = try FauxServiceMedia(etat: exemple, version: 7)
        faux.codeExige = "ABCDE-FGH23"
        defer { faux.arreter(); Boitier.code = nil }
        let port = faux.port
        let fin = expectation(description: "réponses")
        Task {
            Boitier.code = nil
            let sans = await ServiceMedia.commander(.pause, hote: "127.0.0.1", port: port)
            XCTAssertEqual(sans, .refuse("iPhone non associé"))
            let etat = try? await ServiceMedia.lireEtat(hote: "127.0.0.1", port: port)
            XCTAssertNil(etat)
            Boitier.code = "ABCDE-FGH23"
            let avec = await ServiceMedia.commander(.pause, hote: "127.0.0.1", port: port)
            XCTAssertEqual(avec, .ok)
            let lu = try? await ServiceMedia.lireEtat(hote: "127.0.0.1", port: port)
            XCTAssertEqual(lu?.version, 7)
            fin.fulfill()
        }
        wait(for: [fin], timeout: 10)
    }

    func testAttenteLongueSansChangementNePublieRien() throws {
        let faux = try FauxServiceMedia(etat: exemple, version: 7)
        faux.attenteMax = 0.3
        defer { faux.arreter() }
        let service = ServiceMedia(port: faux.port)
        let recu = Recu()
        service.surChangement = { recu.ajouter($0) }
        service.suivre(hote: "127.0.0.1")
        XCTAssertTrue(attendre { faux.recus.filter { $0 == "GET /etat?depuis=7" }.count >= 2 })
        XCTAssertEqual(recu.tout.count, 1, "même version : pas de nouvelle publication")
        service.suivre(hote: nil)
    }

    func testRepliSilencieuxSiLeServiceEstAbsent() throws {
        // Port fermé : le boîtier n'est pas encore à jour.
        let faux = try FauxServiceMedia(etat: exemple)
        let port = faux.port
        faux.arreter()
        Thread.sleep(forTimeInterval: 0.2)
        let service = ServiceMedia(port: port)
        service.pauseApresEchec = 0.1
        let recu = Recu()
        service.surChangement = { recu.ajouter($0) }
        service.suivre(hote: "127.0.0.1")
        XCTAssertTrue(attendre { !recu.tout.isEmpty })
        Thread.sleep(forTimeInterval: 0.5)
        XCTAssertEqual(recu.tout.count, 1, "une seule annonce d'absence, pas une par essai")
        XCTAssertNil(recu.tout[0])
        let e = expectation(description: "commande")
        Task {
            let r = await service.commander(.pause)
            XCTAssertEqual(r, .injoignable)
            let p = await service.pochette()
            XCTAssertNil(p)
            e.fulfill()
        }
        wait(for: [e], timeout: 8)
        service.suivre(hote: nil)
    }

    func testLeServiceRevientApresUneAbsence() throws {
        let faux = try FauxServiceMedia(etat: exemple, version: 7)
        let port = faux.port
        faux.arreter()
        Thread.sleep(forTimeInterval: 0.2)
        let service = ServiceMedia(port: port)
        service.pauseApresEchec = 0.1
        service.pauseMaximale = 0.2
        let recu = Recu()
        service.surChangement = { recu.ajouter($0) }
        service.suivre(hote: "127.0.0.1")
        XCTAssertTrue(attendre { recu.tout.count == 1 })
        // Le boîtier est mis à jour : même port (on ne peut pas le reprendre à coup sûr, d'où l'essai conditionnel).
        guard let retour = try? FauxSurPort.creer(etat: exemple, port: port) else { throw XCTSkip("port repris par un autre processus") }
        defer { retour.arreter() }
        XCTAssertTrue(attendre(5) { recu.tout.count >= 2 })
        XCTAssertEqual(recu.tout.last??.etat.version, 7)
        service.suivre(hote: nil)
    }

    func testCommandesAccepteesEtRefusees() throws {
        let faux = try FauxServiceMedia(etat: exemple)
        defer { faux.arreter() }
        faux.refus["/commande/suivant"] = (409, "pas de piste suivante")
        let e = expectation(description: "commandes")
        let port = faux.port
        Task {
            let a = await ServiceMedia.commander(.avancer(secondes: 10), hote: "127.0.0.1", port: port)
            XCTAssertEqual(a, .ok)
            let b = await ServiceMedia.commander(.suivant, hote: "127.0.0.1", port: port)
            XCTAssertEqual(b, .refuse("pas de piste suivante"))
            let c = await ServiceMedia.commander(.aller(ms: 61_000), hote: "127.0.0.1", port: port)
            XCTAssertEqual(c, .ok)
            e.fulfill()
        }
        wait(for: [e], timeout: 8)
        XCTAssertEqual(faux.recus, ["POST /commande/avancer?s=10", "POST /commande/suivant", "POST /commande/aller?ms=61000"])
    }

    func testOuvrirUnLien() throws {
        let faux = try FauxServiceMedia(etat: exemple)
        defer { faux.arreter() }
        let e = expectation(description: "ouvrir")
        let port = faux.port
        Task {
            let r = await ServiceMedia.ouvrir(URL(string: "https://youtu.be/abc")!, hote: "127.0.0.1", port: port)
            XCTAssertEqual(r, .ok)
            e.fulfill()
        }
        wait(for: [e], timeout: 8)
        XCTAssertEqual(faux.recus, ["POST /ouvrir"])
        let corps = try JSONSerialization.jsonObject(with: Data(faux.corps[0].utf8)) as? [String: String]
        XCTAssertEqual(corps, ["url": "https://youtu.be/abc"])
    }

    func testOuvrirRefuse() throws {
        let faux = try FauxServiceMedia(etat: exemple)
        defer { faux.arreter() }
        faux.refus["/ouvrir"] = (422, "lien non pris en charge")
        let e = expectation(description: "ouvrir")
        let port = faux.port
        Task {
            let r = await ServiceMedia.ouvrir(URL(string: "https://youtu.be/abc")!, hote: "127.0.0.1", port: port)
            XCTAssertEqual(r, .refuse("lien non pris en charge"))
            e.fulfill()
        }
        wait(for: [e], timeout: 8)
    }

    func testPochette() throws {
        let faux = try FauxServiceMedia(etat: exemple)
        defer { faux.arreter() }
        let service = ServiceMedia(port: faux.port)
        service.suivre(hote: "127.0.0.1")
        let e = expectation(description: "pochette")
        Task {
            let rien = await service.pochette()
            XCTAssertNil(rien, "404 : pas de pochette")
            faux.pochette = Data([0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3])
            let image = await service.pochette()
            XCTAssertEqual(image?.count, 7)
            e.fulfill()
        }
        wait(for: [e], timeout: 8)
        service.suivre(hote: nil)
    }

    func testPremierJoignableSauteLesAbsents() throws {
        let faux = try FauxServiceMedia(etat: exemple, version: 7)
        defer { faux.arreter() }
        let e = expectation(description: "recherche")
        let port = faux.port
        Task {
            let r = await ServiceMedia.premierJoignable(["127.0.0.2", "127.0.0.1"], port: port, delai: 1)
            XCTAssertEqual(r?.hote, "127.0.0.1")
            XCTAssertEqual(r?.etat.version, 7)
            let rien = await ServiceMedia.premierJoignable([], port: port)
            XCTAssertNil(rien)
            e.fulfill()
        }
        wait(for: [e], timeout: 10)
    }
}

/// Variante sur un port imposé (retour du service après une absence).
enum FauxSurPort {
    static func creer(etat: String, port: Int) throws -> FauxServiceMedia { try FauxServiceMedia(etat: etat, version: 7, port: port) }
}

import XCTest
@testable import EnceinteCore

final class DecoupeurTramesTests: XCTestCase {
    private func donnees(_ octets: Int, depart: UInt8 = 0) -> Data {
        Data((0..<octets).map { UInt8(truncatingIfNeeded: Int(depart) + $0) })
    }

    func testMessageStandardDonne960Trames() {
        let d = DecoupeurTrames()
        var recu: [Int] = []
        d.pousser(Data(count: 3840)) { _, n in recu.append(n) }
        XCTAssertEqual(recu, [960])
        XCTAssertEqual(d.messagesAtypiques, 0)
        XCTAssertTrue(d.reste.isEmpty)
    }

    func testValeursPetitBoutisteEntrelacees() {
        let d = DecoupeurTrames()
        // G = 0x0102 = 258, D = 0xFFFE = -2 (petit-boutiste)
        var vus: [Int16] = []
        d.pousser(Data([0x02, 0x01, 0xFE, 0xFF])) { p, n in vus = Array(UnsafeBufferPointer(start: p, count: n * 2)) }
        XCTAssertEqual(vus, [258, -2])
    }

    func testDecoupageIrregulierGardeLeResteEtNePerdRien() {
        let d = DecoupeurTrames()
        let total = donnees(3840 * 2)
        var sortie: [Int16] = []
        var position = 0
        for taille in [3, 1, 5, 3839, 1, 3831] {
            d.pousser(total.subdata(in: position..<(position + taille))) { p, n in
                sortie += UnsafeBufferPointer(start: p, count: n * 2)
            }
            position += taille
        }
        XCTAssertEqual(position, total.count)
        XCTAssertTrue(d.reste.isEmpty)
        XCTAssertEqual(d.tramesSorties, 1920)
        let attendu: [Int16] = total.withUnsafeBytes { Array($0.bindMemory(to: Int16.self)) }
        XCTAssertEqual(sortie, attendu)
        XCTAssertEqual(d.messagesAtypiques, 6)
    }

    func testMessageTropCourtNeProduitRien() {
        let d = DecoupeurTrames()
        var appels = 0
        d.pousser(donnees(2)) { _, _ in appels += 1 }
        XCTAssertEqual(appels, 0)
        XCTAssertEqual(d.reste.count, 2)
        d.reinitialiser()
        XCTAssertTrue(d.reste.isEmpty)
    }
}

final class PlanReconnexionTests: XCTestCase {
    let a = PointAcces(hote: "100.100.100.100")
    let b = PointAcces(hote: "192.168.43.1")

    func testDelaiCroissantUnSeulHote() {
        var p = PlanReconnexion(hotes: [a])
        let delais = (0..<7).map { _ in p.echec()!.delai }
        XCTAssertEqual(delais, [1, 2, 4, 8, 10, 10, 10])
        XCTAssertEqual(p.hoteCourant, a)
    }

    func testBasculeEntreHotesEtDelaiParTour() {
        var p = PlanReconnexion(hotes: [a, b])
        XCTAssertEqual(p.hoteCourant, a)
        let suite = (0..<6).map { _ in p.echec()! }
        XCTAssertEqual(suite.map(\.hote), [b, a, b, a, b, a])
        XCTAssertEqual(suite.map(\.delai), [1, 1, 2, 2, 4, 4])
    }

    func testSuccesRemetLeCompteurAZeroEtGardeLHote() {
        var p = PlanReconnexion(hotes: [a, b])
        _ = p.echec(); _ = p.echec(); _ = p.echec()       // -> b, délai 2
        XCTAssertEqual(p.hoteCourant, b)
        p.succes()
        XCTAssertEqual(p.echecsConsecutifs, 0)
        XCTAssertEqual(p.hoteCourant, b)
        XCTAssertEqual(p.echec()!.delai, 1)
    }

    func testListeVideEtRemplacement() {
        var p = PlanReconnexion(hotes: [])
        XCTAssertNil(p.echec())
        XCTAssertNil(p.hoteCourant)
        p = PlanReconnexion(hotes: [a, b])
        _ = p.echec()                                      // courant = b
        p.remplacerHotes([b, a])
        XCTAssertEqual(p.hoteCourant, b)                   // garde l'hôte courant
        p.remplacerHotes([a])
        XCTAssertEqual(p.hoteCourant, a)
        p.reinitialiser()
        XCTAssertEqual(p.index, 0)
    }

    func testSurveillanceFlux() {
        var s = SurveillanceFlux(seuil: 3, maintenant: 100)
        XCTAssertFalse(s.estFige(102.9))
        XCTAssertTrue(s.estFige(103))
        s.activite(103)
        XCTAssertFalse(s.estFige(105))
    }
}

final class PointAccesTests: XCTestCase {
    func testAnalyse() {
        XCTAssertEqual(PointAcces.analyser(" 100.100.100.100 "), PointAcces(hote: "100.100.100.100", port: 8888))
        XCTAssertEqual(PointAcces.analyser("boitier.local:9000"), PointAcces(hote: "boitier.local", port: 9000))
        XCTAssertEqual(PointAcces.analyser("ws://10.0.0.2:8888/audio"), PointAcces(hote: "10.0.0.2", port: 8888))
        XCTAssertEqual(PointAcces.analyser("[fd7a::1]:1234"), PointAcces(hote: "fd7a::1", port: 1234))
        XCTAssertEqual(PointAcces.analyser("fd7a::1"), PointAcces(hote: "fd7a::1", port: 8888))
        XCTAssertNil(PointAcces.analyser(""))
        XCTAssertNil(PointAcces.analyser("a b"))
        XCTAssertNil(PointAcces.analyser("hote:0"))
        XCTAssertNil(PointAcces.analyser("hote:99999"))
        XCTAssertNil(PointAcces.analyser(":8888"))
    }

    func testURLEtDescription() {
        XCTAssertEqual(PointAcces(hote: "100.100.100.100").url(chemin: "/audio")?.absoluteString, "ws://100.100.100.100:8888/audio")
        XCTAssertEqual(PointAcces(hote: "fd7a::1").url(chemin: "/audio")?.absoluteString, "ws://[fd7a::1]:8888/audio")
        XCTAssertEqual(PointAcces(hote: "h", port: 81).description, "h:81")
        XCTAssertEqual(PointAcces(hote: "h").description, "h")
    }

    func testReponseHTTP() {
        XCTAssertTrue(CommandeMedia.reponseOK(Data("HTTP/1.1 200 OK\r\n\r\n".utf8)))
        XCTAssertTrue(CommandeMedia.reponseOK(Data("HTTP/1.0 204 No Content\r\n".utf8)))
        XCTAssertFalse(CommandeMedia.reponseOK(Data("HTTP/1.1 404 Not Found\r\n".utf8)))
        XCTAssertFalse(CommandeMedia.reponseOK(Data("bonjour".utf8)))
        XCTAssertFalse(CommandeMedia.reponseOK(nil))
    }
}

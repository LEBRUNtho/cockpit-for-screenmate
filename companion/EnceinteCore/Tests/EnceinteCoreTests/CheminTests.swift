import XCTest
@testable import EnceinteCore

final class CheminTests: XCTestCase {
    func testClassementDesAdresses() {
        XCTAssertEqual(Chemin.de(hote: "192.168.49.14"), .direct)
        XCTAssertEqual(Chemin.de(hote: "10.0.0.5"), .direct)
        XCTAssertEqual(Chemin.de(hote: "172.20.1.1"), .direct)
        XCTAssertEqual(Chemin.de(hote: "boitier.local"), .direct)
        XCTAssertEqual(Chemin.de(hote: "100.100.100.100"), .tailscale)
        XCTAssertEqual(Chemin.de(hote: "100.64.1.1"), .tailscale)      // plage réservée par Tailscale sur l'iPhone
        XCTAssertEqual(Chemin.de(hote: "boitier.tail0000.ts.net"), .tailscale)
        XCTAssertEqual(Chemin.de(hote: "100.128.0.1"), .autre)         // hors 100.64/10
        XCTAssertEqual(Chemin.de(hote: "exemple.fr"), .autre)
    }

    func testAnalyseIPv4() {
        XCTAssertEqual(AdresseIPv4("192.168.49.14")?.description, "192.168.49.14")
        XCTAssertNil(AdresseIPv4("192.168.49"))
        XCTAssertNil(AdresseIPv4("192.168.49.256"))
        XCTAssertNil(AdresseIPv4("a.b.c.d"))
        XCTAssertNil(AdresseIPv4("1..2.3"))
    }

    func testSousReseau() {
        let r = SousReseau(adresse: AdresseIPv4(192, 168, 49, 149), bits: 24)
        XCTAssertTrue(r.contientVoisin(AdresseIPv4(192, 168, 49, 14)))
        XCTAssertFalse(r.contientVoisin(AdresseIPv4(192, 168, 49, 149)), "nous-mêmes")
        XCTAssertFalse(r.contientVoisin(AdresseIPv4(192, 168, 49, 255)), "diffusion")
        XCTAssertFalse(r.contientVoisin(AdresseIPv4(192, 168, 49, 0)), "adresse du réseau")
        XCTAssertFalse(r.contientVoisin(AdresseIPv4(192, 168, 0, 14)), "autre réseau")
        XCTAssertEqual(r.taille, 254)
        let v = r.voisinsPossibles()
        XCTAssertEqual(v.count, 253)
        XCTAssertEqual(v.first, AdresseIPv4(192, 168, 49, 1))
        XCTAssertEqual(v[1], AdresseIPv4(192, 168, 49, 254))
        XCTAssertEqual(Set(v).count, 253)
        XCTAssertTrue(SousReseau(adresse: AdresseIPv4(10, 0, 0, 5), bits: 16).voisinsPossibles().isEmpty, "trop grand")
    }

    func testCandidatsOrdonnesFiltresEtSansDoublon() {
        let r = SousReseau(adresse: AdresseIPv4(192, 168, 49, 149), bits: 24)
        let c = CandidatsDirects.ordonner(sousReseau: r, passerelle: "192.168.49.14",
                                          bonjour: ["192.168.49.14", "192.168.49.32"],
                                          memoire: "192.168.43.1", balayage: ["192.168.49.32", "192.168.49.77"])
        XCTAssertEqual(c.map(\.adresse.description), ["192.168.49.14", "192.168.49.32", "192.168.49.77"])
        XCTAssertEqual(c.map(\.source), [.passerelle, .bonjour, .balayage])
    }

    func testAdresseMemoriseeDUnAncienReseauEcartee() {
        let r = SousReseau(adresse: AdresseIPv4(192, 168, 12, 7), bits: 24)
        XCTAssertTrue(CandidatsDirects.ordonner(sousReseau: r, passerelle: nil, bonjour: [], memoire: "192.168.49.14").isEmpty)
        XCTAssertEqual(CandidatsDirects.ordonner(sousReseau: r, passerelle: nil, bonjour: [], memoire: "192.168.12.14").first?.source, .memoire)
    }

    func testSansWifiAucunCandidat() {
        XCTAssertTrue(CandidatsDirects.ordonner(sousReseau: nil, passerelle: "192.168.49.14", bonjour: [], memoire: nil).isEmpty)
    }
}

final class LatenceAutoTests: XCTestCase {
    func testDepartSelonLeChemin() {
        XCTAssertEqual(LatenceAuto(profil: .pour(.direct), maintenant: 0).cibleMs, 200)
        XCTAssertEqual(LatenceAuto(profil: .pour(.tailscale), maintenant: 0).cibleMs, 1000)
        XCTAssertEqual(LatenceAuto(profil: .pour(.autre), maintenant: 0).cibleMs, 1000)
    }

    func testCibleAppriseBorneeParLeProfil() {
        XCTAssertEqual(LatenceAuto(profil: .direct, apprise: 320, maintenant: 0).cibleMs, 320)
        XCTAssertEqual(LatenceAuto(profil: .direct, apprise: 50, maintenant: 0).cibleMs, 200)
        XCTAssertEqual(LatenceAuto(profil: .direct, apprise: 5000, maintenant: 0).cibleMs, 600)
    }

    func testUnTrouMonteDUnCran() {
        var l = LatenceAuto(profil: .direct, maintenant: 0)
        XCTAssertTrue(l.trou(10))
        XCTAssertEqual(l.cibleMs, 260)
        XCTAssertEqual(l.episodes, 1)
    }

    func testTrousRapprochesComptentUneFois() {
        var l = LatenceAuto(profil: .direct, maintenant: 0)
        l.trou(10)
        XCTAssertFalse(l.trou(11))
        XCTAssertFalse(l.trou(14))     // toujours moins de 4 s après le précédent
        XCTAssertEqual(l.cibleMs, 260)
        XCTAssertTrue(l.trou(30))
        XCTAssertEqual(l.cibleMs, 320)
    }

    func testPlafond() {
        var l = LatenceAuto(profil: .direct, maintenant: 0)
        for i in 1...20 { l.trou(Double(i) * 10) }
        XCTAssertEqual(l.cibleMs, 600)
        XCTAssertFalse(l.trou(1000), "au plafond : plus de changement")
    }

    func testRedescenteLenteApresLeCalme() {
        var l = LatenceAuto(profil: .direct, maintenant: 0)
        l.trou(10); l.trou(30)                      // 320 ms
        XCTAssertFalse(l.tic(200), "pas encore 240 s de calme")
        XCTAssertTrue(l.tic(271))
        XCTAssertEqual(l.cibleMs, 300)
        XCTAssertFalse(l.tic(300), "un seul pas par période de calme")
        XCTAssertTrue(l.tic(511))
        XCTAssertEqual(l.cibleMs, 280)
    }

    func testNeDescendJamaisSousLaBase() {
        var l = LatenceAuto(profil: .direct, maintenant: 0)
        XCTAssertFalse(l.tic(10_000))
        l.trou(10_010)
        var t = 10_010.0
        for _ in 0..<10 { t += 241; l.tic(t) }
        XCTAssertEqual(l.cibleMs, 200)
    }

    func testUnTrouRepousseLaRedescente() {
        var l = LatenceAuto(profil: .direct, maintenant: 0)
        l.trou(10)
        l.trou(200)                                  // 320 ms, calme remis à zéro
        XCTAssertFalse(l.tic(260))
        XCTAssertTrue(l.tic(441))
    }
}

final class DetecteurSilenceTests: XCTestCase {
    func testSilencePuisSon() {
        var d = DetecteurSilence(maintenant: 0)
        let muet = [Int16](repeating: 0, count: 1920)
        muet.withUnsafeBufferPointer { d.observer($0.baseAddress!, trames: 960, maintenant: 5) }
        XCTAssertEqual(d.dureeSilence(5), 5)
        var son = muet
        son[160] = 900
        son.withUnsafeBufferPointer { d.observer($0.baseAddress!, trames: 960, maintenant: 6) }
        XCTAssertEqual(d.dureeSilence(6.5), 0.5)
    }

    func testBruitDeFondInfimeResteDuSilence() {
        var d = DetecteurSilence(maintenant: 0)
        let souffle = (0..<1920).map { Int16($0 % 2 == 0 ? 3 : -3) }
        souffle.withUnsafeBufferPointer { d.observer($0.baseAddress!, trames: 960, maintenant: 9) }
        XCTAssertEqual(d.dureeSilence(9), 9)
    }
}

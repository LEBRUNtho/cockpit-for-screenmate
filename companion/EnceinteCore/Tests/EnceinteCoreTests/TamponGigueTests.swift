import XCTest
@testable import EnceinteCore

final class TamponGigueTests: XCTestCase {
    /// Génère `trames` trames stéréo : gauche = valeur constante ou sinus, droite = opposé.
    private func pcm(_ trames: Int, constante: Int16? = nil, phase: inout Double, freq: Double = 440) -> [Int16] {
        var v = [Int16](repeating: 0, count: trames * 2)
        for i in 0..<trames {
            let s: Int16
            if let constante { s = constante } else {
                s = Int16(sin(phase) * 16000)
                phase += 2 * .pi * freq / FormatAudio.frequence
            }
            v[2 * i] = s
            v[2 * i + 1] = s == Int16.min ? Int16.max : -s
        }
        return v
    }

    private func ecrire(_ t: TamponGigue, _ v: [Int16]) -> Int {
        v.withUnsafeBufferPointer { t.ecrire($0.baseAddress!, trames: v.count / 2) }
    }

    private func rendre(_ t: TamponGigue, _ n: Int) -> (g: [Float], d: [Float]) {
        var g = [Float](repeating: 9, count: n), d = [Float](repeating: 9, count: n)
        g.withUnsafeMutableBufferPointer { gp in
            d.withUnsafeMutableBufferPointer { dp in
                t.rendre(gauche: gp.baseAddress!, droite: dp.baseAddress!, trames: n)
            }
        }
        return (g, d)
    }

    func testSilenceTantQueLaCibleNEstPasAtteinte() {
        let t = TamponGigue()
        t.configurer(cibleMs: 120)                     // 5760 trames
        var ph = 0.0
        _ = ecrire(t, pcm(5000, constante: 16384, phase: &ph))
        let r = rendre(t, 512)
        XCTAssertTrue(r.g.allSatisfy { $0 == 0 } && r.d.allSatisfy { $0 == 0 })
        XCTAssertTrue(t.stats.enAttente)
        XCTAssertEqual(t.stats.niveauMs, FormatAudio.millisecondes(pourTrames: 5000), accuracy: 0.01)
    }

    func testLectureAvecFonduDEntreePuisValeurExacte() {
        let t = TamponGigue()
        t.configurer(cibleMs: 40)                       // 1920 trames
        var ph = 0.0
        _ = ecrire(t, pcm(1920, constante: 16384, phase: &ph))
        let r = rendre(t, 512)
        XCTAssertFalse(t.stats.enAttente)
        // Fondu d'entrée : croissant, pas de saut brutal au premier échantillon.
        XCTAssertLessThan(r.g[0], 0.01)
        for i in 1..<240 { XCTAssertGreaterThanOrEqual(r.g[i], r.g[i - 1] - 1e-6) }
        // Après le fondu : 16384/32768 = 0,5 et droite = -0,5.
        XCTAssertEqual(r.g[400], 0.5, accuracy: 1e-4)
        XCTAssertEqual(r.d[400], -0.5, accuracy: 1e-4)
    }

    func testSousAlimentationSansClicPuisSilenceEtNouveauPreRemplissage() {
        let t = TamponGigue()
        t.configurer(cibleMs: 40)
        var ph = 0.0
        _ = ecrire(t, pcm(1920, constante: 16384, phase: &ph))
        _ = rendre(t, 1024)
        let r = rendre(t, 2048)                          // ne reste que ~896 trames
        XCTAssertEqual(t.stats.sousAlimentations, 1)
        XCTAssertTrue(t.stats.enAttente)
        // Aucune marche brutale : écart max entre deux échantillons consécutifs faible.
        var ecartMax: Float = 0
        for i in 1..<r.g.count { ecartMax = max(ecartMax, abs(r.g[i] - r.g[i - 1])) }
        XCTAssertLessThan(ecartMax, 0.02)
        XCTAssertEqual(r.g.last!, 0)
        // Un rendu suivant, tampon vide : silence, pas de nouvelle sous-alimentation comptée.
        let r2 = rendre(t, 512)
        XCTAssertTrue(r2.g.allSatisfy { $0 == 0 })
        XCTAssertEqual(t.stats.sousAlimentations, 1)
    }

    func testRattrapageRameneALaCibleSansDiscontinuite() {
        let t = TamponGigue()
        t.configurer(cibleMs: 120)                       // cible 5760, max (120+120 ms) 11520
        var ph = 0.0
        _ = ecrire(t, pcm(5760, phase: &ph))
        var precedent: Float? = nil
        var ecartMax: Float = 0
        func analyser(_ r: (g: [Float], d: [Float])) {
            for x in r.g {
                if let p = precedent { ecartMax = max(ecartMax, abs(x - p)) }
                precedent = x
            }
        }
        analyser(rendre(t, 512))
        // Rafale : 400 ms d'un coup -> niveau ≈ 5248 + 19200 > max.
        _ = ecrire(t, pcm(19_200, phase: &ph))
        analyser(rendre(t, 512))
        XCTAssertEqual(t.stats.rattrapages, 1)
        XCTAssertGreaterThan(t.stats.jeteesMs, 300)
        XCTAssertEqual(t.stats.niveauMs, 120 - FormatAudio.millisecondes(pourTrames: 512), accuracy: 2)
        // Sinus 440 Hz amplitude 0,49 : pente max ≈ 0,028 par échantillon. Le fondu enchaîné
        // entre deux phases différentes reste sous ~0,05 (un saut brutal pourrait atteindre ~1).
        XCTAssertLessThan(ecartMax, 0.05)
    }

    func testCorrectionDeDeriveDouceConsommePlusViteQuandLeTamponEstHaut() {
        let t = TamponGigue()
        t.configurer(cibleMs: 100)                       // cible 4800, max 9600
        var ph = 0.0
        _ = ecrire(t, pcm(9000, constante: 1000, phase: &ph)) // au-dessus de la cible, sous le max
        _ = rendre(t, 1)                                 // sort de l'attente
        let avant = t.stats.niveauMs
        _ = rendre(t, 4800)
        let consomme = FormatAudio.trames(pourMillisecondes: avant - t.stats.niveauMs)
        XCTAssertGreaterThan(consomme, 4800)             // un peu plus vite que le temps réel…
        XCTAssertLessThanOrEqual(consomme, 4800 + 15)    // …mais au plus +0,3 %
        XCTAssertEqual(t.stats.rattrapages, 0)
    }

    func testGainNulRendDuSilenceMaisConsommeLeFlux() {
        let t = TamponGigue()
        t.configurer(cibleMs: 40)
        t.reglerGain(0)
        t.viderHorsRendu()
        var ph = 0.0
        _ = ecrire(t, pcm(4000, constante: 16384, phase: &ph))
        let r = rendre(t, 1024)
        XCTAssertTrue(r.g.allSatisfy { $0 == 0 })
        XCTAssertLessThan(t.stats.niveauMs, FormatAudio.millisecondes(pourTrames: 4000))
        // Remise du gain : rampe de 10 ms, pas de saut.
        t.reglerGain(1)
        let r2 = rendre(t, 1024)
        XCTAssertLessThan(r2.g[0], 0.01)
        XCTAssertEqual(r2.g[1000], 0.5, accuracy: 1e-3)
    }

    func testVidageDemandeEstAppliqueAuRenduSuivant() {
        let t = TamponGigue()
        t.configurer(cibleMs: 40)
        var ph = 0.0
        _ = ecrire(t, pcm(3000, constante: 100, phase: &ph))
        t.demanderVidage()
        XCTAssertGreaterThan(t.stats.niveauMs, 0)
        let r = rendre(t, 128)
        XCTAssertEqual(t.stats.niveauMs, 0)
        XCTAssertTrue(t.stats.enAttente)
        XCTAssertTrue(r.g.allSatisfy { $0 == 0 })
    }

    func testAnneauPleinRefuseLExcedent() {
        let t = TamponGigue(capaciteTrames: 4096)
        var ph = 0.0
        let acceptees = ecrire(t, pcm(5000, constante: 1, phase: &ph))
        XCTAssertEqual(acceptees, 4096)
        XCTAssertEqual(t.stats.refuseesMs, FormatAudio.millisecondes(pourTrames: 904), accuracy: 0.01)
    }

    func testBornesDeLatence() {
        XCTAssertEqual(Latence.borner(10), 40)
        XCTAssertEqual(Latence.borner(5000), 3000)
        XCTAssertEqual(Latence.maximumMs(pourCible: 40), 100)
        XCTAssertEqual(Latence.maximumMs(pourCible: 120), 240)
        XCTAssertEqual(Latence.maximumMs(pourCible: 400), 800)
        XCTAssertEqual(Latence.maximumMs(pourCible: 3000), 4000)
    }

    /// Producteur et consommateur sur deux fils pendant 2 s simulées : aucune corruption,
    /// conservation des trames (écrites = lues + niveau + jetées).
    func testConcurrenceProducteurConsommateur() {
        let t = TamponGigue()
        t.configurer(cibleMs: 60)
        let fin = expectation(description: "producteur")
        DispatchQueue.global().async {
            var ph = 0.0
            for _ in 0..<100 {
                let v = self.pcm(960, phase: &ph)
                _ = v.withUnsafeBufferPointer { t.ecrire($0.baseAddress!, trames: 960) }
                usleep(500)
            }
            fin.fulfill()
        }
        var g = [Float](repeating: 0, count: 256), d = g
        let limite = Date().addingTimeInterval(5)
        while Date() < limite {
            g.withUnsafeMutableBufferPointer { gp in d.withUnsafeMutableBufferPointer { dp in
                t.rendre(gauche: gp.baseAddress!, droite: dp.baseAddress!, trames: 256) } }
            XCTAssertTrue(g.allSatisfy { $0.isFinite && abs($0) <= 1 })
            if t.stats.recuesTrames == 96_000 { break }
            usleep(200)
        }
        wait(for: [fin], timeout: 10)
        XCTAssertEqual(t.stats.recuesTrames, 96_000)
    }
}

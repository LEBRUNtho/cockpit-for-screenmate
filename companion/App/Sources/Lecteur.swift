import AVFoundation
import CallKit
import Combine
import EnceinteCore
import UIKit

/// Chef d'orchestre : session audio, moteur, réseau, choix du chemin (direct ou Tailscale), latence
/// automatique, commandes média du boîtier, interruptions, changements de sortie, boutons du volant.
/// Un seul exemplaire, partagé par l'interface, les App Intents et les commandes distantes.
@MainActor
final class Lecteur: ObservableObject {
    static let partage = Lecteur()

    enum Etat: Equatable {
        case arrete
        case lecture
        case pause          // boîtier mis en pause, moteur qui rend du silence (appli gardée en vie)
        case interrompu     // appel, Siri, autre appli audio
    }

    // Délais de sécurité (batterie, données) : on ne garde pas l'iPhone éveillé indéfiniment.
    static let pauseMax: TimeInterval = 10 * 60          // pause plus longue -> arrêt complet
    static let attenteVoitureMax: TimeInterval = 5 * 60  // démarré sans la voiture : on l'attend 5 min
    static let voiturePerdueMax: TimeInterval = 45       // la voiture s'est déconnectée : arrêt après 45 s
    static let sansReseauMax: TimeInterval = 10 * 60     // boîtier injoignable -> arrêt
    static let silenceMax: TimeInterval = 3 * 60         // par Tailscale, rien ne joue -> arrêt
    static let rechercheDirecte: TimeInterval = 6        // tant qu'on n'est pas en direct, on le cherche

    @Published private(set) var etat: Etat = .arrete
    @Published private(set) var etatReseau: EtatClient = .arrete
    @Published private(set) var chemin: Chemin?
    @Published private(set) var sourceDirecte: CandidatsDirects.Source?
    @Published private(set) var cibleMs: Int = Latence.parDefautMs
    @Published private(set) var stats: StatsTampon = .zero
    @Published private(set) var sortie: String = "—"
    @Published private(set) var nomSortie: String = "—"
    @Published private(set) var sortieVoiture = false
    @Published private(set) var voiturePerdue = false
    @Published private(set) var message: String? {
        didSet { if let message, message != oldValue { Journal.partage.noter("message : \(message)") } }
    }
    @Published private(set) var reconnexions = 0
    /// Ce que joue le boîtier (nil : service média absent, on retombe sur « Son de Cockpit »).
    @Published private(set) var media: EtatMedia?
    @Published private(set) var pochette: UIImage?
    @Published private(set) var boutons: BoutonsSysteme = .aucun
    @Published private(set) var minuteur: Minuteur?
    /// Boîtier joignable quand l'appli est à l'arrêt (vérifié à l'ouverture) : nil = pas encore su.
    @Published private(set) var presence: Presence = .inconnue

    enum Presence: Equatable { case inconnue, absent, present(Chemin) }

    let reglages = Reglages.partage
    let decouverte: DecouverteBoitier
    let tampon = TamponGigue()
    private let decoupeur = DecoupeurTrames()     // utilisé uniquement sur client.file
    private let silence = SuiviSilence()
    private let client: ClientFlux
    private let moteur: MoteurAudio
    private let commandes = CommandesDistantes()
    private var metadonnees = Metadonnees.parDefaut
    private var abonnements = Set<AnyCancellable>()
    private var minuterie: Timer?
    private var debutPause: Date?
    private var debutHorsVoiture: Date?
    private var debutSansReseau: Date?
    private var aEuLaVoiture = false
    private var boitierPauseParNous = false
    /// « Lecture » demandée au boîtier alors qu'il n'était pas encore joignable (il démarre après l'iPhone) :
    /// envoyée dès son premier état reçu, s'il n'est pas déjà en lecture. Périmée au bout de 3 min.
    private var relanceEnAttente: Date?
    /// Envoi du journal au boîtier (veille) : au plus toutes les 5 min, un seul à la fois.
    /// Vrai si la pause vient d'une interruption non reprise : le moteur est arrêté et la session
    /// appartient à une autre appli, il ne faut surtout pas la relancer de nous-mêmes.
    private var pauseSansMoteur = false

    private var latence: LatenceAuto?
    private var trousVus: UInt64 = 0
    private var connecteDepuis: TimeInterval = 0
    private var sources: [String: CandidatsDirects.Source] = [:]
    private var directsEssayes: [String] = []
    private var derniereRecherche: TimeInterval = 0
    private var sondeEnCours = false

    let service = ServiceMedia()
    private var horloge = HorlogeBoitier()
    private var empreintePochette: String?
    private var dernierePublication: TimeInterval = 0
    private var dernierTitre: String?
    /// Nouveau titre dont la pochette se télécharge : on attend (2 s au plus) avant de l'annoncer à la voiture,
    /// la Tesla ne relisant l'image qu'au changement de titre.
    private var pochetteEnAttente = false
    private var tacheFond: UIBackgroundTaskIdentifier = .invalid
    private var reessaisMoteur = 0
    /// Appels téléphoniques en cours : distingue un vrai appel d'une interruption fantôme
    /// (la Tesla ouvre le Bluetooth mains libres au démarrage et ne rend jamais la main, panne du 14/12/2026).
    private let appels = CXCallObserver()
    private var essaisReprise = 0
    /// Boîtier en pause alors que le flux est ouvert : moteur en veille, sinon iOS (et la Tesla) affichent
    /// « en lecture » à cause du silence rendu en continu.
    private var moteurEnVeille = false
    /// Veille réservée aux pauses demandées par nous (Tesla, iPhone) : une pause vue au boîtier (démarrage,
    /// écran de Cockpit) garde le moteur en marche, sinon iOS endort l'appli et elle rate la reprise (15/12/2026).
    private var pauseVoulue = false
    /// Démarrage automatique (Raccourcis, appli en arrière-plan) : la voiture renvoie « pause » dans les secondes
    /// qui suivent, pour remettre son dernier état. Cette première pause est ignorée, sinon le son ne passe
    /// qu'après un appui sur lecture (constaté à chaque démarrage du 17 au 19/12/2026).
    private var demarreAutoA: TimeInterval?
    private var pauseDeDemarrageVue = false

    private init() {
        Journal.partage.noter("lancement de l'appli (\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?"))")
        client = ClientFlux()
        moteur = MoteurAudio(tampon: tampon)
        decouverte = DecouverteBoitier(reglages: reglages)
        tampon.reglerGain(0)

        let tampon = self.tampon, decoupeur = self.decoupeur, silence = self.silence
        client.surDonnees = { donnees in
            decoupeur.pousser(donnees) { p, n in
                silence.observer(p, trames: n)
                tampon.ecrire(p, trames: n)
            }
        }
        client.surEtat = { [weak self] e in
            if case .connecte = e { decoupeur.reinitialiser() }
            DispatchQueue.main.async { self?.reseauChange(e) }
        }

        if Demo.active { appliquerDemo(); return }

        service.surChangement = { [weak self] inst in
            DispatchQueue.main.async { self?.mediaChange(inst) }
        }
        commandes.installer(CommandesDistantes.Actions(
            lecture: { [weak self] in self?.lectureDistante() ?? false },
            pause: { [weak self] in
                guard let self else { return false }
                return self.pauseDeDemarrage("pause") || self.pauseDistante()
            },
            bascule: { [weak self] in
                guard let self else { return false }
                if self.boitierEnLecture || (self.etat == .lecture && self.media == nil), self.pauseDeDemarrage("bascule") { return true }
                return self.basculeDistante()
            },
            arret: { [weak self] in self?.arreter(); return true },
            sauter: { [weak self] s in self?.sauter(secondes: s) ?? false },
            suivant: { [weak self] in self?.pisteSuivante() ?? false },
            precedent: { [weak self] in self?.pistePrecedente() ?? false },
            aller: { [weak self] s in self?.aller(secondes: s) ?? false }))
        installerLatence()
        observerSysteme()
        observerReglages()
        majSortie()
    }

    private var maintenant: TimeInterval { ProcessInfo.processInfo.systemUptime }

    // MARK: - Actions publiques

    /// Démarre (ou reprend). Bouton, intent « Démarrer », bouton lecture du volant.
    /// `relancerBoitier` : envoie aussi « lecture » au boîtier (reprend la vidéo en pause).
    @discardableResult
    func demarrer(relancerBoitier: Bool = true) -> Bool {
        if Demo.active { etat = .lecture; return true }
        Journal.partage.noter("Démarrer demandé (état \(etat), relancer la vidéo : \(relancerBoitier ? "oui" : "non"), sortie \(MoteurAudio.sortieActuelle().description), appli \(UIApplication.shared.applicationState == .active ? "au premier plan" : "en arrière-plan"))")
        switch etat {
        case .lecture:
            relancerEnLecture(relancerBoitier: relancerBoitier)
            return true
        case .pause:
            return reprendre()
        case .arrete, .interrompu:
            do {
                try moteur.demarrer()
            } catch {
                message = String(localized: "Impossible d'activer l'audio : \(error.localizedDescription)")
                return false
            }
            tampon.demanderVidage()
            decouverte.demarrerEcoute()
            aEuLaVoiture = false
            boitierPauseParNous = false
            demarreAutoA = UIApplication.shared.applicationState == .active ? nil : maintenant
            pauseDeDemarrageVue = false
            majSortie()
            lancerClient()
            if relancerBoitier {
                envoyer(.demarrer)     // comme le client du fabricant
                // Boîtier pas encore là (démarrage de la voiture) : la commande serait perdue, on la garde.
                if media == nil { relanceEnAttente = Date() }
            }
            passer(a: .lecture)
            demarrerMinuterie()
            return true
        }
    }

    /// « Démarrer » alors qu'on se croit déjà en lecture. Ce n'est pas forcément vrai : après une pause envoyée
    /// par la voiture (conducteur sorti), le moteur est en veille et iOS a endormi l'appli ; au retour,
    /// l'automatisation ne réveillait rien et la Tesla lançait Apple Music à la place (panne du 21/12/2026).
    private func relancerEnLecture(relancerBoitier: Bool) {
        let dormait = moteurEnVeille
        moteurEnVeille = false
        pauseVoulue = false
        if dormait || !moteur.tourne {
            Journal.partage.noter("Démarrer : moteur \(dormait ? "en veille" : "arrêté"), réveil")
            tampon.demanderVidage()
            do {
                try moteur.demarrer()
            } catch {
                Journal.partage.noter("Démarrer : réveil refusé (\(error.localizedDescription)), nouveaux essais")
                assurerMoteur("Démarrer demandé")
            }
            client.reconnecterMaintenant()
        }
        demarreAutoA = UIApplication.shared.applicationState == .active ? nil : maintenant
        pauseDeDemarrageVue = false
        majSortie()
        if relancerBoitier, media?.lecture != true {
            envoyer(.demarrer)
            // L'état connu du boîtier date peut-être d'avant le sommeil : on redemande au premier état reçu.
            relanceEnAttente = Date()
        }
        publierLectureEnCours()
    }

    /// Première pause venue de l'extérieur dans les 20 s d'un démarrage automatique : on répond « fait » sans rien
    /// couper. Une seconde pause (un vrai appui) passe normalement.
    private func pauseDeDemarrage(_ quoi: String) -> Bool {
        guard let d = demarreAutoA, maintenant - d < 20, !pauseDeDemarrageVue, etat == .lecture else { return false }
        pauseDeDemarrageVue = true
        Journal.partage.noter("\(quoi) reçue \(String(format: "%.1f", maintenant - d)) s après le démarrage automatique : ignorée (la voiture remet son dernier état)")
        publierLectureEnCours()
        return true
    }

    /// Pause : le boîtier est mis en pause (/media/stop), le réseau est coupé (économie de
    /// données), le moteur continue de rendre du silence pour que l'appli reste réveillée et
    /// réponde au bouton lecture du volant. Au-delà de 10 min : arrêt complet.
    func mettreEnPause() {
        if Demo.active { etat = .pause; return }
        relanceEnAttente = nil   // pause voulue : pas de relance différée
        guard etat == .lecture else { return }
        envoyer(.arreter)
        client.arreter()
        tampon.demanderVidage()
        passer(a: .pause)
    }

    func basculer() {
        if etat == .lecture { mettreEnPause() } else { demarrer() }
    }

    /// Arrêt complet : /media/stop, réseau fermé, moteur arrêté, session rendue aux autres applis.
    func arreter() {
        if Demo.active { etat = .arrete; return }
        relanceEnAttente = nil   // pause voulue : pas de relance différée
        guard etat != .arrete else { return }
        if etat == .lecture, !boitierPauseParNous { envoyer(.arreter) }
        client.arreter()
        moteur.arreter()
        decouverte.arreterEcoute()
        tampon.viderHorsRendu()
        minuterie?.invalidate(); minuterie = nil
        chemin = nil
        voiturePerdue = false
        minuteur = nil
        service.suivre(hote: nil)
        passer(a: .arrete)
    }

    /// Point d'extension : titre / pochette fournis un jour par le boîtier.
    func mettreAJour(metadonnees m: Metadonnees) {
        metadonnees = m
        publierLectureEnCours()
    }

    /// Phrase d'état pour Siri / Raccourcis.
    var resume: String {
        switch etat {
        case .arrete: return String(localized: "Arrêté.")
        case .pause: return String(localized: "En pause.")
        case .interrompu: return String(localized: "En pause pendant l'appel.")
        case .lecture:
            guard case .connecte = etatReseau, let chemin else { return String(localized: "Recherche du boîtier.") }
            let par = chemin == .direct ? String(localized: "en liaison directe") : (chemin == .tailscale ? String(localized: "par Tailscale") : String(localized: "par Internet"))
            return sortieVoiture ? String(localized: "Le son de Cockpit sort sur \(nomSortie), \(par).") : String(localized: "Connecté \(par), en attente de la voiture.")
        }
    }

    // MARK: - Réseau et chemin

    /// (Re)lance le client : adresses directes trouvées d'abord, adresses de secours ensuite.
    private func lancerClient(enTete: String? = nil) {
        var candidats = decouverte.candidats()
        if let enTete, let i = candidats.firstIndex(where: { $0.adresse.description == enTete }) {
            candidats.insert(candidats.remove(at: i), at: 0)
        }
        sources = Dictionary(candidats.map { ($0.adresse.description, $0.source) }, uniquingKeysWith: { a, _ in a })
        directsEssayes = candidats.map(\.adresse.description)
        let directs = candidats.map { PointAcces(hote: $0.adresse.description) }
        client.demarrer(hotes: directs + reglages.pointsSecours.filter { !directs.contains($0) })
        derniereRecherche = maintenant
    }

    private func reseauChange(_ e: EtatClient) {
        if e != etatReseau { Journal.partage.noter("réseau : \(Self.decrire(e))") }
        if case .connecte = etatReseau, e != etatReseau { reconnexions += 1 }
        etatReseau = e
        if case .connecte(let h) = e {
            debutSansReseau = nil
            chemin = Chemin.de(hote: h.hote)
            sourceDirecte = sources[h.hote]
            if chemin == .direct { reglages.dernierDirect = h.hote }
            connecteDepuis = maintenant
            trousVus = tampon.stats.sousAlimentations
            silence.reinitialiser()
            installerLatence()
            service.suivre(hote: h.hote)
        } else {
            chemin = nil
            sourceDirecte = nil
            if etat == .lecture, debutSansReseau == nil { debutSansReseau = Date() }
        }
    }

    /// Tant que le son n'arrive pas en direct, on cherche le Wi-Fi du boîtier (CarPlay connecté après coup,
    /// autorisation « réseau local » accordée entre-temps…) et on bascule dessus dès qu'il répond.
    private func chercherLeDirect() {
        guard etat == .lecture, chemin != .direct || !estConnecte, !sondeEnCours,
              maintenant - derniereRecherche >= Self.rechercheDirecte else { return }
        derniereRecherche = maintenant
        let candidats = decouverte.candidats().map(\.adresse.description)
        guard !candidats.isEmpty else {
            // Aucun indice : en voiture, sur un petit réseau, un tour complet des adresses (une fois par réseau).
            if sortieVoiture {
                decouverte.balayerSiUtile { [weak self] trouve in
                    guard let self, trouve, self.etat == .lecture else { return }
                    self.derniereRecherche = 0
                }
            }
            return
        }
        if !estConnecte {
            // Pas encore de son du tout : si de nouvelles adresses sont apparues, on repart avec elles.
            if candidats != directsEssayes { lancerClient() }
            return
        }
        sondeEnCours = true
        SondeTCP.essayer(candidats.prefix(4).map { PointAcces(hote: $0) }, delai: 1.5, file: client.file) { [weak self] ok in
            DispatchQueue.main.async {
                guard let self else { return }
                self.sondeEnCours = false
                guard let premier = ok.first, self.etat == .lecture, self.chemin != .direct else { return }
                self.tampon.demanderVidage()
                self.lancerClient(enTete: premier.hote)
            }
        }
    }

    private var estConnecte: Bool { if case .connecte = etatReseau { return true } else { return false } }

    // MARK: - Latence

    private func installerLatence() {
        if reglages.latenceAuto {
            let c = chemin ?? .tailscale
            let l = LatenceAuto(profil: .pour(c), apprise: reglages.cibleApprise(c), maintenant: maintenant)
            latence = l
            appliquerCible(l.cibleMs)
        } else {
            latence = nil
            appliquerCible(reglages.latenceMs)
        }
    }

    private func appliquerCible(_ ms: Int) {
        let avant = cibleMs
        cibleMs = ms
        tampon.configurer(cibleMs: ms)
        if avant != ms, media != nil { publierLectureEnCours() }
    }

    private func suivreLatence(_ s: StatsTampon) {
        guard var l = latence, etat == .lecture, estConnecte, let chemin else { return }
        var change = false
        if s.sousAlimentations > trousVus {
            trousVus = s.sousAlimentations
            // Les 2 premières secondes d'une connexion ne comptent pas (remplissage initial).
            if maintenant - connecteDepuis > 2 { change = l.trou(maintenant) }
        }
        if l.tic(maintenant) { change = true }
        latence = l
        if change {
            appliquerCible(l.cibleMs)
            reglages.retenirCible(l.cibleMs, chemin)
        }
    }

    // MARK: - Interne

    @discardableResult
    private func reprendre() -> Bool {
        do { try moteur.demarrer() } catch {
            message = String(localized: "Impossible de reprendre l'audio : \(error.localizedDescription)")
            return false
        }
        tampon.demanderVidage()
        decouverte.demarrerEcoute()
        lancerClient()
        envoyer(.demarrer)
        boitierPauseParNous = false
        passer(a: .lecture)
        demarrerMinuterie()
        return true
    }

    private var moteurDoitTourner: Bool { (etat == .lecture && !moteurEnVeille) || (etat == .pause && !pauseSansMoteur) }

    private func passer(a nouvel: Etat) {
        if nouvel != .pause { pauseSansMoteur = false }
        if nouvel != .lecture { moteurEnVeille = false; pauseVoulue = false }
        if nouvel != etat { Journal.partage.noter("état : \(etat) → \(nouvel)") }
        etat = nouvel
        debutPause = nouvel == .pause ? Date() : nil
        if nouvel != .lecture { debutSansReseau = nil }
        if nouvel == .lecture { message = nil }
        majGain()
        publierLectureEnCours()
        rafraichirStats(tampon.stats)
    }

    private func majGain() {
        let audible = etat == .lecture && (sortieVoiture || reglages.jouerHorsBluetooth)
        tampon.reglerGain(audible ? 1 : 0)
    }

    /// Hôtes pour /media/* : celui qui est connecté d'abord, puis les directs, puis le secours.
    private func hotesCommande() -> [PointAcces] {
        var liste = directsEssayes.map { PointAcces(hote: $0) } + reglages.pointsSecours
        if case .connecte(let h) = etatReseau {
            liste.removeAll { $0 == h }
            liste.insert(h, at: 0)
        }
        return liste
    }

    private func envoyer(_ c: CommandeMedia) {
        CommandeMedia.envoyer(c, hotes: hotesCommande())
    }

    private func majSortie() {
        let s = MoteurAudio.sortieActuelle()
        let avait = sortieVoiture
        if s.description != sortie { Journal.partage.noter("sortie audio : \(s.description)") }
        sortie = s.description
        nomSortie = s.nom
        sortieVoiture = s.voiture
        let accepte = s.voiture || reglages.jouerHorsBluetooth
        if accepte {
            debutHorsVoiture = nil
            voiturePerdue = false
            if s.voiture { aEuLaVoiture = true }
            // La voiture est revenue avant le délai : on relance ce qu'on avait mis en pause.
            if etat == .lecture, boitierPauseParNous { boitierPauseParNous = false; envoyer(.demarrer) }
        } else {
            if debutHorsVoiture == nil { debutHorsVoiture = Date() }
            // La Tesla vient de se déconnecter en pleine lecture : le boîtier est mis en pause tout de suite
            // (on ne rate rien), l'arrêt complet suit si elle ne revient pas.
            if etat == .lecture, avait, aEuLaVoiture, !boitierPauseParNous {
                boitierPauseParNous = true
                voiturePerdue = true
                envoyer(.arreter)
            }
        }
        majGain()
    }

    private func demarrerMinuterie() {
        guard minuterie == nil else { return }
        let t = Timer(timeInterval: 0.5, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.tic() }
        }
        RunLoop.main.add(t, forMode: .common)
        minuterie = t
    }

    private func tic() {
        let date = Date()
        if etat == .pause, let d = debutPause, date.timeIntervalSince(d) > Self.pauseMax {
            arreter(); return
        }
        if etat == .lecture || etat == .pause, let d = debutHorsVoiture {
            let limite = aEuLaVoiture ? Self.voiturePerdueMax : Self.attenteVoitureMax
            if date.timeIntervalSince(d) > limite {
                arreter()
                message = aEuLaVoiture ? String(localized: "Arrêt automatique : la voiture s'est déconnectée.")
                                       : String(localized: "Arrêt automatique : pas de voiture connectée en Bluetooth.")
                return
            }
        }
        if etat == .lecture, let d = debutSansReseau, date.timeIntervalSince(d) > Self.sansReseauMax {
            arreter()
            message = String(localized: "Arrêt automatique : boîtier injoignable depuis \(Int(Self.sansReseauMax / 60)) min.")
            return
        }
        if etat == .lecture, estConnecte, chemin != .direct, reglages.economieDonnees,
           silence.duree() > Self.silenceMax {
            arreter()
            message = String(localized: "Arrêt automatique : rien ne jouait sur le boîtier (économie de données mobiles).")
            return
        }
        // Le moteur a pu s'arrêter tout seul (changement de configuration manqué) : on le relance.
        if moteurDoitTourner, !moteur.tourne { assurerMoteur("relevé périodique") }
        let s = tampon.stats
        suivreLatence(s)
        chercherLeDirect()
        suivreMinuteur(date)
        // La position affichée par iOS est extrapolée par lui : on la recale de temps en temps.
        if etat == .lecture, media?.lecture == true, maintenant - dernierePublication > 20 { publierLectureEnCours() }
        rafraichirStats(s)
    }

    private func rafraichirStats(_ s: StatsTampon) {
        guard UIApplication.shared.applicationState == .active else { return }
        if s != stats { stats = s }
    }

    // MARK: - Moteur gardé en marche

    /// Relance le moteur arrêté. Un moteur arrêté en arrière-plan = appli endormie par iOS = plus aucune
    /// reconnexion jusqu'à ce qu'on rouvre l'appli (panne du 14/12/2026). D'où : session réactivée si la
    /// simple relance échoue, et quelques secondes de vie demandées à iOS pour réessayer.
    private func assurerMoteur(_ raison: String) {
        guard moteurDoitTourner, !moteur.tourne else { finTacheFond(); return }
        do {
            try moteur.relancerMoteur()
            Journal.partage.noter("moteur relancé (\(raison))")
        } catch {
            Journal.partage.noter("moteur : relance refusée (\(raison)) : \(error.localizedDescription)")
            do {
                try moteur.demarrer()
                Journal.partage.noter("moteur relancé après réactivation de la session")
            } catch {
                Journal.partage.noter("moteur : session refusée : \(error.localizedDescription)")
            }
        }
        if moteur.tourne { reessaisMoteur = 0; finTacheFond(); return }
        debutTacheFond()
        reessaisMoteur += 1
        guard reessaisMoteur <= 25 else {
            Journal.partage.noter("moteur : abandon après 25 essais, l'appli risque d'être endormie par iOS")
            reessaisMoteur = 0; finTacheFond(); return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in self?.assurerMoteur("nouvel essai") }
    }

    private func debutTacheFond() {
        guard tacheFond == .invalid else { return }
        tacheFond = UIApplication.shared.beginBackgroundTask(withName: "relance du son") { [weak self] in
            MainActor.assumeIsolated {
                Journal.partage.noter("iOS reprend le temps accordé : l'appli va être endormie")
                self?.finTacheFond()
            }
        }
    }

    private func finTacheFond() {
        guard tacheFond != .invalid else { return }
        UIApplication.shared.endBackgroundTask(tacheFond)
        tacheFond = .invalid
    }

    static func decrire(_ e: EtatClient) -> String {
        switch e {
        case .arrete: return "arrêté"
        case .connexion(let h): return "connexion à \(h)"
        case .connecte(let h): return "connecté à \(h)"
        case .attente(let h, let d, let r): return "échec (\(r)), essai de \(h) dans \(Int(d)) s"
        }
    }

    // MARK: - Notifications système

    private func observerReglages() {
        reglages.$latenceMs.dropFirst().sink { [weak self] _ in
            DispatchQueue.main.async { self?.installerLatence() }
        }.store(in: &abonnements)
        reglages.$latenceAuto.dropFirst().sink { [weak self] _ in
            DispatchQueue.main.async { self?.installerLatence() }
        }.store(in: &abonnements)
        reglages.$hotes.dropFirst().sink { [weak self] _ in
            DispatchQueue.main.async {
                guard let self, self.etat == .lecture, !self.estConnecte else { return }
                self.lancerClient()
            }
        }.store(in: &abonnements)
        reglages.$boutons.dropFirst().sink { [weak self] _ in
            DispatchQueue.main.async { self?.majBoutons(); self?.publierLectureEnCours() }
        }.store(in: &abonnements)
        reglages.$jouerHorsBluetooth.dropFirst().sink { [weak self] _ in
            DispatchQueue.main.async { self?.majSortie() }
        }.store(in: &abonnements)
    }

    private func observerSysteme() {
        let nc = NotificationCenter.default
        let session = AVAudioSession.sharedInstance()

        nc.addObserver(forName: AVAudioSession.interruptionNotification, object: session, queue: .main) { [weak self] n in
            let info = n.userInfo ?? [:]
            MainActor.assumeIsolated { self?.interruption(info) }
        }
        nc.addObserver(forName: AVAudioSession.routeChangeNotification, object: session, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.majSortie() }
        }
        nc.addObserver(forName: AVAudioSession.mediaServicesWereResetNotification, object: session, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.servicesReinitialises() }
        }
        nc.addObserver(forName: .AVAudioEngineConfigurationChange, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                Journal.partage.noter("changement de configuration audio (moteur \(self.moteur.tourne ? "en marche" : "arrêté"))")
                guard self.moteurDoitTourner else { return }
                self.assurerMoteur("changement de configuration")
                self.majSortie()
            }
        }
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                Journal.partage.noter("appli en arrière-plan (état \(self.etat), réseau \(Self.decrire(self.etatReseau)), moteur \(self.moteur.tourne ? "en marche" : "arrêté"))")
                if self.moteurDoitTourner, !self.moteur.tourne { self.assurerMoteur("passage en arrière-plan") }
            }
        }
        nc.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                Journal.partage.noter("appli au premier plan (état \(self.etat), réseau \(Self.decrire(self.etatReseau)), moteur \(self.moteur.tourne ? "en marche" : "arrêté"))")
                self.majSortie()
                self.rafraichirStats(self.tampon.stats)
                if self.etat == .lecture { self.client.reconnecterMaintenant() }
            }
        }
    }

    private func interruption(_ info: [AnyHashable: Any]) {
        guard let brut = info[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: brut) else { return }
        Journal.partage.noter("interruption audio : \(type == .began ? "début" : "fin") (état \(etat))")
        switch type {
        case .began:
            guard etat == .lecture else { return }
            // Comme un Stop côté boîtier : la vidéo s'arrête, on ne rate rien pendant l'appel.
            if !boitierPauseParNous { envoyer(.arreter) }
            client.arreter()
            tampon.demanderVidage()
            passer(a: .interrompu)
            if appelEnCours {
                Journal.partage.noter("interruption : appel téléphonique en cours, on attend la fin")
            } else {
                Journal.partage.noter("interruption sans appel : reprise automatique tentée")
                essaisReprise = 0
                debutTacheFond()
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in self?.tenterReprise() }
            }
        case .ended:
            guard etat == .interrompu else { return }
            let options = (info[AVAudioSessionInterruptionOptionKey] as? UInt).map(AVAudioSession.InterruptionOptions.init) ?? []
            if options.contains(.shouldResume), reprendre() {
                return
            }
            // Pas d'autorisation de reprendre (ex. l'autre appli joue encore) : pause légère,
            // le bouton lecture du volant relancera.
            pauseSansMoteur = true
            passer(a: .pause)
        @unknown default:
            break
        }
    }

    private var appelEnCours: Bool { appels.calls.contains { !$0.hasEnded } }

    /// Reprise après une interruption qui n'est pas un appel : iOS n'envoie souvent jamais la « fin ».
    /// On réessaie toutes les 2 s tant qu'iOS nous laisse du temps (environ 30 s).
    private func tenterReprise() {
        guard etat == .interrompu else { finTacheFond(); return }
        if appelEnCours {
            Journal.partage.noter("reprise automatique suspendue : un appel a commencé")
            finTacheFond(); return
        }
        essaisReprise += 1
        // Voiture partie (sortie = haut-parleur) : on se remet prêt, sans relancer la vidéo pour personne.
        if demarrer(relancerBoitier: MoteurAudio.sortieActuelle().voiture || reglages.jouerHorsBluetooth) {
            message = nil
            Journal.partage.noter("reprise automatique réussie (essai \(essaisReprise))")
            finTacheFond(); return
        }
        Journal.partage.noter("reprise automatique refusée (essai \(essaisReprise)) : \(message ?? "?")")
        message = nil
        guard essaisReprise < 14 else {
            Journal.partage.noter("reprise automatique abandonnée")
            finTacheFond(); return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2) { [weak self] in self?.tenterReprise() }
    }

    private func servicesReinitialises() {
        Journal.partage.noter("services audio réinitialisés par iOS")
        let etaitActif = moteurDoitTourner
        let etaitEnLecture = etat == .lecture
        client.arreter()
        moteur.reconstruire()
        etat = .arrete
        if etaitActif {
            if etaitEnLecture { demarrer() } else if (try? moteur.demarrer()) != nil { passer(a: .pause) }
        }
    }

    // MARK: - Ce que joue le boîtier (service média, port 8889)

    private func mediaChange(_ inst: ServiceMedia.Instantane?) {
        guard etat != .arrete || inst == nil else { return }
        guard let inst else {
            if media != nil || pochette != nil { media = nil; pochette = nil; empreintePochette = nil }
            pochetteEnAttente = false
            horloge.reinitialiser()
            majBoutons()
            publierLectureEnCours()
            return
        }
        horloge.observer(positionAMs: inst.etat.positionAMs, recuA: inst.recuA, heureMurale: inst.heureMurale)
        let avant = media
        media = inst.etat
        if let t = relanceEnAttente {
            relanceEnAttente = nil
            if Date().timeIntervalSince(t) < 180, etat == .lecture, !inst.etat.lecture {
                Journal.partage.noter("boîtier enfin joignable : relance de la vidéo demandée au démarrage")
                envoyer(.demarrer)
            }
        }
        if inst.etat.pochette != empreintePochette {
            empreintePochette = inst.etat.pochette
            pochette = nil
            pochetteEnAttente = false
            if let empreinte = inst.etat.pochette {
                pochetteEnAttente = true
                Task { [weak self] in
                    let d = await self?.service.pochette()
                    guard let self, self.empreintePochette == empreinte else { return }
                    if let d, let image = UIImage(data: d) { self.pochette = image } else {
                        Journal.partage.noter("pochette non reçue du boîtier")
                    }
                    self.pochetteEnAttente = false
                    self.publierLectureEnCours()
                }
                DispatchQueue.main.asyncAfter(deadline: .now() + 2) { [weak self] in
                    guard let self, self.pochetteEnAttente, self.empreintePochette == empreinte else { return }
                    Journal.partage.noter("pochette trop lente : titre annoncé sans elle")
                    self.pochetteEnAttente = false
                    self.publierLectureEnCours()
                }
            }
        }
        if let titre = inst.etat.titre, titre != dernierTitre {
            dernierTitre = titre
            Historique.partage.noterLecture(titre: titre, artiste: inst.etat.artiste)
            if case .finDeVideo(let arme)? = minuteur, let arme, arme != titre { finDuMinuteur(); return }
        }
        if case .finDeVideo(nil)? = minuteur, let t = inst.etat.titre { minuteur = .finDeVideo(titre: t) }
        majBoutons()
        if avant?.lecture != inst.etat.lecture { majVeille() }
        publierLectureEnCours()
        if avant?.titre != inst.etat.titre || avant?.lecture != inst.etat.lecture { Tuiles.rafraichir() }
    }

    /// Moteur en veille quand le boîtier est en pause depuis 1,5 s ; réveillé dès qu'il rejoue (ou qu'on le demande).
    private func majVeille() {
        guard etat == .lecture else { return }
        let boitierEnPause = media.map { !$0.lecture } ?? false
        if !boitierEnPause { pauseVoulue = false }
        if boitierEnPause && pauseVoulue {
            guard !moteurEnVeille else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                guard let self, self.etat == .lecture, !self.moteurEnVeille, self.pauseVoulue, self.media?.lecture == false else { return }
                self.moteurEnVeille = true
                self.moteur.mettreEnVeille()
                Journal.partage.noter("boîtier en pause : moteur en veille")
            }
        } else if !boitierEnPause, moteurEnVeille {
            moteurEnVeille = false
            Journal.partage.noter("boîtier en lecture : réveil du moteur")
            tampon.demanderVidage()
            assurerMoteur("réveil après pause du boîtier")
            client.reconnecterMaintenant()
        }
    }

    private func majBoutons() {
        let b = ChoixCommandes.choisir(media, preference: reglages.boutons)
        if b != boutons { boutons = b }
    }

    /// Retard de ce qu'on entend sur ce que joue le boîtier : notre réserve + la sortie audio (Bluetooth).
    var retardAudioMs: Double {
        guard !Demo.active else { return 0 }
        let s = AVAudioSession.sharedInstance()
        return Double(cibleMs) + (s.outputLatency + s.ioBufferDuration) * 1000
    }

    /// Position entendue maintenant et durée, en secondes (nil si le boîtier ne les donne pas).
    func positionActuelle() -> (position: Double, duree: Double?)? {
        guard let m = media else { return nil }
        let boitier = horloge.maintenantBoitierMs(local: maintenant) ?? Double(m.positionAMs)
        guard let p = m.position(maintenantBoitierMs: boitier, retardAudioMs: retardAudioMs) else { return nil }
        return (p / 1000, m.dureeMs.map { Double($0) / 1000 })
    }

    /// Le boîtier joue-t-il (à défaut de service : on suppose que oui tant que le flux est ouvert) ?
    var boitierEnLecture: Bool { etat == .lecture && (media?.lecture ?? true) }

    private func publierLectureEnCours() {
        guard !Demo.active, !pochetteEnAttente else { return }
        dernierePublication = maintenant
        var m = metadonnees
        var position: Double?, duree: Double?, vitesse = 1.0, direct = true
        if let media, media.aUnContenu {
            m = Metadonnees(titre: media.titre ?? m.titre, artiste: media.artiste ?? media.appli ?? Identite.nom,
                            pochette: pochette ?? m.pochette)
            if let p = positionActuelle() { position = p.position; duree = p.duree }
            vitesse = media.vitesse
            direct = media.dureeMs == nil
        }
        commandes.configurer(boutons: boutons, peut: media?.peut ?? .init(), deplacable: media?.peut.deplacer == true && duree != nil,
                             avecService: media != nil)
        commandes.publier(m, enLecture: boitierEnLecture, position: position, duree: duree, vitesse: vitesse, direct: direct)
    }

    // MARK: - Télécommande (écran verrouillé, volant, appli, Raccourcis)

    /// Envoie une commande au service média ; l'état affiché suit sans attendre la réponse.
    @discardableResult
    func commander(_ c: CommandeBoitier) -> Bool {
        if Demo.active { demoCommander(c); return true }
        guard media != nil else { return false }
        let jouait = media?.lecture == true
        figerPosition()
        switch c {
        case .lecture: media?.lecture = true
        case .pause: media?.lecture = false
        case .basculer: media?.lecture.toggle()
        default: break
        }
        // Veille du moteur seulement si cette pause arrête vraiment quelque chose : boîtier déjà à l'arrêt
        // (rien d'ouvert après son démarrage) = on reste réveillé pour entendre la vidéo qu'on y lancera.
        if c == .pause || c == .basculer { pauseVoulue = (jouait || moteurEnVeille) && media?.lecture == false }
        if c == .lecture { pauseVoulue = false }
        Journal.partage.noter("commande \(c) → boîtier \(media?.lecture == true ? "en lecture" : "en pause")")
        majVeille()
        publierLectureEnCours()
        Task { [weak self] in
            guard let self else { return }
            if case .refuse(let raison) = await self.service.commander(c) {
                self.message = String(localized: "Cockpit : \(raison)")
                self.commandeRefusee(c, raison)
            }
        }
        return true
    }

    /// Le boîtier n'a pas exécuté la commande : une pause refusée ne doit pas laisser le moteur en veille.
    private func commandeRefusee(_ c: CommandeBoitier, _ raison: String) {
        Journal.partage.noter("commande \(c) refusée par le boîtier : \(raison)")
        guard c == .pause || c == .basculer else { return }
        pauseVoulue = false
        guard etat == .lecture, moteurEnVeille else { return }
        moteurEnVeille = false
        tampon.demanderVidage()
        assurerMoteur("pause refusée par le boîtier")
        client.reconnecterMaintenant()
    }

    /// Avant de changer l'état affiché sans attendre le boîtier : repartir de la position actuelle
    /// (sinon la barre sauterait en arrière jusqu'à la réponse).
    private func figerPosition() {
        guard let m = media, m.positionMs != nil, let b = horloge.maintenantBoitierMs(local: maintenant),
              let p = m.position(maintenantBoitierMs: b) else { return }
        media?.positionMs = Int(p)
        media?.positionAMs = Int64(b)
    }

    /// Lecture demandée de l'extérieur : démarre l'appli si besoin, sinon relance le boîtier.
    @discardableResult
    func lectureDistante() -> Bool {
        if etat != .lecture { return demarrer() }
        if media != nil { return commander(.lecture) }
        return true
    }

    /// Pause demandée de l'extérieur : le boîtier se met en pause, le flux reste prêt (reprise immédiate).
    /// Sans service média (boîtier pas à jour) : l'ancienne pause, qui ferme le flux.
    @discardableResult
    func pauseDistante() -> Bool {
        guard etat == .lecture else { return false }
        if media != nil { return commander(.pause) }
        mettreEnPause()
        return true
    }

    @discardableResult
    func basculeDistante() -> Bool {
        if etat != .lecture { return demarrer() }
        if let m = media { return commander(m.lecture ? .pause : .lecture) }
        mettreEnPause()
        return true
    }

    @discardableResult
    func sauter(secondes: Int) -> Bool {
        guard media?.peut.deplacer == true || Demo.active else { return false }
        return commander(secondes >= 0 ? .avancer(secondes: secondes) : .reculer(secondes: -secondes))
    }

    @discardableResult func pisteSuivante() -> Bool { (media?.peut.suivant == true || Demo.active) && commander(.suivant) }
    @discardableResult func pistePrecedente() -> Bool { (media?.peut.precedent == true || Demo.active) && commander(.precedent) }

    @discardableResult
    func aller(secondes: Double) -> Bool {
        guard media?.peut.deplacer == true || Demo.active else { return false }
        // On vise ce que le boîtier doit jouer : l'oreille a `retardAudioMs` de retard, sans importance ici.
        if media?.positionMs != nil {
            media?.positionMs = Int(secondes * 1000)
            if let b = horloge.maintenantBoitierMs(local: maintenant) { media?.positionAMs = Int64(b) }
        }
        return commander(.aller(ms: Int(max(0, secondes) * 1000)))
    }

    /// Envoie un lien YouTube au boîtier (appli ouverte ou non).
    func envoyerLien(_ lien: URL) async -> ResultatCommande {
        if Demo.active { return .ok }
        let r: ResultatCommande
        if service.hote != nil, media != nil {
            r = await service.ouvrir(lien)
        } else {
            r = await ServiceMedia.ouvrirOuQuePuisse(lien, hotes: hotesConnus())
        }
        if r.reussi { Historique.partage.noterEnvoi(lien) }
        return r
    }

    /// Commande envoyée même si l'appli ne reçoit pas le son (Raccourcis, appli à l'arrêt).
    func commanderMemeArrete(_ c: CommandeBoitier) async -> ResultatCommande {
        if Demo.active { demoCommander(c); return .ok }
        if media != nil { return commander(c) ? .ok : .injoignable }
        return await ServiceMedia.commanderOuQuePuisse(c, hotes: hotesConnus())
    }

    /// État du boîtier lu à la demande (appli à l'arrêt).
    func lireEtatBoitier() async -> (chemin: Chemin, etat: EtatMedia)? {
        if let m = media, let c = chemin { return (c, m) }
        guard let (h, e) = await ServiceMedia.premierJoignable(hotesConnus()) else { return nil }
        return (Chemin.de(hote: h), e)
    }

    func hotesConnus() -> [String] {
        var liste = decouverte.candidats().map(\.adresse.description)
        for h in reglages.pointsSecours.map(\.hote) where !liste.contains(h) { liste.append(h) }
        return liste
    }

    /// À l'ouverture de l'appli, à l'arrêt : le boîtier répond-il, et par où ?
    func verifierBoitier() {
        guard etat == .arrete, !Demo.active else { return }
        Task { [weak self] in
            guard let self else { return }
            let hotes = self.hotesConnus()
            if let (h, _) = await ServiceMedia.premierJoignable(hotes, delai: 1.5) {
                self.presence = .present(Chemin.de(hote: h))
                return
            }
            // Boîtier pas encore à jour (pas de service média) : on essaie le port du son.
            SondeTCP.essayer(hotes.map { PointAcces(hote: $0) }, delai: 1.5, file: self.client.file) { ok in
                DispatchQueue.main.async {
                    self.presence = ok.first.map { .present(Chemin.de(hote: $0.hote)) } ?? .absent
                }
            }
        }
    }

    // MARK: - Minuteur d'arrêt

    enum Minuteur: Equatable {
        case jusqua(Date)
        case finDeVideo(titre: String?)
    }

    func reglerMinuteur(minutes: Int?) {
        minuteur = minutes.map { .jusqua(Date().addingTimeInterval(Double($0) * 60)) }
    }

    func reglerMinuteurFinDeVideo() {
        minuteur = .finDeVideo(titre: media?.titre)
    }

    private func suivreMinuteur(_ date: Date) {
        switch minuteur {
        case .jusqua(let fin)? where date >= fin:
            finDuMinuteur()
        case .finDeVideo?:
            if let p = positionActuelle(), let d = p.duree, d > 0, media?.lecture == true, p.position >= d - 1.0 { finDuMinuteur() }
        default:
            break
        }
    }

    private func finDuMinuteur() {
        minuteur = nil
        if media != nil { commander(.pause) }
        arreter()
        message = String(localized: "Minuteur : le son est arrêté, Cockpit est en pause.")
    }

    // MARK: - Démonstration (simulateur) : états figés, aucun son

    private func demoCommander(_ c: CommandeBoitier) {
        switch c {
        case .lecture: media?.lecture = true
        case .pause: media?.lecture = false
        case .basculer: media?.lecture.toggle()
        default: break
        }
    }

    private func appliquerDemo() {
        let direct = PointAcces(hote: "192.168.49.14"), loin = PointAcces(hote: "100.100.100.100")
        sortie = "Tesla Model Y (Bluetooth)"; nomSortie = "Tesla Model Y"; sortieVoiture = true
        switch Demo.scenario {
        case "lecture":
            etat = .lecture; etatReseau = .connecte(direct); chemin = .direct; sourceDirecte = .passerelle; cibleMs = 200
            stats = StatsTampon(niveauMs: 204, sousAlimentations: 0, rattrapages: 0, jeteesMs: 0, refuseesMs: 0,
                                recuesTrames: 9_600_000, renduesTrames: 9_590_000, enAttente: false)
        case "tailscale":
            etat = .lecture; etatReseau = .connecte(loin); chemin = .tailscale; cibleMs = 1000
            stats = StatsTampon(niveauMs: 987, sousAlimentations: 2, rattrapages: 1, jeteesMs: 340, refuseesMs: 0,
                                recuesTrames: 9_600_000, renduesTrames: 9_590_000, enAttente: false)
        case "recherche":
            etat = .lecture; etatReseau = .connexion(loin)
        case "appel":
            etat = .interrompu
        case "horsvoiture":
            etat = .lecture; etatReseau = .connecte(direct); chemin = .direct; cibleMs = 200
            sortie = String(localized: "iPhone (haut-parleur)"); nomSortie = "iPhone"; sortieVoiture = false; voiturePerdue = true
        case "lecteur", "lecteur-pause", "lecteur-musique":
            etat = .lecture; etatReseau = .connecte(direct); chemin = .direct; sourceDirecte = .passerelle; cibleMs = 200
            let musique = Demo.scenario == "lecteur-musique"
            media = EtatMedia(version: 1, lecture: Demo.scenario != "lecteur-pause",
                              titre: musique ? String(localized: "Les Quatre Saisons : L'Hiver") : String(localized: "Comment fonctionne une batterie de voiture électrique"),
                              artiste: musique ? String(localized: "Orchestre de chambre") : String(localized: "La chaîne des curieux"), appli: "YouTube",
                              dureeMs: musique ? 204_000 : 2_712_000, positionMs: musique ? 71_000 : 845_000, positionAMs: 0,
                              vitesse: 1, pochette: "demo", peut: .init(suivant: true, precedent: true, deplacer: true))
            pochette = UIImage(named: "PochetteDemo")
            boutons = ChoixCommandes.choisir(media, preference: reglages.boutons)
            if Demo.scenario == "lecteur" { minuteur = .jusqua(Date().addingTimeInterval(29 * 60 + 40)) }
        case "message":
            message = String(localized: "Arrêt automatique : la voiture s'est déconnectée.")
            sortie = String(localized: "iPhone (haut-parleur)"); nomSortie = "iPhone"; sortieVoiture = false
        default:
            break
        }
    }
}

/// Dernier instant où le flux portait un vrai son. Écrit sur la file réseau, lu sur le fil principal.
final class SuiviSilence: @unchecked Sendable {
    private let verrou = NSLock()
    private var detecteur = DetecteurSilence(maintenant: ProcessInfo.processInfo.systemUptime)

    func observer(_ p: UnsafePointer<Int16>, trames: Int) {
        let t = ProcessInfo.processInfo.systemUptime
        verrou.lock(); detecteur.observer(p, trames: trames, maintenant: t); verrou.unlock()
    }

    func reinitialiser() {
        verrou.lock(); detecteur.reinitialiser(ProcessInfo.processInfo.systemUptime); verrou.unlock()
    }

    func duree() -> TimeInterval {
        verrou.lock(); defer { verrou.unlock() }
        return detecteur.dureeSilence(ProcessInfo.processInfo.systemUptime)
    }
}

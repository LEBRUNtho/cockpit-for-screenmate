import UIKit
import UniformTypeIdentifiers
import EnceinteCore

/// « Lire sur Cockpit » dans la feuille de partage : prend le lien partagé, l'envoie au boîtier, se referme.
/// Pas de groupe d'applis (absent du profil de signature) : l'extension joint le boîtier elle-même
/// (par son Wi-Fi) et n'écrit rien dans l'historique de l'appli.
final class PartageViewController: UIViewController {
    private let carte = UIView()
    private let symbole = UIImageView()
    private let texte = UILabel()
    private let roue = UIActivityIndicatorView(style: .medium)

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        carte.backgroundColor = UIColor(red: 0.082, green: 0.090, blue: 0.110, alpha: 1)
        carte.layer.cornerRadius = 22
        carte.layer.cornerCurve = .continuous
        carte.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(carte)

        symbole.tintColor = UIColor(red: 0.243, green: 0.416, blue: 0.882, alpha: 1)
        symbole.contentMode = .scaleAspectFit
        symbole.isHidden = true
        texte.text = String(localized: "Envoi à Cockpit…")
        texte.textColor = .white
        texte.font = .preferredFont(forTextStyle: .headline)
        texte.adjustsFontForContentSizeCategory = true
        texte.numberOfLines = 0
        texte.textAlignment = .center
        roue.color = .white
        roue.startAnimating()

        let pile = UIStackView(arrangedSubviews: [roue, symbole, texte])
        pile.axis = .vertical
        pile.alignment = .center
        pile.spacing = 12
        pile.translatesAutoresizingMaskIntoConstraints = false
        carte.addSubview(pile)
        NSLayoutConstraint.activate([
            carte.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            carte.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            carte.widthAnchor.constraint(lessThanOrEqualToConstant: 320),
            carte.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 32),
            pile.topAnchor.constraint(equalTo: carte.topAnchor, constant: 24),
            pile.bottomAnchor.constraint(equalTo: carte.bottomAnchor, constant: -24),
            pile.leadingAnchor.constraint(equalTo: carte.leadingAnchor, constant: 24),
            pile.trailingAnchor.constraint(equalTo: carte.trailingAnchor, constant: -24),
            symbole.heightAnchor.constraint(equalToConstant: 40),
            symbole.widthAnchor.constraint(equalToConstant: 40),
        ])
        view.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(fermer)))

        Task { @MainActor in
            guard let lien = await lienPartage() else {
                finir(String(localized: "Ce n'est pas un lien YouTube."), reussi: false); return
            }
            switch await ServiceMedia.ouvrirOuQuePuisse(lien, hotes: Boitier.hotesProbables()) {
            case .ok: finir(String(localized: "Cockpit ouvre la vidéo."), reussi: true)
            case .refuse(let raison): finir(String(localized: "Cockpit a refusé : \(raison)"), reussi: false)
            case .injoignable: finir(String(localized: "Cockpit ne répond pas.\nBoîtier éteint, ou pas encore à jour."), reussi: false)
            }
        }
    }

    private func finir(_ message: String, reussi: Bool) {
        roue.stopAnimating()
        roue.isHidden = true
        symbole.image = UIImage(systemName: reussi ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
        if !reussi { symbole.tintColor = .systemOrange }
        symbole.isHidden = false
        texte.text = message
        UIAccessibility.post(notification: .announcement, argument: message)
        DispatchQueue.main.asyncAfter(deadline: .now() + (reussi ? 1.1 : 2.6)) { [weak self] in self?.fermer() }
    }

    @objc private func fermer() {
        extensionContext?.completeRequest(returningItems: nil)
    }

    /// Premier lien YouTube trouvé dans ce qui est partagé (adresse, ou texte qui en contient une).
    private func lienPartage() async -> URL? {
        let elements = (extensionContext?.inputItems as? [NSExtensionItem]) ?? []
        for e in elements {
            for p in e.attachments ?? [] where p.hasItemConformingToTypeIdentifier(UTType.url.identifier) {
                if let u = try? await p.loadItem(forTypeIdentifier: UTType.url.identifier) as? URL,
                   let ok = LienCockpit.valider(u.absoluteString) { return ok }
            }
        }
        for e in elements {
            for p in e.attachments ?? [] where p.hasItemConformingToTypeIdentifier(UTType.plainText.identifier) {
                if let t = try? await p.loadItem(forTypeIdentifier: UTType.plainText.identifier) as? String,
                   let ok = LienCockpit.extraire(de: t) { return ok }
            }
            if let t = e.attributedContentText?.string, let ok = LienCockpit.extraire(de: t) { return ok }
        }
        return nil
    }
}

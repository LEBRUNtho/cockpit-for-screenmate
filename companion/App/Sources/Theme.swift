import SwiftUI
import UIKit

/// Couleurs et formes communes. Même famille que Cockpit : fond anthracite #15171C, panneaux #2A2D36,
/// bleu #3E6AE1. En clair, les mêmes rôles sur fond gris très pâle.
enum Theme {
    private static func dyn(_ clair: UInt32, _ sombre: UInt32) -> Color {
        Color(UIColor { t in
            let h = t.userInterfaceStyle == .dark ? sombre : clair
            return UIColor(red: CGFloat(h >> 16 & 255) / 255, green: CGFloat(h >> 8 & 255) / 255,
                           blue: CGFloat(h & 255) / 255, alpha: 1)
        })
    }
    static let fond = dyn(0xF2F3F6, 0x15171C)
    static let carte = dyn(0xFFFFFF, 0x22252D)
    static let trait = dyn(0xE1E3E8, 0x2F333D)
    static let bleu = dyn(0x3E6AE1, 0x4F7BF0)
    static let texte = dyn(0x15171C, 0xF3F4F7)
    static let discret = dyn(0x666B78, 0x9AA0AE)
    static let alerte = dyn(0xB86A00, 0xF0A63A)
    static let rayon: CGFloat = 20
}

/// Panneau arrondi commun.
struct Carte<Contenu: View>: View {
    @ViewBuilder var contenu: Contenu
    var body: some View {
        contenu
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.carte, in: RoundedRectangle(cornerRadius: Theme.rayon, style: .continuous))
    }
}

/// Le dessin de l'icône, en petit, pour l'en-tête.
struct Marque: View {
    var taille: CGFloat = 28
    var body: some View {
        Canvas { ctx, s in
            let u = s.width / 108
            func pave(_ x: CGFloat, _ y: CGFloat, _ l: CGFloat, _ h: CGFloat, _ c: Color) {
                ctx.fill(Path(roundedRect: CGRect(x: x * u, y: y * u, width: l * u, height: h * u), cornerRadius: 4 * u), with: .color(c))
            }
            pave(14, 22, 30, 64, Theme.trait)
            pave(50, 22, 44, 50, Theme.bleu)
            pave(50, 78, 44, 8, Theme.trait)
        }
        .frame(width: taille, height: taille)
        .accessibilityHidden(true)
    }
}

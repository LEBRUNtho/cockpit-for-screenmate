// Dessine l'icône de l'appli (1024 px, sans transparence) et la pochette « lecture en cours ».
// Même famille que l'icône de Cockpit : fond #15171C, colonne grise à gauche, pavé bleu #3E6AE1 à droite,
// barre grise dessous. Ici le pavé bleu « parle » : des ondes sonores en sortent vers la colonne.
// Usage : swift outils/icone.swift <dossier de sortie>
import AppKit

func couleur(_ hex: UInt32, _ a: CGFloat = 1) -> CGColor {
    CGColor(red: CGFloat(hex >> 16 & 255) / 255, green: CGFloat(hex >> 8 & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: a)
}

func dessiner(taille: Int, marge: CGFloat) -> CGImage {
    let n = CGFloat(taille)
    let ctx = CGContext(data: nil, width: taille, height: taille, bitsPerComponent: 8, bytesPerRow: 0,
                        space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    // Repère de l'icône de Cockpit : 108 unités, origine en haut à gauche.
    ctx.translateBy(x: 0, y: n)
    ctx.scaleBy(x: n / 108, y: -n / 108)
    // Fond avec un léger dégradé vertical.
    let degrade = CGGradient(colorsSpace: nil, colors: [couleur(0x1B1E25), couleur(0x111318)] as CFArray, locations: [0, 1])!
    ctx.drawLinearGradient(degrade, start: .zero, end: CGPoint(x: 0, y: 108), options: [])
    ctx.translateBy(x: 54, y: 54); ctx.scaleBy(x: marge, y: marge); ctx.translateBy(x: -54, y: -54)

    func pave(_ r: CGRect, _ c: CGColor, rayon: CGFloat = 3.5) {
        ctx.addPath(CGPath(roundedRect: r, cornerWidth: rayon, cornerHeight: rayon, transform: nil))
        ctx.setFillColor(c); ctx.fillPath()
    }
    // Colonne grise (la tuile Tesla), pavé bleu (Cockpit), barre grise : mêmes places que l'icône de Cockpit.
    pave(CGRect(x: 22, y: 30, width: 26, height: 48), couleur(0x2A2D36))
    pave(CGRect(x: 52, y: 30, width: 34, height: 38), couleur(0x3E6AE1))
    pave(CGRect(x: 52, y: 72, width: 34, height: 6), couleur(0x2A2D36), rayon: 2.5)

    // Ondes sonores : partent du bord gauche du pavé bleu et traversent la colonne grise.
    let centre = CGPoint(x: 52, y: 49)
    ctx.setLineCap(.round)
    for (i, rayon) in [9.0, 17.0, 25.0].enumerated() {
        ctx.setStrokeColor(couleur(0xFFFFFF, [0.95, 0.7, 0.45][i]))
        ctx.setLineWidth(3.4)
        ctx.addArc(center: centre, radius: CGFloat(rayon), startAngle: .pi * 0.78, endAngle: .pi * 1.22, clockwise: false)
        ctx.strokePath()
    }
    // Pastille blanche dans le pavé bleu : la source.
    ctx.setFillColor(couleur(0xFFFFFF))
    ctx.fillEllipse(in: CGRect(x: 63, y: 43, width: 12, height: 12))
    return ctx.makeImage()!
}

func ecrire(_ image: CGImage, _ chemin: String) {
    let rep = NSBitmapImageRep(cgImage: image)
    try! rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: chemin))
}

let sortie = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "."
ecrire(dessiner(taille: 1024, marge: 1.0), sortie + "/AppIcon.appiconset/icone-1024.png")
ecrire(dessiner(taille: 600, marge: 1.0), sortie + "/Pochette.imageset/pochette.png")

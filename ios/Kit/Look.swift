import HyleTokens
import SwiftUI

/// Hyle on iOS: one ground, ink, violet for what can be touched, radium for what is lit now.
enum Look {
    static let ground = dynamic(light: .init(argb: 0xFFFFFFFF), dark: .init(argb: 0xFF07070A))
    static let ink = dynamic(light: .init(argb: 0xFF0A0809), dark: HyleTokens.Color.colorPaletteInkPure)
    /// Secondary text. Clears 4.5:1 on both grounds, which Hyle's own dim ink does not.
    static let mid = dynamic(light: .init(argb: 0xFF5E5A66), dark: .init(argb: 0xFFA29EA8))
    static let faint = dynamic(light: .init(argb: 0x240A0809), dark: HyleTokens.Color.colorPaletteInkFaint)
    static let violet = dynamic(light: .init(argb: 0xFF5B46D9), dark: HyleTokens.Color.colorPaletteAccentViolet)
    /// Behind white words on a button, in both lights.
    static let button = dynamic(light: .init(argb: 0xFF5B46D9), dark: .init(argb: 0xFF6650E0))
    /// Radium is a glow, so on white it gets an ink rim wherever it is drawn (`Lit`).
    static let radium = dynamic(light: .init(argb: 0xFFA9D63A), dark: .init(argb: 0xFFCCEC75))
    /// Radium as it glows in the dark, for a large face on white that has an ink rim of its own.
    static let glow = Color(uiColor: HyleRGBA(argb: 0xFFCCEC75).uiColor)
    static let warn = dynamic(light: .init(argb: 0xFF8A5400), dark: HyleTokens.Color.colorPaletteSignalWarning)

    static let edge: CGFloat = 20
    static let gap: CGFloat = 28

    private static func dynamic(light: HyleRGBA, dark: HyleRGBA) -> Color {
        Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? dark.uiColor : light.uiColor })
    }
}

/// Devices and groups are told apart by texture, so nothing rests on seeing a hue. The order is viz-kit's.
enum Texture: Int, CaseIterable {
    case solid, hatch, dots, cross, lines, checks

    static func of(_ i: Int) -> Texture { allCases[((i % 6) + 6) % 6] }
}

extension GraphicsContext {
    func texture(_ kind: Texture, in shape: Path, color: Color, strength: Double = 1) {
        let rect = shape.boundingRect
        guard rect.width > 0, rect.height > 0 else { return }
        var c = self
        c.opacity = opacity * strength
        guard kind != .solid else { return c.fill(shape, with: .color(color)) }
        c.fill(shape, with: .color(color.opacity(0.16)))
        c.clip(to: shape)
        let gap: CGFloat = 5
        var marks = Path()
        switch kind {
        case .solid: break
        case .hatch, .cross:
            var x = rect.minX - rect.height
            while x < rect.maxX {
                marks.move(to: CGPoint(x: x, y: rect.maxY)); marks.addLine(to: CGPoint(x: x + rect.height, y: rect.minY))
                if kind == .cross { marks.move(to: CGPoint(x: x, y: rect.minY)); marks.addLine(to: CGPoint(x: x + rect.height, y: rect.maxY)) }
                x += gap
            }
            c.stroke(marks, with: .color(color), lineWidth: 1.2)
        case .lines:
            var y = rect.minY + gap / 3
            while y < rect.maxY { marks.move(to: CGPoint(x: rect.minX, y: y)); marks.addLine(to: CGPoint(x: rect.maxX, y: y)); y += gap * 0.7 }
            c.stroke(marks, with: .color(color), lineWidth: 1.2)
        case .dots:
            var x = rect.minX + gap / 2, odd = false
            while x < rect.maxX {
                var y = rect.minY + (odd ? gap : gap / 2)
                while y < rect.maxY { marks.addEllipse(in: CGRect(x: x - 1.1, y: y - 1.1, width: 2.2, height: 2.2)); y += gap }
                x += gap * 0.7; odd.toggle()
            }
            c.fill(marks, with: .color(color))
        case .checks:
            let s = gap * 0.7
            var x = rect.minX, i = 0
            while x < rect.maxX {
                var y = rect.minY + (i % 2 == 0 ? 0 : s)
                while y < rect.maxY { marks.addRect(CGRect(x: x, y: y, width: s, height: s)); y += 2 * s }
                x += s; i += 1
            }
            c.fill(marks, with: .color(color))
        }
    }

    /// The one lit point: today, or now.
    func lit(_ p: CGPoint, r: CGFloat = 5) {
        func disc(_ k: CGFloat) -> Path { Path(ellipseIn: CGRect(x: p.x - k, y: p.y - k, width: 2 * k, height: 2 * k)) }
        fill(disc(r * 2.1), with: .radialGradient(Gradient(colors: [Look.radium.opacity(0.45), Look.radium.opacity(0)]), center: p, startRadius: r * 0.6, endRadius: r * 2.1))
        fill(disc(r + 1.4), with: .color(Look.ground))
        fill(disc(r), with: .color(Look.radium))
        stroke(disc(r), with: .color(Look.ink.opacity(0.55)), lineWidth: 0.8)
    }
}

struct Swatch: View {
    let texture: Texture
    init(_ i: Int) { texture = .of(i) }
    var body: some View {
        Canvas { c, size in c.texture(texture, in: Path(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: 3), color: Look.ink) }
            .frame(width: 22, height: 14).accessibilityHidden(true)
    }
}

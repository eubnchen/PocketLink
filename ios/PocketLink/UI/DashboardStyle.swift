import SwiftUI

enum DashboardInk {
    static let ink = Color(red: 0.10, green: 0.11, blue: 0.12)
    static let graphite = Color(red: 0.35, green: 0.36, blue: 0.38)
    static let green = Color(red: 0.12, green: 0.76, blue: 0.44)
    static let coral = Color(red: 1, green: 0.34, blue: 0.33)
    static let amber = Color(red: 1, green: 0.64, blue: 0.19)
    static let paper = Color(white: 0.98)
}

struct DashboardBackdrop: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            if scheme == .dark {
                LinearGradient(colors: [Color(white: 0.10), Color(white: 0.028)],
                               startPoint: .top, endPoint: .bottom)
            } else {
                LinearGradient(colors: [
                    Color(red: 0.96, green: 0.95, blue: 0.93),
                    Color(red: 0.88, green: 0.89, blue: 0.88)
                ], startPoint: .top, endPoint: .bottom)
            }
            Canvas { context, size in
                let line = (scheme == .dark ? Color.white : Color.black).opacity(0.065)
                for i in 0..<17 {
                    let d = CGFloat(i)
                    var curve = Path()
                    curve.move(to: CGPoint(x: -6, y: size.height * 0.09 + d * 38))
                    curve.addCurve(
                        to: CGPoint(x: size.width + 8, y: size.height * 0.4 + d * 44),
                        control1: CGPoint(x: size.width * 0.78 - d * 17, y: size.height * 0.11 + d * 29),
                        control2: CGPoint(x: size.width * 0.31, y: size.height * 0.4 + d * 58)
                    )
                    context.stroke(curve, with: .color(line), lineWidth: 0.75)
                }
            }
            .accessibilityHidden(true)
        }
        .allowsHitTesting(false)
        .ignoresSafeArea()
    }
}

private struct DashboardPaper: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    var radius: CGFloat

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        let dark = scheme == .dark
        content
            .foregroundStyle(DashboardInk.ink)
            .background {
                shape.fill(LinearGradient(
                    colors: [DashboardInk.paper, Color(white: dark ? 0.80 : 0.86)],
                    startPoint: .top, endPoint: .bottom
                ))
                .offset(y: 3)
                .shadow(color: .black.opacity(dark ? 0.3 : 0.075), radius: 8, y: 6)
                shape.fill(LinearGradient(
                    colors: [.white, Color(white: dark ? 0.925 : 0.965)],
                    startPoint: .topLeading, endPoint: .bottomTrailing
                ))
                .overlay(shape.strokeBorder(.white.opacity(0.84), lineWidth: 1))
            }
    }
}

extension View {
    func dashboardPaper(radius: CGFloat = 26) -> some View {
        modifier(DashboardPaper(radius: radius))
    }
}

struct DashboardStripes: View {
    var color: Color

    var body: some View {
        Canvas { context, size in
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(color))
            var hatch = Path()
            for offset in stride(from: -size.height, through: size.width, by: 5) {
                hatch.move(to: CGPoint(x: offset, y: size.height))
                hatch.addLine(to: CGPoint(x: offset + size.height, y: 0))
            }
            context.stroke(hatch, with: .color(.black.opacity(0.08)), lineWidth: 1.1)
        }
        .accessibilityHidden(true)
    }
}

// Draw the fallback locally. The same landscape is used before the first pairing.
struct MistLandscape: View {
    var body: some View {
        Canvas { context, size in
            let w = size.width, h = size.height
            guard w > 0, h > 0 else { return }
            let bounds = Path(CGRect(origin: .zero, size: size))
            context.fill(bounds, with: .linearGradient(Gradient(colors: [
                Color(red: 0.93, green: 0.94, blue: 0.94),
                Color(red: 0.61, green: 0.69, blue: 0.73)
            ]), startPoint: .zero, endPoint: CGPoint(x: w, y: h * 0.6)))

            for layer in 0...4 {
                let depth = CGFloat(layer)
                let shade = 0.54 - Double(layer) * 0.106
                let tint = Color(red: shade, green: shade + 0.053, blue: shade + 0.074)
                var ridge = Path()
                ridge.move(to: CGPoint(x: -2, y: h))
                let steps = max(50, Int(w / 2))
                for i in -1...(steps + 1) {
                    let x = CGFloat(i) / CGFloat(steps)
                    let slope = (layer % 2 == 0 ? x : 1 - x) * 0.29
                    let crest = sin(9 * x + depth * 1.8) * 0.036 + cos(x * 19 + depth) * 0.014
                    let y = h * (0.38 + depth * 0.118 - slope + crest)
                    ridge.addLine(to: CGPoint(x: x * w, y: y))
                    if layer > 0 {
                        let noise = sin(CGFloat(i * 431 + layer * 83)) * 0.5 + 0.5
                        let height = (0.22 + noise * 0.78) * depth * h * 0.036
                        let half = height * 0.21
                        for tier in 0...2 {
                            let inset = CGFloat(tier) * 0.27
                            ridge.addLine(to: CGPoint(x: x * w - half * (1 - inset), y: y - height * inset))
                            ridge.addLine(to: CGPoint(x: x * w, y: y - height * (0.46 + inset)))
                            ridge.addLine(to: CGPoint(x: x * w + half * (1 - inset), y: y - height * inset))
                        }
                        ridge.addLine(to: CGPoint(x: x * w, y: y))
                    }
                }
                ridge.addLine(to: CGPoint(x: w + 2, y: h))
                ridge.closeSubpath()
                context.fill(ridge, with: .linearGradient(Gradient(colors: [tint, tint.opacity(0.27)]),
                    startPoint: CGPoint(x: 0, y: h * (0.14 + depth * 0.12)),
                    endPoint: CGPoint(x: 0, y: h * (0.47 + depth * 0.12))))
            }
            context.fill(bounds, with: .linearGradient(Gradient(colors: [.clear, Color.black.opacity(0.84)]),
                startPoint: CGPoint(x: 0, y: h * 0.31), endPoint: CGPoint(x: 0, y: h)))
        }
        .accessibilityHidden(true)
    }
}

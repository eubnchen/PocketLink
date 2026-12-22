import SwiftUI

/// iOS 27-inspired Liquid Glass palette & translucent optical primitives (iOS 17+ compatible).
enum DashboardInk {
    static let ink = Color(red: 0.08, green: 0.10, blue: 0.14)
    static let graphite = Color(red: 0.36, green: 0.40, blue: 0.48)
    static let green = Color(red: 0.11, green: 0.80, blue: 0.54)
    static let cyan = Color(red: 0.16, green: 0.68, blue: 0.98)
    static let indigo = Color(red: 0.42, green: 0.44, blue: 0.98)
    static let coral = Color(red: 1.00, green: 0.34, blue: 0.42)
    static let amber = Color(red: 1.00, green: 0.65, blue: 0.18)
    static let paper = Color(white: 0.98)
}

/// Luminous ambient backdrop that gives translucent Liquid Glass surfaces depth and color to refract.
struct DashboardBackdrop: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let dark = scheme == .dark
        ZStack {
            LinearGradient(
                colors: dark
                    ? [Color(red: 0.03, green: 0.05, blue: 0.10), Color(red: 0.06, green: 0.08, blue: 0.15), Color(red: 0.03, green: 0.04, blue: 0.08)]
                    : [Color(red: 0.92, green: 0.95, blue: 0.99), Color(red: 0.88, green: 0.92, blue: 0.98), Color(red: 0.93, green: 0.96, blue: 0.98)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            GeometryReader { geo in
                let w = geo.size.width
                let h = geo.size.height
                ZStack {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    (dark ? DashboardInk.cyan : Color(red: 0.38, green: 0.78, blue: 1.0))
                                        .opacity(dark ? 0.24 : 0.34),
                                    .clear
                                ],
                                center: .center,
                                startRadius: 8,
                                endRadius: max(w, 320) * 0.62
                            )
                        )
                        .frame(width: max(w, 320) * 1.15, height: max(w, 320) * 1.15)
                        .position(x: w * 0.16, y: h * 0.10)

                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    (dark ? DashboardInk.indigo : Color(red: 0.56, green: 0.54, blue: 1.0))
                                        .opacity(dark ? 0.22 : 0.26),
                                    .clear
                                ],
                                center: .center,
                                startRadius: 8,
                                endRadius: max(w, 320) * 0.58
                            )
                        )
                        .frame(width: max(w, 320) * 1.05, height: max(w, 320) * 1.05)
                        .position(x: w * 0.88, y: h * 0.32)

                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    (dark ? DashboardInk.green : Color(red: 0.34, green: 0.90, blue: 0.70))
                                        .opacity(dark ? 0.16 : 0.26),
                                    .clear
                                ],
                                center: .center,
                                startRadius: 8,
                                endRadius: max(w, 320) * 0.56
                            )
                        )
                        .frame(width: max(w, 320) * 1.0, height: max(w, 320) * 1.0)
                        .position(x: w * 0.28, y: h * 0.84)
                }
            }
            .accessibilityHidden(true)
        }
        .allowsHitTesting(false)
        .ignoresSafeArea()
    }
}

/// Core Liquid Glass container with translucent frosted fill, top specular sheen, and luminous rim.
private struct LiquidGlassCardModifier: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    let radius: CGFloat
    let tint: Color?
    let elevated: Bool

    func body(content: Content) -> some View {
        let dark = scheme == .dark
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content
            .background {
                ZStack {
                    shape.fill(dark ? .ultraThinMaterial : .regularMaterial)
                    shape.fill(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.12), Color.white.opacity(0.03)]
                                : [Color.white.opacity(0.72), Color.white.opacity(0.32)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                    if let tint {
                        shape.fill(
                            LinearGradient(
                                colors: [tint.opacity(dark ? 0.20 : 0.14), tint.opacity(dark ? 0.05 : 0.03)],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    }
                    // Subtle upper-edge specular reflection
                    shape.strokeBorder(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.36), Color.white.opacity(0.08), Color.white.opacity(0.18)]
                                : [Color.white.opacity(0.95), Color.white.opacity(0.32), Color.white.opacity(0.72)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(
                    color: Color.black.opacity(dark ? (elevated ? 0.44 : 0.28) : (elevated ? 0.09 : 0.05)),
                    radius: elevated ? 20 : 12,
                    y: elevated ? 10 : 6
                )
            }
    }
}

private struct LiquidGlassCapsuleModifier: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    let tint: Color?

    func body(content: Content) -> some View {
        let dark = scheme == .dark
        let shape = Capsule()
        content
            .background {
                ZStack {
                    shape.fill(dark ? .ultraThinMaterial : .regularMaterial)
                    shape.fill(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.14), Color.white.opacity(0.04)]
                                : [Color.white.opacity(0.78), Color.white.opacity(0.38)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    if let tint {
                        shape.fill(
                            LinearGradient(
                                colors: [tint.opacity(dark ? 0.34 : 0.22), tint.opacity(dark ? 0.14 : 0.08)],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    }
                    shape.strokeBorder(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.38), Color.white.opacity(0.10), Color.white.opacity(0.22)]
                                : [Color.white.opacity(0.96), Color.white.opacity(0.38), Color.white.opacity(0.74)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(color: Color.black.opacity(dark ? 0.30 : 0.07), radius: 10, y: 5)
            }
    }
}

struct LiquidGlassPressStyle: ButtonStyle {
    let radius: CGFloat
    let tint: Color?

    init(radius: CGFloat = 18, tint: Color? = nil) {
        self.radius = radius
        self.tint = tint
    }

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .liquidGlass(radius: radius, tint: tint, elevated: false)
            .overlay {
                if configuration.isPressed {
                    RoundedRectangle(cornerRadius: radius, style: .continuous)
                        .fill(Color.white.opacity(0.16))
                }
            }
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(.spring(response: 0.24, dampingFraction: 0.78), value: configuration.isPressed)
    }
}

extension View {
    func liquidGlass(radius: CGFloat = 28, tint: Color? = nil, elevated: Bool = true) -> some View {
        modifier(LiquidGlassCardModifier(radius: radius, tint: tint, elevated: elevated))
    }

    func liquidGlassCapsule(tint: Color? = nil) -> some View {
        modifier(LiquidGlassCapsuleModifier(tint: tint))
    }

    func dashboardPaper(radius: CGFloat = 28) -> some View {
        modifier(LiquidGlassCardModifier(radius: radius, tint: nil, elevated: true))
    }
}

/// Luminous smooth gradient bar fill for telemetry & battery gauges.
struct DashboardStripes: View {
    var color: Color

    var body: some View {
        LinearGradient(
            colors: [color.opacity(0.96), color.opacity(0.68)],
            startPoint: .leading,
            endPoint: .trailing
        )
        .overlay(
            LinearGradient(
                colors: [.white.opacity(0.36), .clear],
                startPoint: .top,
                endPoint: .bottom
            )
        )
        .accessibilityHidden(true)
    }
}

/// Atmospheric twilight glass landscape used on the clock face and welcome hero.
struct MistLandscape: View {
    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    Color(red: 0.08, green: 0.16, blue: 0.32),
                    Color(red: 0.08, green: 0.30, blue: 0.42),
                    Color(red: 0.06, green: 0.13, blue: 0.22)
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            GeometryReader { geo in
                let w = geo.size.width
                let h = geo.size.height
                ZStack {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [Color(red: 0.42, green: 0.88, blue: 0.98).opacity(0.55), .clear],
                                center: .center,
                                startRadius: 4,
                                endRadius: max(w, h) * 0.55
                            )
                        )
                        .frame(width: max(w, h) * 0.95, height: max(w, h) * 0.95)
                        .position(x: w * 0.78, y: h * 0.20)

                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [Color(red: 0.24, green: 0.88, blue: 0.64).opacity(0.38), .clear],
                                center: .center,
                                startRadius: 4,
                                endRadius: max(w, h) * 0.48
                            )
                        )
                        .frame(width: max(w, h) * 0.82, height: max(w, h) * 0.82)
                        .position(x: w * 0.18, y: h * 0.72)

                    // Soft translucent glass ribbon waves
                    Canvas { context, size in
                        for idx in 0..<3 {
                            let shift = CGFloat(idx)
                            var wave = Path()
                            wave.move(to: CGPoint(x: -10, y: size.height))
                            wave.addLine(to: CGPoint(x: -10, y: size.height * (0.58 + shift * 0.11)))
                            wave.addCurve(
                                to: CGPoint(x: size.width + 10, y: size.height * (0.48 + shift * 0.13)),
                                control1: CGPoint(x: size.width * 0.32, y: size.height * (0.42 + shift * 0.10)),
                                control2: CGPoint(x: size.width * 0.68, y: size.height * (0.72 + shift * 0.08))
                            )
                            wave.addLine(to: CGPoint(x: size.width + 10, y: size.height))
                            wave.closeSubpath()
                            context.fill(
                                wave,
                                with: .linearGradient(
                                    Gradient(colors: [
                                        Color.white.opacity(0.16 - Double(idx) * 0.03),
                                        Color.black.opacity(0.28 + Double(idx) * 0.10)
                                    ]),
                                    startPoint: CGPoint(x: 0, y: size.height * 0.45),
                                    endPoint: CGPoint(x: 0, y: size.height)
                                )
                            )
                        }
                    }
                }
            }
            LinearGradient(
                colors: [.clear, Color.black.opacity(0.54)],
                startPoint: .center,
                endPoint: .bottom
            )
        }
        .accessibilityHidden(true)
    }
}

import SwiftUI

/// iOS 27 optical frosted liquid glass palette & translucent primitives (iOS 17+ compatible).
enum DashboardInk {
    static let ink = Color(red: 0.08, green: 0.10, blue: 0.14)
    static let graphite = Color(red: 0.36, green: 0.40, blue: 0.48)
    static let green = Color(red: 0.16, green: 0.84, blue: 0.58)
    static let cyan = Color(red: 0.24, green: 0.74, blue: 0.98)
    static let indigo = Color(red: 0.44, green: 0.48, blue: 0.96)
    static let coral = Color(red: 1.00, green: 0.36, blue: 0.44)
    static let amber = Color(red: 1.00, green: 0.66, blue: 0.24)
    static let paper = Color(white: 0.98)
}

enum OpticalTilePalette {
    case batteryHigh
    case batteryMid
    case batteryLow
    case cobalt
    case slate
}

/// Smoky optical spine backdrop providing rich luminance contrast behind frosted liquid glass cards.
struct DashboardBackdrop: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let dark = scheme == .dark
        ZStack {
            (dark
                ? Color(red: 0.032, green: 0.044, blue: 0.072)
                : Color(red: 0.914, green: 0.934, blue: 0.958))

            GeometryReader { geo in
                let w = geo.size.width
                let h = geo.size.height
                ZStack {
                    if dark {
                        // Luminous optical spine for OLED dark mode
                        Ellipse()
                            .fill(
                                RadialGradient(
                                    colors: [
                                        Color(red: 0.28, green: 0.70, blue: 0.94).opacity(0.42),
                                        Color(red: 0.52, green: 0.40, blue: 0.96).opacity(0.22),
                                        .clear
                                    ],
                                    center: .center,
                                    startRadius: 10,
                                    endRadius: max(w, 340) * 0.62
                                )
                            )
                            .frame(width: w * 0.92, height: h * 0.46)
                            .rotationEffect(.degrees(-6))
                            .position(x: w * 0.48, y: h * 0.27)
                            .blur(radius: 26)

                        Ellipse()
                            .fill(
                                RadialGradient(
                                    colors: [
                                        Color(red: 0.16, green: 0.84, blue: 0.64).opacity(0.32),
                                        Color(red: 0.92, green: 0.44, blue: 0.64).opacity(0.20),
                                        .clear
                                    ],
                                    center: .center,
                                    startRadius: 10,
                                    endRadius: max(w, 340) * 0.58
                                )
                            )
                            .frame(width: w * 0.88, height: h * 0.44)
                            .rotationEffect(.degrees(-4))
                            .position(x: w * 0.56, y: h * 0.68)
                            .blur(radius: 30)
                    } else {
                        // Mist-light smoky obsidian & teal optical refraction spine
                        Ellipse()
                            .fill(
                                RadialGradient(
                                    colors: [
                                        Color(red: 0.05, green: 0.08, blue: 0.13).opacity(0.76),
                                        Color(red: 0.09, green: 0.22, blue: 0.33).opacity(0.46),
                                        .clear
                                    ],
                                    center: .center,
                                    startRadius: 8,
                                    endRadius: max(w, 340) * 0.46
                                )
                            )
                            .frame(width: w * 0.62, height: h * 0.40)
                            .rotationEffect(.degrees(-7))
                            .position(x: w * 0.49, y: h * 0.28)
                            .blur(radius: 24)

                        Ellipse()
                            .fill(
                                RadialGradient(
                                    colors: [
                                        Color(red: 0.04, green: 0.07, blue: 0.11).opacity(0.80),
                                        Color(red: 0.14, green: 0.52, blue: 0.66).opacity(0.38),
                                        .clear
                                    ],
                                    center: .center,
                                    startRadius: 8,
                                    endRadius: max(w, 340) * 0.46
                                )
                            )
                            .frame(width: w * 0.62, height: h * 0.42)
                            .rotationEffect(.degrees(-5))
                            .position(x: w * 0.52, y: h * 0.68)
                            .blur(radius: 26)

                        Circle()
                            .fill(
                                RadialGradient(
                                    colors: [Color(red: 0.28, green: 0.78, blue: 0.92).opacity(0.44), .clear],
                                    center: .center,
                                    startRadius: 4,
                                    endRadius: max(w, 340) * 0.42
                                )
                            )
                            .frame(width: w * 0.72, height: w * 0.72)
                            .position(x: w * 0.24, y: h * 0.44)
                            .blur(radius: 24)

                        Circle()
                            .fill(
                                RadialGradient(
                                    colors: [Color(red: 0.64, green: 0.50, blue: 0.90).opacity(0.32), .clear],
                                    center: .center,
                                    startRadius: 4,
                                    endRadius: max(w, 340) * 0.40
                                )
                            )
                            .frame(width: w * 0.68, height: w * 0.68)
                            .position(x: w * 0.80, y: h * 0.40)
                            .blur(radius: 24)
                    }
                }
            }
            .accessibilityHidden(true)
        }
        .allowsHitTesting(false)
        .ignoresSafeArea()
    }
}

/// Deep frosted optical hero squircle card used on the device carousel & notification/settings panels.
private struct OpticalHeroGlassModifier: ViewModifier {
    let radius: CGFloat

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(Color(red: 0.11, green: 0.15, blue: 0.21).opacity(0.62))
                    shape.fill(
                        RadialGradient(
                            colors: [Color(red: 0.20, green: 0.26, blue: 0.35).opacity(0.65), .clear],
                            center: UnitPoint(x: 0.16, y: 0.12),
                            startRadius: 4,
                            endRadius: 230
                        )
                    )
                    shape.fill(
                        RadialGradient(
                            colors: [Color(red: 0.56, green: 0.44, blue: 0.64).opacity(0.40), .clear],
                            center: UnitPoint(x: 0.88, y: 0.52),
                            startRadius: 4,
                            endRadius: 210
                        )
                    )
                    shape.fill(
                        RadialGradient(
                            colors: [Color(red: 0.30, green: 0.62, blue: 0.74).opacity(0.40), .clear],
                            center: UnitPoint(x: 0.48, y: 0.98),
                            startRadius: 4,
                            endRadius: 210
                        )
                    )
                    // Crisp top-down specular optical rim
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(0.56),
                                Color.white.opacity(0.24),
                                Color.white.opacity(0.36)
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(color: Color(red: 0.04, green: 0.07, blue: 0.13).opacity(0.26), radius: 24, y: 12)
            }
    }
}

/// Iridescent frosted optical squircle tile (matching hero card continuous rounded corners).
private struct OpticalTileGlassModifier: ViewModifier {
    let radius: CGFloat
    let palette: OpticalTilePalette

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    paletteGradient(in: shape)
                    // Specular inner upper edge highlight
                    shape.fill(
                        LinearGradient(
                            colors: [Color.white.opacity(0.24), .clear, Color.white.opacity(0.08)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(0.68),
                                Color.white.opacity(0.26),
                                Color.white.opacity(0.46)
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(color: Color(red: 0.04, green: 0.08, blue: 0.14).opacity(0.20), radius: 18, y: 9)
            }
    }

    @ViewBuilder
    private func paletteGradient(in shape: RoundedRectangle) -> some View {
        switch palette {
        case .batteryHigh:
            ZStack {
                shape.fill(Color(red: 0.08, green: 0.22, blue: 0.26).opacity(0.76))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 0.14, green: 0.88, blue: 0.60).opacity(0.88),
                            Color(red: 0.16, green: 0.66, blue: 0.62).opacity(0.56),
                            Color(red: 0.08, green: 0.20, blue: 0.25).opacity(0.45)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.06),
                        startRadius: 6,
                        endRadius: 190
                    )
                )
            }
        case .batteryMid:
            ZStack {
                shape.fill(Color(red: 0.30, green: 0.18, blue: 0.10).opacity(0.78))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 1.00, green: 0.72, blue: 0.22).opacity(0.92),
                            Color(red: 0.90, green: 0.48, blue: 0.18).opacity(0.68),
                            Color(red: 0.34, green: 0.19, blue: 0.11).opacity(0.50)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.08),
                        startRadius: 6,
                        endRadius: 190
                    )
                )
            }
        case .batteryLow:
            ZStack {
                shape.fill(Color(red: 0.30, green: 0.09, blue: 0.15).opacity(0.82))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 1.00, green: 0.32, blue: 0.40).opacity(0.94),
                            Color(red: 0.82, green: 0.18, blue: 0.32).opacity(0.74),
                            Color(red: 0.32, green: 0.10, blue: 0.16).opacity(0.55)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.10),
                        startRadius: 6,
                        endRadius: 190
                    )
                )
            }
        case .cobalt:
            ZStack {
                shape.fill(Color(red: 0.18, green: 0.23, blue: 0.36).opacity(0.74))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 0.30, green: 0.39, blue: 0.64).opacity(0.88),
                            Color(red: 0.44, green: 0.50, blue: 0.72).opacity(0.62),
                            Color(red: 0.58, green: 0.66, blue: 0.82).opacity(0.46)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.08),
                        startRadius: 6,
                        endRadius: 195
                    )
                )
            }
        case .slate:
            ZStack {
                shape.fill(Color(red: 0.16, green: 0.20, blue: 0.27).opacity(0.76))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 0.38, green: 0.46, blue: 0.58).opacity(0.66),
                            Color(red: 0.18, green: 0.23, blue: 0.30).opacity(0.54)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.12),
                        startRadius: 6,
                        endRadius: 185
                    )
                )
            }
        }
    }
}

/// Floating iOS 27 Liquid Glass icon-only dock container.
private struct LiquidGlassDockModifier: ViewModifier {
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        let dark = scheme == .dark
        let shape = Capsule()
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.20), Color(red: 0.07, green: 0.09, blue: 0.15).opacity(0.58)]
                                : [Color.white.opacity(0.80), Color(red: 0.92, green: 0.95, blue: 0.98).opacity(0.54)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    shape.strokeBorder(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.36), Color.white.opacity(0.14), Color.white.opacity(0.26)]
                                : [Color.white.opacity(0.96), Color.white.opacity(0.55), Color.white.opacity(0.86)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(
                    color: Color.black.opacity(dark ? 0.52 : 0.16),
                    radius: dark ? 22 : 18,
                    y: 10
                )
            }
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
                                : [Color.white.opacity(0.76), Color.white.opacity(0.42)],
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
                    shape.strokeBorder(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.36), Color.white.opacity(0.08), Color.white.opacity(0.18)]
                                : [Color.white.opacity(0.95), Color.white.opacity(0.36), Color.white.opacity(0.74)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(
                    color: Color.black.opacity(dark ? (elevated ? 0.44 : 0.28) : (elevated ? 0.10 : 0.05)),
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
                                ? [Color.white.opacity(0.16), Color.white.opacity(0.04)]
                                : [Color.white.opacity(0.82), Color.white.opacity(0.46)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    if let tint {
                        shape.fill(
                            LinearGradient(
                                colors: [tint.opacity(dark ? 0.34 : 0.20), tint.opacity(dark ? 0.14 : 0.07)],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    }
                    shape.strokeBorder(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.38), Color.white.opacity(0.12), Color.white.opacity(0.24)]
                                : [Color.white.opacity(0.96), Color.white.opacity(0.44), Color.white.opacity(0.76)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(color: Color.black.opacity(dark ? 0.30 : 0.08), radius: 10, y: 5)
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
    func opticalHeroGlass(radius: CGFloat = 36) -> some View {
        modifier(OpticalHeroGlassModifier(radius: radius))
    }

    func opticalTileGlass(radius: CGFloat = 34, palette: OpticalTilePalette) -> some View {
        modifier(OpticalTileGlassModifier(radius: radius, palette: palette))
    }

    func liquidGlassDock() -> some View {
        modifier(LiquidGlassDockModifier())
    }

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

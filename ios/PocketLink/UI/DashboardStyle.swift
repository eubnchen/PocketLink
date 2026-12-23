import SwiftUI

/// iOS 27 optical frosted liquid glass palette & sculpted lens primitives (iOS 17+ compatible).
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

/// Curated optical glass themes assigned per paired device so multi-device cards stay visually distinct.
enum OpticalHeroTheme: CaseIterable {
    case ocean
    case amethyst
    case emerald
    case amber

    static func forDevice(index: Int) -> OpticalHeroTheme {
        let all = allCases
        let safe = ((index % all.count) + all.count) % all.count
        return all[safe]
    }
}

/// Clean atmospheric pearl-aurora backdrop (light) & obsidian-sapphire backdrop (dark)
/// crafted to let the milky-rimmed optical frosted glass cards float with maximum clarity.
struct DashboardBackdrop: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let dark = scheme == .dark
        ZStack {
            LinearGradient(
                colors: dark
                    ? [
                        Color(red: 0.03, green: 0.045, blue: 0.08),
                        Color(red: 0.05, green: 0.07, blue: 0.125),
                        Color(red: 0.03, green: 0.04, blue: 0.075)
                    ]
                    : [
                        Color(red: 0.935, green: 0.953, blue: 0.976),
                        Color(red: 0.910, green: 0.937, blue: 0.969),
                        Color(red: 0.945, green: 0.957, blue: 0.976)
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
                                colors: [
                                    (dark ? Color(red: 0.18, green: 0.54, blue: 0.92) : Color(red: 0.54, green: 0.82, blue: 0.98))
                                        .opacity(dark ? 0.28 : 0.40),
                                    .clear
                                ],
                                center: .center,
                                startRadius: 10,
                                endRadius: max(w, 340) * 0.62
                            )
                        )
                        .frame(width: max(w, 340) * 1.15, height: max(w, 340) * 1.15)
                        .position(x: w * 0.14, y: h * 0.16)
                        .blur(radius: 26)

                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    (dark ? Color(red: 0.46, green: 0.36, blue: 0.90) : Color(red: 0.72, green: 0.68, blue: 0.96))
                                        .opacity(dark ? 0.24 : 0.34),
                                    .clear
                                ],
                                center: .center,
                                startRadius: 10,
                                endRadius: max(w, 340) * 0.58
                            )
                        )
                        .frame(width: max(w, 340) * 1.05, height: max(w, 340) * 1.05)
                        .position(x: w * 0.86, y: h * 0.38)
                        .blur(radius: 28)

                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    (dark ? Color(red: 0.14, green: 0.68, blue: 0.56) : Color(red: 0.52, green: 0.88, blue: 0.80))
                                        .opacity(dark ? 0.20 : 0.30),
                                    .clear
                                ],
                                center: .center,
                                startRadius: 10,
                                endRadius: max(w, 340) * 0.56
                            )
                        )
                        .frame(width: max(w, 340) * 1.0, height: max(w, 340) * 1.0)
                        .position(x: w * 0.30, y: h * 0.82)
                        .blur(radius: 28)
                }
            }
            .accessibilityHidden(true)
        }
        .allowsHitTesting(false)
        .ignoresSafeArea()
    }
}

/// Sculpted thick milky-white optical frosted inner rim overlay matching the luminous lens aesthetic.
private struct OpticalMilkyRimOverlay: View {
    let radius: CGFloat
    let intensity: Double

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        ZStack {
            // Wide soft milky edge refraction vignette
            shape
                .stroke(Color.white.opacity(0.56 * intensity), lineWidth: 22)
                .blur(radius: 12)
            // Mid frosted lens thickness halo
            shape
                .stroke(Color.white.opacity(0.62 * intensity), lineWidth: 9)
                .blur(radius: 4.5)
            // Crisp specular lens catch rim
            shape
                .strokeBorder(
                    LinearGradient(
                        colors: [
                            Color.white.opacity(0.95 * intensity),
                            Color.white.opacity(0.52 * intensity),
                            Color.white.opacity(0.82 * intensity)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1.2
                )
        }
        .clipShape(shape)
        .allowsHitTesting(false)
    }
}

/// Sculpted thick milky-white optical frosted inner rim overlay for capsule tiles (Figure 3 exact pill shape).
private struct OpticalCapsuleMilkyRimOverlay: View {
    let intensity: Double

    var body: some View {
        let shape = Capsule()
        ZStack {
            shape
                .stroke(Color.white.opacity(0.60 * intensity), lineWidth: 20)
                .blur(radius: 11)
            shape
                .stroke(Color.white.opacity(0.66 * intensity), lineWidth: 8.5)
                .blur(radius: 4.2)
            shape
                .strokeBorder(
                    LinearGradient(
                        colors: [
                            Color.white.opacity(0.96 * intensity),
                            Color.white.opacity(0.56 * intensity),
                            Color.white.opacity(0.86 * intensity)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1.2
                )
        }
        .clipShape(shape)
        .allowsHitTesting(false)
    }
}

/// Deep frosted optical hero squircle card with thick milky-white frosted rim and per-device color theme.
private struct OpticalHeroGlassModifier: ViewModifier {
    let radius: CGFloat
    let theme: OpticalHeroTheme

    private var baseTint: Color {
        switch theme {
        case .ocean: return Color(red: 0.09, green: 0.13, blue: 0.19).opacity(0.76)
        case .amethyst: return Color(red: 0.14, green: 0.10, blue: 0.21).opacity(0.76)
        case .emerald: return Color(red: 0.08, green: 0.16, blue: 0.16).opacity(0.76)
        case .amber: return Color(red: 0.19, green: 0.12, blue: 0.13).opacity(0.76)
        }
    }

    private var upperGlow: Color {
        switch theme {
        case .ocean: return Color(red: 0.10, green: 0.15, blue: 0.22).opacity(0.75)
        case .amethyst: return Color(red: 0.18, green: 0.11, blue: 0.28).opacity(0.75)
        case .emerald: return Color(red: 0.09, green: 0.20, blue: 0.19).opacity(0.75)
        case .amber: return Color(red: 0.24, green: 0.14, blue: 0.14).opacity(0.75)
        }
    }

    private var rightWash: Color {
        switch theme {
        case .ocean: return Color(red: 0.64, green: 0.46, blue: 0.67).opacity(0.56)
        case .amethyst: return Color(red: 0.86, green: 0.42, blue: 0.66).opacity(0.56)
        case .emerald: return Color(red: 0.34, green: 0.68, blue: 0.72).opacity(0.54)
        case .amber: return Color(red: 0.90, green: 0.50, blue: 0.40).opacity(0.56)
        }
    }

    private var lowerBloom: Color {
        switch theme {
        case .ocean: return Color(red: 0.28, green: 0.72, blue: 0.82).opacity(0.68)
        case .amethyst: return Color(red: 0.46, green: 0.50, blue: 0.92).opacity(0.68)
        case .emerald: return Color(red: 0.24, green: 0.80, blue: 0.62).opacity(0.66)
        case .amber: return Color(red: 0.94, green: 0.68, blue: 0.30).opacity(0.66)
        }
    }

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(baseTint)
                    shape.fill(
                        RadialGradient(
                            colors: [upperGlow, .clear],
                            center: UnitPoint(x: 0.20, y: 0.16),
                            startRadius: 6,
                            endRadius: 230
                        )
                    )
                    shape.fill(
                        RadialGradient(
                            colors: [rightWash, .clear],
                            center: UnitPoint(x: 0.90, y: 0.54),
                            startRadius: 6,
                            endRadius: 210
                        )
                    )
                    shape.fill(
                        RadialGradient(
                            colors: [lowerBloom, .clear],
                            center: UnitPoint(x: 0.48, y: 0.95),
                            startRadius: 6,
                            endRadius: 215
                        )
                    )
                    OpticalMilkyRimOverlay(radius: radius, intensity: 1.0)
                }
                .shadow(color: Color(red: 0.05, green: 0.09, blue: 0.16).opacity(0.24), radius: 24, y: 12)
            }
    }
}

/// Shared chromatic gradient core for both squircle and capsule optical tiles (clean — no orbital arc).
private struct OpticalPaletteFill<S: Shape>: View {
    let shape: S
    let palette: OpticalTilePalette

    var body: some View {
        switch palette {
        case .batteryHigh:
            ZStack {
                shape.fill(Color(red: 0.11, green: 0.25, blue: 0.28).opacity(0.76))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 0.22, green: 0.92, blue: 0.68).opacity(0.92),
                            Color(red: 0.22, green: 0.72, blue: 0.68).opacity(0.62),
                            Color(red: 0.12, green: 0.24, blue: 0.28).opacity(0.42)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.12),
                        startRadius: 8,
                        endRadius: 175
                    )
                )
                shape.fill(
                    RadialGradient(
                        colors: [Color(red: 0.58, green: 0.98, blue: 0.86).opacity(0.32), .clear],
                        center: UnitPoint(x: 0.22, y: 0.90),
                        startRadius: 4,
                        endRadius: 120
                    )
                )
            }
        case .batteryMid:
            ZStack {
                shape.fill(Color(red: 0.52, green: 0.30, blue: 0.25).opacity(0.76))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 1.00, green: 0.70, blue: 0.24).opacity(0.96),
                            Color(red: 0.92, green: 0.48, blue: 0.28).opacity(0.76),
                            Color(red: 0.56, green: 0.32, blue: 0.28).opacity(0.46)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.88),
                        startRadius: 8,
                        endRadius: 175
                    )
                )
                shape.fill(
                    RadialGradient(
                        colors: [Color(red: 1.00, green: 0.86, blue: 0.56).opacity(0.35), .clear],
                        center: UnitPoint(x: 0.24, y: 0.16),
                        startRadius: 4,
                        endRadius: 115
                    )
                )
            }
        case .batteryLow:
            ZStack {
                shape.fill(Color(red: 0.26, green: 0.20, blue: 0.24).opacity(0.78))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 1.00, green: 0.34, blue: 0.72).opacity(0.94),
                            Color(red: 0.96, green: 0.36, blue: 0.48).opacity(0.72),
                            Color(red: 0.26, green: 0.20, blue: 0.24).opacity(0.44)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.12),
                        startRadius: 8,
                        endRadius: 175
                    )
                )
                shape.fill(
                    RadialGradient(
                        colors: [Color(red: 1.00, green: 0.62, blue: 0.78).opacity(0.32), .clear],
                        center: UnitPoint(x: 0.80, y: 0.88),
                        startRadius: 4,
                        endRadius: 110
                    )
                )
            }
        case .cobalt:
            ZStack {
                shape.fill(Color(red: 0.20, green: 0.25, blue: 0.42).opacity(0.78))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 0.30, green: 0.38, blue: 0.68).opacity(0.92),
                            Color(red: 0.46, green: 0.52, blue: 0.76).opacity(0.68),
                            Color(red: 0.68, green: 0.74, blue: 0.88).opacity(0.50)
                        ],
                        center: UnitPoint(x: 0.46, y: 0.18),
                        startRadius: 8,
                        endRadius: 180
                    )
                )
            }
        case .slate:
            ZStack {
                shape.fill(Color(red: 0.18, green: 0.22, blue: 0.30).opacity(0.78))
                shape.fill(
                    RadialGradient(
                        colors: [
                            Color(red: 0.44, green: 0.52, blue: 0.64).opacity(0.68),
                            Color(red: 0.20, green: 0.25, blue: 0.33).opacity(0.52)
                        ],
                        center: UnitPoint(x: 0.50, y: 0.14),
                        startRadius: 6,
                        endRadius: 175
                    )
                )
            }
        }
    }
}

/// Iridescent frosted optical squircle tile with luminous inner glow and thick milky-white frosted rim.
private struct OpticalTileGlassModifier: ViewModifier {
    let radius: CGFloat
    let palette: OpticalTilePalette

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    OpticalPaletteFill(shape: shape, palette: palette)
                    shape.fill(
                        LinearGradient(
                            colors: [Color.white.opacity(0.18), .clear, Color.white.opacity(0.10)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    OpticalMilkyRimOverlay(radius: radius, intensity: 1.08)
                }
                .shadow(color: Color(red: 0.05, green: 0.09, blue: 0.16).opacity(0.18), radius: 20, y: 10)
            }
    }
}

/// Iridescent frosted optical capsule tile (horizontal stadium pill) with thick milky-white frosted rim.
private struct OpticalCapsuleTileModifier: ViewModifier {
    let palette: OpticalTilePalette

    func body(content: Content) -> some View {
        let shape = Capsule()
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    OpticalPaletteFill(shape: shape, palette: palette)
                    shape.fill(
                        LinearGradient(
                            colors: [Color.white.opacity(0.18), .clear, Color.white.opacity(0.10)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    OpticalCapsuleMilkyRimOverlay(intensity: 1.08)
                }
                .shadow(color: Color(red: 0.05, green: 0.09, blue: 0.16).opacity(0.18), radius: 18, y: 9)
            }
    }
}

/// Crisp glowing 5×7 LED dot-matrix numeral view for battery percentage & notification counts.
struct OpticalDotMatrixText: View {
    let text: String
    var dotSize: CGFloat = 4.4
    var spacing: CGFloat = 1.6
    var charGap: CGFloat = 5.5

    private static let glyphs: [Character: [UInt8]] = [
        "0": [0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110],
        "1": [0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110],
        "2": [0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111],
        "3": [0b01110, 0b10001, 0b00001, 0b00110, 0b00001, 0b10001, 0b01110],
        "4": [0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010],
        "5": [0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110],
        "6": [0b00110, 0b01000, 0b10000, 0b11110, 0b10001, 0b10001, 0b01110],
        "7": [0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000],
        "8": [0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110],
        "9": [0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100],
        ".": [0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b01100, 0b01100],
        "-": [0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000],
        "—": [0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000],
        "%": [0b11001, 0b11010, 0b00100, 0b01000, 0b10011, 0b00011, 0b00000]
    ]

    private func columns(for ch: Character) -> Int {
        ch == "." ? 2 : 5
    }

    private var totalWidth: CGFloat {
        let step = dotSize + spacing
        var width: CGFloat = 0
        for (idx, ch) in text.enumerated() {
            let cols = CGFloat(columns(for: ch))
            width += cols * step - spacing
            if idx + 1 < text.count { width += charGap }
        }
        return max(dotSize, width)
    }

    private var totalHeight: CGFloat {
        7 * (dotSize + spacing) - spacing
    }

    var body: some View {
        Canvas { context, _ in
            let step = dotSize + spacing
            var cursorX: CGFloat = 0
            for (idx, ch) in text.enumerated() {
                let rows = Self.glyphs[ch] ?? Self.glyphs["—"]!
                let cols = columns(for: ch)
                for r in 0..<7 {
                    let rowMask = rows[r]
                    for c in 0..<cols {
                        let bitShift = (ch == "." ? (3 - c) : (4 - c))
                        guard ((rowMask >> bitShift) & 1) == 1 else { continue }
                        let cx = cursorX + CGFloat(c) * step + dotSize * 0.5
                        let cy = CGFloat(r) * step + dotSize * 0.5

                        // Soft luminous LED bloom
                        let haloR = dotSize * 1.15
                        let haloRect = CGRect(x: cx - haloR, y: cy - haloR, width: haloR * 2, height: haloR * 2)
                        context.fill(Path(ellipseIn: haloRect), with: .color(.white.opacity(0.24)))

                        // Crisp glowing pixel core
                        let coreR = dotSize * 0.48
                        let coreRect = CGRect(x: cx - coreR, y: cy - coreR, width: coreR * 2, height: coreR * 2)
                        context.fill(Path(ellipseIn: coreRect), with: .color(.white.opacity(0.96)))
                    }
                }
                cursorX += CGFloat(cols) * step - spacing
                if idx + 1 < text.count { cursorX += charGap }
            }
        }
        .frame(width: totalWidth, height: totalHeight)
        .accessibilityLabel(text)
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
                                : [Color.white.opacity(0.84), Color(red: 0.93, green: 0.96, blue: 0.99).opacity(0.60)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    shape.strokeBorder(
                        LinearGradient(
                            colors: dark
                                ? [Color.white.opacity(0.38), Color.white.opacity(0.14), Color.white.opacity(0.28)]
                                : [Color.white.opacity(0.98), Color.white.opacity(0.58), Color.white.opacity(0.88)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(
                    color: Color.black.opacity(dark ? 0.52 : 0.14),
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
                                : [Color.white.opacity(0.78), Color.white.opacity(0.46)],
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
                                : [Color.white.opacity(0.95), Color.white.opacity(0.38), Color.white.opacity(0.76)],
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
                                ? [Color.white.opacity(0.16), Color.white.opacity(0.04)]
                                : [Color.white.opacity(0.84), Color.white.opacity(0.50)],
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
                                : [Color.white.opacity(0.96), Color.white.opacity(0.46), Color.white.opacity(0.78)],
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
    func opticalHeroGlass(radius: CGFloat = 36, theme: OpticalHeroTheme = .ocean) -> some View {
        modifier(OpticalHeroGlassModifier(radius: radius, theme: theme))
    }

    func opticalTileGlass(radius: CGFloat = 34, palette: OpticalTilePalette) -> some View {
        modifier(OpticalTileGlassModifier(radius: radius, palette: palette))
    }

    func opticalCapsuleTile(palette: OpticalTilePalette) -> some View {
        modifier(OpticalCapsuleTileModifier(palette: palette))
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

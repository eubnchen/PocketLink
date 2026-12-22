import SwiftUI
import UIKit

/// Interactive 4-step walkthrough teaching Floating Home Ball gestures,
/// styled with iOS 27 Liquid Glass cards and live looping gesture animations.
struct HomeBallGuideOverlay: View {
    let haptics: Bool
    let onFinish: () -> Void

    @Environment(\.appEnglish) private var isEn
    @State private var step = 0
    @State private var animateTick = false

    private struct GuideStep {
        let badge: String
        let title: String
        let detail: String
        let tip: String
    }

    private var steps: [GuideStep] {
        if isEn {
            return [
                GuideStep(
                    badge: "Step 1 / 4",
                    title: "Single Tap · Android Home",
                    detail: "Tap the floating button once to return to the Android Home screen without reaching for the bottom edge.",
                    tip: "Tip: Touching anywhere outside the button controls Android directly."
                ),
                GuideStep(
                    badge: "Step 2 / 4",
                    title: "Double Tap · Recent Apps",
                    detail: "Double-tap quickly to open Android's app switcher and jump between apps effortlessly.",
                    tip: "Tip: Fast double-tap response feels crisp and immediate."
                ),
                GuideStep(
                    badge: "Step 3 / 4",
                    title: "Pull Up · Quick Control Panel",
                    detail: "Slide upward directly on the button to open the Quick Panel for native keyboard, screen-off control, quality, and tools.",
                    tip: "Tip: You can also switch to Full-Touchscreen Gestures in Settings."
                ),
                GuideStep(
                    badge: "Step 4 / 4",
                    title: "Hold & Drag · Snap to Any Edge",
                    detail: "Hold for 0.4s until haptic feedback, then drag anywhere along either side edge; it auto-dims after 2.5s idle.",
                    tip: "Tip: Your docked height is saved across orientations and keyboard popups."
                )
            ]
        }
        return [
            GuideStep(
                badge: "步骤 1 / 4",
                title: "单击圆点 · 返回安卓桌面",
                detail: "轻点一次悬浮圆点，立即模拟安卓 Home 键回到主屏幕，无需伸手去划底部导航条。",
                tip: "提示：点圆点以外的任意区域都会直接操控安卓画面。"
            ),
            GuideStep(
                badge: "步骤 2 / 4",
                title: "双击圆点 · 打开多任务切换",
                detail: "快速连续轻点两下悬浮圆点，一键呼出安卓最近任务列表，方便在微信、浏览器间切换。",
                tip: "提示：与单击间隔极短，手感接近实体 Home 键。"
            ),
            GuideStep(
                badge: "步骤 3 / 4",
                title: "直接上拉 · 呼出远控快捷面板",
                detail: "手指放在悬浮圆点上直接向上推，即可弹出快捷面板，一键使用原机键盘、息屏控机、画质与更多工具。",
                tip: "提示：也可在设置中切换为无 Home 键的全触屏手势模式。"
            ),
            GuideStep(
                badge: "步骤 4 / 4",
                title: "长按拖动 · 自由贴边不遮挡",
                detail: "按住悬浮圆点约 0.4 秒感受到震动后，即可任意拖到屏幕左右边缘合适高度，静置 2.5 秒自动半隐贴边。",
                tip: "提示：圆点位置会自动记住，横竖屏与弹出键盘都不会跑偏。"
            )
        ]
    }

    var body: some View {
        let current = steps[step]
        ZStack {
            Color.black.opacity(0.68)
                .ignoresSafeArea()
                .background(.ultraThinMaterial.opacity(0.55))
                .onTapGesture { }

            VStack(spacing: 18) {
                HStack {
                    Text(current.badge)
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.white.opacity(0.9))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(.white.opacity(0.14), in: Capsule())
                    Spacer()
                    Button(L("跳过", "Skip", en: isEn)) {
                        feedback()
                        onFinish()
                    }
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.white.opacity(0.84))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(.white.opacity(0.12), in: Capsule())
                }

                gestureStage(for: step)
                    .frame(height: 176)
                    .frame(maxWidth: .infinity)
                    .background(
                        RoundedRectangle(cornerRadius: 24, style: .continuous)
                            .fill(
                                LinearGradient(
                                    colors: [
                                        Color(red: 0.08, green: 0.14, blue: 0.26).opacity(0.92),
                                        Color(red: 0.06, green: 0.10, blue: 0.18).opacity(0.92)
                                    ],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 24, style: .continuous)
                                    .strokeBorder(.white.opacity(0.22), lineWidth: 1)
                            )
                    )
                    .clipped()

                VStack(alignment: .leading, spacing: 8) {
                    Text(current.title)
                        .font(.title3.weight(.bold))
                        .foregroundStyle(.white)
                    Text(current.detail)
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.84))
                        .fixedSize(horizontal: false, vertical: true)
                    HStack(spacing: 6) {
                        Image(systemName: "sparkles")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(DashboardInk.green)
                        Text(current.tip)
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.66))
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .padding(.top, 2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                HStack(spacing: 6) {
                    ForEach(0..<steps.count, id: \.self) { index in
                        Capsule()
                            .fill(index == step ? DashboardInk.green : Color.white.opacity(0.24))
                            .frame(width: index == step ? 24 : 7, height: 6)
                    }
                }
                .animation(.spring(response: 0.3, dampingFraction: 0.8), value: step)

                HStack(spacing: 10) {
                    if step > 0 {
                        Button {
                            feedback()
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) {
                                step -= 1
                            }
                        } label: {
                            Text(L("上一步", "Back", en: isEn))
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity, minHeight: 48)
                                .background(.white.opacity(0.14), in: Capsule())
                                .overlay(Capsule().strokeBorder(.white.opacity(0.24), lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }

                    Button {
                        feedback()
                        if step + 1 < steps.count {
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) {
                                step += 1
                            }
                        } else {
                            onFinish()
                        }
                    } label: {
                        Text(step + 1 < steps.count ? L("下一步", "Next", en: isEn) : L("我知道了", "Got It", en: isEn))
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(Color(red: 0.04, green: 0.14, blue: 0.09))
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .background(
                                LinearGradient(
                                    colors: [Color(red: 0.60, green: 1.00, blue: 0.84), DashboardInk.green],
                                    startPoint: .top,
                                    endPoint: .bottom
                                ),
                                in: Capsule()
                            )
                            .overlay(Capsule().strokeBorder(.white.opacity(0.65), lineWidth: 1))
                            .shadow(color: DashboardInk.green.opacity(0.38), radius: 12, y: 5)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(20)
            .frame(maxWidth: 380)
            .background {
                let shape = RoundedRectangle(cornerRadius: 34, style: .continuous)
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(Color.black.opacity(0.45))
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [.white.opacity(0.42), .white.opacity(0.10), .white.opacity(0.24)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
                }
                .shadow(color: .black.opacity(0.48), radius: 28, y: 14)
            }
            .padding(.horizontal, 20)
            .gesture(
                DragGesture(minimumDistance: 36)
                    .onEnded { value in
                        if value.translation.width < -36, step + 1 < steps.count {
                            feedback()
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) { step += 1 }
                        } else if value.translation.width > 36, step > 0 {
                            feedback()
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) { step -= 1 }
                        }
                    }
            )
        }
        .environment(\.colorScheme, .dark)
        .onAppear { restartLoop() }
        .onChange(of: step) { _, _ in restartLoop() }
    }

    private func restartLoop() {
        animateTick = false
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
            withAnimation(.easeInOut(duration: 1.35).repeatForever(autoreverses: step == 3)) {
                animateTick = true
            }
        }
    }

    @ViewBuilder
    private func gestureStage(for index: Int) -> some View {
        ZStack {
            // Subtle ambient glow
            Circle()
                .fill(
                    RadialGradient(
                        colors: [DashboardInk.cyan.opacity(0.28), .clear],
                        center: .center,
                        startRadius: 6,
                        endRadius: 90
                    )
                )
                .frame(width: 180, height: 180)

            switch index {
            case 0:
                // Single tap ripple
                ZStack {
                    Circle()
                        .strokeBorder(DashboardInk.green.opacity(animateTick ? 0.0 : 0.78), lineWidth: 2.5)
                        .frame(width: animateTick ? 112 : 46, height: animateTick ? 112 : 46)
                    demoOrb
                        .scaleEffect(animateTick ? 0.92 : 1.04)
                    Image(systemName: "hand.tap.fill")
                        .font(.system(size: 24))
                        .foregroundStyle(.white)
                        .shadow(color: .black.opacity(0.4), radius: 4, y: 2)
                        .offset(x: 22, y: animateTick ? 24 : 32)
                }

            case 1:
                // Double tap dual concentric rings
                ZStack {
                    Circle()
                        .strokeBorder(DashboardInk.cyan.opacity(animateTick ? 0.0 : 0.85), lineWidth: 2)
                        .frame(width: animateTick ? 124 : 48, height: animateTick ? 124 : 48)
                    Circle()
                        .strokeBorder(DashboardInk.green.opacity(animateTick ? 0.0 : 0.9), lineWidth: 2.5)
                        .frame(width: animateTick ? 88 : 44, height: animateTick ? 88 : 44)
                    demoOrb
                    Text("×2")
                        .font(.caption.weight(.bold).monospacedDigit())
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(DashboardInk.cyan.opacity(0.85), in: Capsule())
                        .offset(x: 34, y: -24)
                        .scaleEffect(animateTick ? 1.12 : 0.92)
                }

            case 2:
                // Pull upward beam + rising sheet hint
                ZStack {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(.white.opacity(animateTick ? 0.20 : 0.05))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .strokeBorder(.white.opacity(0.28), lineWidth: 1)
                        )
                        .frame(width: 148, height: 42)
                        .overlay {
                            HStack(spacing: 14) {
                                Image(systemName: "keyboard")
                                Image(systemName: "moon.fill")
                                Image(systemName: "sparkles.tv")
                            }
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.9))
                        }
                        .offset(y: animateTick ? -48 : -24)
                        .opacity(animateTick ? 1 : 0.25)

                    VStack(spacing: 4) {
                        Image(systemName: "chevron.up")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(DashboardInk.green.opacity(animateTick ? 1 : 0.35))
                        Image(systemName: "chevron.up")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(DashboardInk.green.opacity(animateTick ? 0.6 : 0.15))
                    }
                    .offset(y: animateTick ? -8 : 10)

                    demoOrb
                        .offset(y: animateTick ? 24 : 46)
                }

            default:
                // Hold and drag across screen edges
                ZStack {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .strokeBorder(.white.opacity(0.18), style: StrokeStyle(lineWidth: 1, dash: [5, 5]))
                        .frame(width: 210, height: 112)
                    Circle()
                        .strokeBorder(DashboardInk.amber.opacity(0.82), lineWidth: 2.5)
                        .frame(width: 58, height: 58)
                        .offset(x: animateTick ? 76 : -76, y: animateTick ? -18 : 18)
                    demoOrb
                        .scaleEffect(1.08)
                        .offset(x: animateTick ? 76 : -76, y: animateTick ? -18 : 18)
                }
            }
        }
    }

    private var demoOrb: some View {
        ZStack {
            Circle()
                .fill(.ultraThinMaterial)
                .overlay(
                    Circle().fill(
                        LinearGradient(
                            colors: [.white.opacity(0.32), .white.opacity(0.06)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                )
                .overlay(
                    Circle().strokeBorder(
                        LinearGradient(
                            colors: [.white.opacity(0.82), DashboardInk.cyan.opacity(0.42), .white.opacity(0.30)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1.4
                    )
                )
                .overlay {
                    Circle().fill(.white.opacity(0.28)).frame(width: 26, height: 26)
                    Circle().fill(.white.opacity(0.95)).frame(width: 16, height: 16)
                }
                .frame(width: 46, height: 46)
                .shadow(color: DashboardInk.cyan.opacity(0.30), radius: 10, y: 4)
        }
    }

    private func feedback() {
        if haptics {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
    }
}

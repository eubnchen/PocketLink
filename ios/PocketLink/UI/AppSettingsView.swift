import SwiftUI

struct AppSettingsView: View {
    @ObservedObject var settings: AppSettingsStore
    var embedded: Bool = false

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize

    @State private var verificationTask: Task<Void, Never>?
    @State private var validationFailed = false
    @State private var protectionUpdated = false
    @State private var showHomeGuide = false

    var body: some View {
        Group {
            if embedded {
                settingsScrollBody
            } else {
                NavigationStack {
                    settingsScrollBody
                        .background { DashboardBackdrop() }
                        .navigationTitle("设置")
                        .navigationBarTitleDisplayMode(.inline)
                        .toolbar {
                            ToolbarItem(placement: .confirmationAction) {
                                Button("完成") { dismiss() }
                                    .tint(.primary)
                            }
                        }
                }
            }
        }
        .fullScreenCover(isPresented: $showHomeGuide) {
            HomeBallGuideOverlay(haptics: settings.hapticFeedbackEnabled) {
                showHomeGuide = false
            }
            .background(Color.black.ignoresSafeArea())
        }
        .onDisappear {
            verificationTask?.cancel()
            verificationTask = nil
        }
    }

    private var settingsScrollBody: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                accessSettings
                section("视频与清晰度", symbol: "rectangle.inset.filled") {
                    Text("默认画面质量").font(.headline)
                    qualityOptions
                    Toggle("弱网时自动调整画质", isOn: $settings.adaptiveVideo)
                    hint("网络持续拥堵时暂时降低画质，稳定后逐档恢复。你选择的画质是上限，可在远控快捷菜单中调整。")
                }
                section("操控与交互", symbol: "hand.tap") {
                    Text("远控操控栏风格").font(.headline)
                    ForEach(RemoteHudStyle.allCases) { style in
                        Button { settings.hudStyle = style } label: {
                            HStack(spacing: 9) {
                                Image(systemName: style == .floatingBall ? "circle.circle" : "dock.rectangle")
                                Text(style.displayName)
                                Spacer(minLength: 0)
                                Image(systemName: settings.hudStyle == style ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(settings.hudStyle == style ? DashboardInk.green : .gray)
                            }
                            .font(.subheadline)
                            .frame(minHeight: 34)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(settings.hudStyle == style ? .isSelected : [])
                    }
                    if settings.hudStyle == .floatingBall {
                        Divider().overlay(.primary.opacity(0.10))
                        Text("悬浮 Home 键形态").font(.subheadline.weight(.semibold))
                        ballAppearanceOptions
                        hint("静置 2.5 秒自动半隐贴边，轻触即时唤醒，上拉呼出远控快捷面板。")
                        Button {
                            showHomeGuide = true
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "hand.tap")
                                    .foregroundStyle(DashboardInk.cyan)
                                Text("查看悬浮 Home 键操作引导")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption.bold())
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                            .background(.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                    Divider().overlay(.primary.opacity(0.10))
                    Toggle("自动同步安卓剪贴板到 iPhone", isOn: $settings.autoCopyRemoteClipboard)
                    hint("关闭「自动同步剪贴板」时，收到手机复制的内容会在顶部轻提示，点击后再写入 iPhone 剪贴板，避免频繁弹出系统粘贴横幅。")
                    Toggle("远控期间保持 iPhone 常亮", isOn: $settings.keepScreenAwake)
                    Toggle("按键触感震动反馈", isOn: $settings.hapticFeedbackEnabled)
                }
                section("连接与安全特性", symbol: "checkmark.shield") {
                    Label("不占用 iOS 系统 VPN，可与代理工具长期共存", systemImage: "network")
                    Label("同 Wi-Fi 自动局域网 P2P 直连，跨网回落 Cloudflare TURN", systemImage: "bolt.horizontal.circle")
                    Label("配对密钥仅存于本机 iOS 钥匙串，信令全程端到端加密", systemImage: "lock.shield")
                }
                section("关于", symbol: "info.circle") {
                    HStack {
                        Text("版本")
                        Spacer()
                        Text("PocketLink v" + (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "–"))
                            .font(.subheadline.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, embedded ? 8 : 18)
            .padding(.bottom, embedded ? 114 : 28)
            .frame(maxWidth: 580)
            .frame(maxWidth: .infinity)
        }
    }

    private func section<Content: View>(_ title: String, symbol: String,
                                         @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(title, systemImage: symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 6)
            VStack(alignment: .leading, spacing: 14) { content() }
                .font(.subheadline)
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .tint(DashboardInk.green)
                .padding(18)
                .liquidGlass(radius: 30)
        }
    }

    private var accessSettings: some View {
        section("远控与隐私", symbol: "lock.shield") {
            if settings.needsProtectionReview {
                Label("旧版连接保护已开启", systemImage: "lock.fill").font(.headline)
                hint("切换后，已配对的安卓手机解锁时可直接连接。请先用\(ControlAccess.name)确认这次设置变更。取消会保留原保护，不会发起连接。")
                Button("改为仅锁屏时验证", action: switchToLockCheck)
                    .buttonStyle(.borderedProminent)
                    .tint(DashboardInk.ink)
                    .disabled(verificationTask != nil)
                if verificationTask != nil {
                    ProgressView("正在确认设置…").font(.caption)
                } else if validationFailed {
                    Label("未完成验证，已保留原保护。", systemImage: "info.circle")
                        .font(.caption).foregroundStyle(.orange)
                }
            } else {
                if protectionUpdated {
                    Label("已更新。返回设备页后，轻点即可连接。", systemImage: "checkmark.circle.fill")
                        .font(.subheadline)
                }
                Toggle("仅在安卓锁屏时使用\(ControlAccess.name)", isOn: $settings.checkAndroidLock)
                if settings.checkAndroidLock {
                    hint("已解锁的手机可直接连接。安卓连续两次确认锁屏后，才会请求验证。自动重连不会重复验证。")
                } else {
                    hint("连接后不自动验证。需要时可在设备菜单中选择「锁屏时验证并唤醒」。")
                }
            }
            hint("安卓端在「设置 → 自动解锁」加密存入本机锁屏密码并开启后，仅在安卓锁屏时通过 iPhone \(ControlAccess.name)验证即可自动解锁；每次连接最多尝试一次，失败即停止避免锁机。")
            Divider().overlay(.primary.opacity(0.10))
            Toggle("黑屏前画面参考", isOn: $settings.enableFrameReference)
            hint("检测到黑屏就会暂停远程输入。开启此选项后，才会在内存中暂留黑屏前的只读缩略图，最多保留 30 秒。")
        }
    }

    private func switchToLockCheck() {
        guard verificationTask == nil, settings.needsProtectionReview else { return }
        validationFailed = false
        verificationTask = Task { @MainActor in
            let success = await settings.switchToLockCheck()
            guard !Task.isCancelled else { return }
            verificationTask = nil
            validationFailed = !success
            protectionUpdated = success
        }
    }

    private var ballAppearanceOptions: some View {
        HStack(spacing: 10) {
            ForEach(FloatingBallAppearance.allCases) { option in
                let selected = settings.ballAppearance == option
                Button {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                        settings.ballAppearance = option
                    }
                } label: {
                    HStack(spacing: 7) {
                        Image(systemName: option.symbol)
                            .font(.subheadline.weight(.semibold))
                        Text(option.title)
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                    .foregroundStyle(selected ? Color(red: 0.04, green: 0.16, blue: 0.10) : .primary)
                    .padding(.horizontal, 10)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background {
                        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
                        if selected {
                            shape.fill(
                                LinearGradient(
                                    colors: [Color(red: 0.62, green: 1.0, blue: 0.85), DashboardInk.green],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )
                            .overlay(shape.strokeBorder(.white.opacity(0.72), lineWidth: 1))
                            .shadow(color: DashboardInk.green.opacity(0.30), radius: 8, y: 4)
                        } else {
                            shape.fill(.primary.opacity(0.06))
                                .overlay(shape.strokeBorder(.white.opacity(0.16), lineWidth: 0.75))
                        }
                    }
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
    }

    private var qualityOptions: some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 8),
                            count: textSize.isAccessibilitySize ? 1 : 2)
        return LazyVGrid(columns: columns, spacing: 8) {
            ForEach(Array(VideoQualityPreset.presets.enumerated()), id: \.offset) { index, preset in
                let selected = index == settings.defaultQualityIndex
                Button { settings.defaultQualityIndex = index } label: {
                    Text(preset.label)
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .minimumScaleFactor(0.83)
                        .multilineTextAlignment(.center)
                        .foregroundStyle(selected ? Color(red: 0.04, green: 0.16, blue: 0.10) : .primary)
                        .padding(.horizontal, 6)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background {
                            let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
                            if selected {
                                shape.fill(
                                    LinearGradient(
                                        colors: [Color(red: 0.62, green: 1.0, blue: 0.85), DashboardInk.green],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    )
                                )
                                .overlay(shape.strokeBorder(.white.opacity(0.72), lineWidth: 1))
                                .shadow(color: DashboardInk.green.opacity(0.32), radius: 8, y: 4)
                            } else {
                                shape.fill(.primary.opacity(0.06))
                                    .overlay(shape.strokeBorder(.white.opacity(0.16), lineWidth: 0.75))
                            }
                        }
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
    }

    private func hint(_ text: String) -> some View {
        Text(text)
            .font(.caption)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

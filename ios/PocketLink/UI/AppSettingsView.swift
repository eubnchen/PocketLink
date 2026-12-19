import SwiftUI

struct AppSettingsView: View {
    @ObservedObject var settings: AppSettingsStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize

    @State private var verificationTask: Task<Void, Never>?
    @State private var validationFailed = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 26) {
                    section("视频与清晰度", symbol: "rectangle.inset.filled") {
                        Text("默认画面质量").font(.headline)
                        qualityOptions
                        hint("进入远控后也可随时在快捷菜单中动态切换画质，无需重新配对。")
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
                            hint("单击回到安卓桌面，双击查看多任务。直接上拉圆点打开菜单。按住约 0.4 秒后拖动，松手自动贴边。")
                        }
                        Divider().overlay(Color.black.opacity(0.11))
                        Toggle("自动同步安卓剪贴板到 iPhone", isOn: $settings.autoCopyRemoteClipboard)
                        hint("关闭「自动同步剪贴板」时，收到手机复制的内容会在顶部轻提示，点击后再写入 iPhone 剪贴板，避免频繁弹出系统粘贴横幅。")
                        Toggle("远控期间保持 iPhone 常亮", isOn: $settings.keepScreenAwake)
                        Toggle("按键触感震动反馈", isOn: $settings.hapticFeedbackEnabled)
                    }
                    accessSettings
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
                                .foregroundStyle(DashboardInk.graphite)
                        }
                    }
                }
                .padding(18)
                .frame(maxWidth: 580)
                .frame(maxWidth: .infinity)
            }
            .background { DashboardBackdrop() }
            .onDisappear {
                verificationTask?.cancel()
                verificationTask = nil
            }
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

    private func section<Content: View>(_ title: String, symbol: String,
                                         @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(title, systemImage: symbol)
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 5)
            VStack(alignment: .leading, spacing: 14) { content() }
                .font(.subheadline)
                .frame(maxWidth: .infinity, alignment: .leading)
                .tint(DashboardInk.green)
                .environment(\.colorScheme, .light)
                .padding(18)
                .dashboardPaper()
        }
    }

    private var accessSettings: some View {
        section("远控与隐私", symbol: "lock.shield") {
            Picker("\(ControlAccess.name)验证时机", selection: Binding(
                get: { settings.biometricMode },
                set: requestBiometricChange
            )) {
                ForEach(BiometricMode.allCases, id: \.self) { mode in
                    Text(mode.rawValue).tag(mode)
                }
            }
            .pickerStyle(.menu)
            .disabled(verificationTask != nil)
            if verificationTask != nil {
                ProgressView("正在确认设置…").font(.caption)
            } else if validationFailed {
                Label("未完成验证，原设置保持不变。", systemImage: "info.circle")
                    .font(.caption).foregroundStyle(.orange)
            }
            switch settings.biometricMode {
            case .whenLocked:
                hint("连接后，只有安卓明确要求密码或指纹时才弹出本机验证。安卓已解锁时直接进入远控。")
            case .always:
                hint("每次连接前先验证 iPhone 身份。想在看到安卓锁屏后再验证，请选择「仅安卓要求解锁时」。")
                Toggle("验证后自动唤醒锁屏", isOn: $settings.wakeAfterBiometrics)
            case .manual:
                hint("连接时不自动验证或唤醒。需要时可在设备菜单中选择「锁屏时验证并唤醒」。")
            }
            hint("面容或指纹验证只授权本次远控唤醒，不会代填安卓 PIN。若安卓仍要求验证，请在手机上完成。")
            Divider().overlay(Color.black.opacity(0.11))
            Toggle("黑屏前画面参考", isOn: $settings.enableFrameReference)
            hint("连接期间仅在内存中暂留约一秒前的可见画面缩略图。黑屏时可查看，30 秒后自动清除。旧画面无法点击，请勿据此输入密码或付款。")
        }
    }

    private func requestBiometricChange(_ mode: BiometricMode) {
        guard verificationTask == nil, mode != settings.biometricMode else { return }
        validationFailed = false
        verificationTask = Task { @MainActor in
            let success = await settings.setBiometricMode(mode)
            guard !Task.isCancelled else { return }
            verificationTask = nil
            validationFailed = !success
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
                        .foregroundStyle(selected ? Color.white : DashboardInk.ink)
                        .padding(.horizontal, 4)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(selected ? DashboardInk.ink : .black.opacity(0.05),
                                    in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
    }

    private func hint(_ text: String) -> some View {
        Text(text)
            .font(.caption)
            .foregroundStyle(DashboardInk.graphite)
            .fixedSize(horizontal: false, vertical: true)
    }
}

import PocketLinkCore
import SwiftUI

struct AppSettingsView: View {
    @ObservedObject var settings: AppSettingsStore
    var deviceStore: PairedDeviceStore? = nil
    var embedded: Bool = false

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.appEnglish) private var isEn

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
                        .navigationTitle(L("设置", "Settings", en: isEn))
                        .navigationBarTitleDisplayMode(.inline)
                        .toolbar {
                            ToolbarItem(placement: .confirmationAction) {
                                Button(L("完成", "Done", en: isEn)) { dismiss() }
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
            .environment(\.appEnglish, settings.isEnglish)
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
                appearanceAndLanguageSection
                if let deviceStore {
                    PairedDeviceOrderSection(store: deviceStore)
                }
                accessSettings
                section(L("视频与清晰度", "Video & Quality", en: isEn), symbol: "rectangle.inset.filled") {
                    Text(L("默认画面质量", "Default Stream Quality", en: isEn)).font(.headline)
                    qualityOptions
                    Toggle(L("弱网时自动调整画质", "Adaptive Quality on Slow Networks", en: isEn), isOn: $settings.adaptiveVideo)
                    hint(L("网络持续拥堵时暂时降低画质，稳定后逐档恢复。你选择的画质是上限，可在远控快捷菜单中调整。",
                           "Temporarily steps down bitrate during network congestion and recovers automatically. Your choice sets the ceiling.", en: isEn))
                }
                section(L("操控与交互", "Controls & Interaction", en: isEn), symbol: "hand.tap") {
                    Text(L("远控操控栏风格", "Remote Control Mode", en: isEn)).font(.headline)
                    ForEach(RemoteHudStyle.allCases) { style in
                        Button { settings.hudStyle = style } label: {
                            HStack(spacing: 9) {
                                Image(systemName: style.symbol)
                                Text(style.displayName(en: isEn))
                                Spacer(minLength: 0)
                                Image(systemName: settings.hudStyle == style ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(settings.hudStyle == style ? DashboardInk.green : .gray)
                            }
                            .font(.subheadline)
                            .frame(minHeight: 36)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(settings.hudStyle == style ? .isSelected : [])
                    }
                    if settings.hudStyle == .fullTouch {
                        hint(L("无悬浮 Home 键，直接使用安卓原生手势（底部上滑回桌面、上滑停顿多任务、左右侧滑返回）。系统边缘手势已延迟保护：需连续上滑两次才退出 PocketLink，避免误退；三指轻点屏幕或双击顶部居中可呼出远控快捷面板。",
                               "Zero on-screen buttons—use native Android gestures (bottom swipe up for Home, hold for Recents, side swipe for Back). iOS system edge gestures are deferred so exiting PocketLink requires swiping up twice; 3-finger tap anywhere or double-tap top center opens the Quick Panel.", en: isEn))
                    }
                    if settings.hudStyle == .floatingBall {
                        Divider().overlay(.primary.opacity(0.10))
                        Text(L("悬浮 Home 键形态", "Floating Home Button Style", en: isEn)).font(.subheadline.weight(.semibold))
                        ballAppearanceOptions
                        hint(L("静置 2.5 秒自动半隐贴边，轻触即时唤醒，上拉呼出远控快捷面板。",
                               "Auto-dims and tucks gently after 2.5s idle; tap to wake, pull up to open the Quick Panel.", en: isEn))
                        Button {
                            showHomeGuide = true
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "hand.tap")
                                    .foregroundStyle(DashboardInk.cyan)
                                Text(L("查看悬浮 Home 键操作引导", "Floating Home Button Guide", en: isEn))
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
                    Toggle(L("自动同步安卓剪贴板到 iPhone", "Auto-Copy Android Clipboard", en: isEn), isOn: $settings.autoCopyRemoteClipboard)
                    hint(L("关闭「自动同步剪贴板」时，收到手机复制的内容会在顶部轻提示，点击后再写入 iPhone 剪贴板，避免频繁弹出系统粘贴横幅。",
                           "When disabled, remote clipboard updates appear as a subtle banner you can tap to copy manually.", en: isEn))
                    Toggle(L("远控期间保持 iPhone 常亮", "Keep iPhone Awake While Controlling", en: isEn), isOn: $settings.keepScreenAwake)
                    Toggle(L("按键触感震动反馈", "Haptic Feedback", en: isEn), isOn: $settings.hapticFeedbackEnabled)
                }
                section(L("连接与安全特性", "Security & Transport", en: isEn), symbol: "checkmark.shield") {
                    Label(L("不占用 iOS 系统 VPN，可与代理工具长期共存", "Does not occupy iOS VPN; coexists cleanly with proxies", en: isEn), systemImage: "network")
                    Label(L("同 Wi-Fi 自动局域网 P2P 直连，跨网回落 Cloudflare TURN", "Direct LAN P2P on same Wi-Fi, Cloudflare TURN fallback across networks", en: isEn), systemImage: "bolt.horizontal.circle")
                    Label(L("配对密钥仅存于本机 iOS 钥匙串，信令全程端到端加密", "Pairing keys stay in iOS Keychain with end-to-end encrypted signaling", en: isEn), systemImage: "lock.shield")
                }
                section(L("关于", "About", en: isEn), symbol: "info.circle") {
                    HStack {
                        Text(L("版本", "Version", en: isEn))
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

    private var appearanceAndLanguageSection: some View {
        section(L("外观与语言", "Appearance & Language", en: isEn), symbol: "paintbrush") {
            Text(L("深浅色主题", "Theme", en: isEn)).font(.subheadline.weight(.semibold))
            HStack(spacing: 8) {
                ForEach(AppThemeMode.allCases) { mode in
                    let selected = settings.themeMode == mode
                    Button {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                            settings.themeMode = mode
                        }
                    } label: {
                        HStack(spacing: 5) {
                            Image(systemName: mode.symbol)
                                .font(.caption.weight(.semibold))
                            Text(mode.title(en: isEn))
                                .font(.caption.weight(.semibold))
                                .lineLimit(1)
                                .minimumScaleFactor(0.76)
                        }
                        .foregroundStyle(selected ? Color(red: 0.04, green: 0.16, blue: 0.10) : .primary)
                        .padding(.horizontal, 8)
                        .frame(maxWidth: .infinity, minHeight: 42)
                        .background { selectableChipBackground(selected: selected) }
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }

            Divider().overlay(.primary.opacity(0.10))

            Text(L("界面语言", "Language", en: isEn)).font(.subheadline.weight(.semibold))
            HStack(spacing: 8) {
                ForEach(AppLanguageMode.allCases) { lang in
                    let selected = settings.languageMode == lang
                    Button {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                            settings.languageMode = lang
                        }
                    } label: {
                        Text(lang.title(en: isEn))
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.78)
                            .foregroundStyle(selected ? Color(red: 0.04, green: 0.16, blue: 0.10) : .primary)
                            .padding(.horizontal, 8)
                            .frame(maxWidth: .infinity, minHeight: 42)
                            .background { selectableChipBackground(selected: selected) }
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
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
        let bioName = ControlAccess.localizedName(en: isEn)
        return section(L("远控与隐私", "Access & Privacy", en: isEn), symbol: "lock.shield") {
            if settings.needsProtectionReview {
                Label(L("旧版连接保护已开启", "Legacy Protection Enabled", en: isEn), systemImage: "lock.fill").font(.headline)
                hint(L("切换后，已配对的安卓手机解锁时可直接连接。请先用\(bioName)确认这次设置变更。取消会保留原保护，不会发起连接。",
                       "Once switched, unlocked Android devices connect directly. Confirm this change with \(bioName).", en: isEn))
                Button(L("改为仅锁屏时验证", "Switch to Lock-Screen Only", en: isEn), action: switchToLockCheck)
                    .buttonStyle(.borderedProminent)
                    .tint(DashboardInk.ink)
                    .disabled(verificationTask != nil)
                if verificationTask != nil {
                    ProgressView(L("正在确认设置…", "Confirming…", en: isEn)).font(.caption)
                } else if validationFailed {
                    Label(L("未完成验证，已保留原保护。", "Verification cancelled; legacy protection kept.", en: isEn), systemImage: "info.circle")
                        .font(.caption).foregroundStyle(.orange)
                }
            } else {
                if protectionUpdated {
                    Label(L("已更新。返回设备页后，轻点即可连接。", "Updated. Return to Devices to connect.", en: isEn), systemImage: "checkmark.circle.fill")
                        .font(.subheadline)
                }
                Toggle(L("仅在安卓锁屏时使用\(bioName)", "Require \(bioName) Only When Locked", en: isEn), isOn: $settings.checkAndroidLock)
                if settings.checkAndroidLock {
                    hint(L("已解锁的手机可直接连接。安卓连续两次确认锁屏后，才会请求验证。自动重连不会重复验证。",
                           "Unlocked phones connect immediately. Verification is only prompted after Android confirms lock screen.", en: isEn))
                } else {
                    hint(L("连接后不自动验证。需要时可在设备菜单中选择「锁屏时验证并唤醒」。",
                           "No automatic verification on connect. Use the device menu when you need lock-screen unlock.", en: isEn))
                }
            }
            hint(L("安卓端在「设置 → 自动解锁」加密存入本机锁屏密码并开启后，仅在安卓锁屏时通过 iPhone \(bioName)验证即可自动解锁；每次连接最多尝试一次，失败即停止避免锁机。",
                   "Store your lock PIN encrypted on Android (Settings → Auto-Unlock) to unlock remotely via iPhone \(bioName) only when locked. Limited to one attempt per session.", en: isEn))
            Divider().overlay(.primary.opacity(0.10))
            Toggle(L("黑屏前画面参考", "Pre-Blackout Frame Reference", en: isEn), isOn: $settings.enableFrameReference)
            hint(L("检测到黑屏就会暂停远程输入。开启此选项后，才会在内存中暂留黑屏前的只读缩略图，最多保留 30 秒。",
                   "Remote input pauses on protected/black screens. When enabled, keeps a read-only in-memory thumbnail for up to 30 seconds.", en: isEn))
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
                        Text(option.title(en: isEn))
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                    .foregroundStyle(selected ? Color(red: 0.04, green: 0.16, blue: 0.10) : .primary)
                    .padding(.horizontal, 10)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background { selectableChipBackground(selected: selected) }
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
                    Text(preset.displayLabel(en: isEn))
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .minimumScaleFactor(0.83)
                        .multilineTextAlignment(.center)
                        .foregroundStyle(selected ? Color(red: 0.04, green: 0.16, blue: 0.10) : .primary)
                        .padding(.horizontal, 6)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background { selectableChipBackground(selected: selected) }
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
    }

    @ViewBuilder
    private func selectableChipBackground(selected: Bool) -> some View {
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

    private func hint(_ text: String) -> some View {
        Text(text)
            .font(.caption)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

private struct PairedDeviceOrderSection: View {
    @ObservedObject var store: PairedDeviceStore
    @Environment(\.appEnglish) private var isEn

    var body: some View {
        if !store.devices.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Label(L("主界面设备排序", "Home Device Order", en: isEn), systemImage: "arrow.up.arrow.down")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 6)

                VStack(alignment: .leading, spacing: 10) {
                    Text(L("调整已添加设备在首页从左到右的展示顺序；点亮 ★ 可指定任意位置（如正中）的设备为打开时的默认首屏。",
                           "Reorder paired devices left-to-right on the Home screen. Tap ★ to open directly on any slot (such as the center phone).", en: isEn))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)

                    ForEach(Array(store.devices.enumerated()), id: \.element.id) { idx, device in
                        let count = store.devices.count
                        let isDefault = store.isDefaultHome(id: device.id)
                        let posLabel = DeviceOrdering.positionLabel(index: idx, count: count, en: isEn)
                        let isCenter = count >= 3 && count % 2 == 1 && idx == DeviceOrdering.centerIndex(count: count)

                        HStack(spacing: 8) {
                            Text("\(idx + 1)")
                                .font(.caption.weight(.bold).monospacedDigit())
                                .foregroundStyle(isCenter ? DashboardInk.cyan : DashboardInk.green)
                                .frame(width: 24, height: 24)
                                .background((isCenter ? DashboardInk.cyan : DashboardInk.green).opacity(0.16), in: Circle())

                            VStack(alignment: .leading, spacing: 2) {
                                Text(device.name)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                if let posLabel {
                                    Text(posLabel)
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(isCenter ? DashboardInk.cyan : .secondary)
                                }
                            }

                            Spacer(minLength: 4)

                            HStack(spacing: 5) {
                                if count > 1 {
                                    Button {
                                        withAnimation(.spring(response: 0.25, dampingFraction: 0.80)) {
                                            store.toggleDefaultDevice(id: device.id)
                                        }
                                    } label: {
                                        Image(systemName: isDefault ? "star.fill" : "star")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(isDefault ? Color(red: 0.96, green: 0.72, blue: 0.12) : .secondary)
                                            .frame(width: 30, height: 30)
                                            .background(
                                                (isDefault ? Color(red: 1.0, green: 0.78, blue: 0.18).opacity(0.18) : Color.primary.opacity(0.06)),
                                                in: Circle()
                                            )
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel(
                                        isDefault
                                            ? L("取消 \(device.name) 默认首屏", "Unpin \(device.name)", en: isEn)
                                            : L("将 \(device.name) 设为默认首屏", "Pin \(device.name) as default", en: isEn)
                                    )
                                }

                                Button {
                                    withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                                        store.moveUp(id: device.id)
                                    }
                                } label: {
                                    Image(systemName: "chevron.up")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(idx > 0 ? Color.primary : Color.secondary.opacity(0.32))
                                        .frame(width: 30, height: 30)
                                        .background(.primary.opacity(0.06), in: Circle())
                                }
                                .buttonStyle(.plain)
                                .disabled(idx == 0)
                                .accessibilityLabel(L("上移 \(device.name)", "Move \(device.name) up", en: isEn))

                                Button {
                                    withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                                        store.moveDown(id: device.id)
                                    }
                                } label: {
                                    Image(systemName: "chevron.down")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(idx < store.devices.count - 1 ? Color.primary : Color.secondary.opacity(0.32))
                                        .frame(width: 30, height: 30)
                                        .background(.primary.opacity(0.06), in: Circle())
                                }
                                .buttonStyle(.plain)
                                .disabled(idx >= store.devices.count - 1)
                                .accessibilityLabel(L("下移 \(device.name)", "Move \(device.name) down", en: isEn))
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 9)
                        .background(.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    }
                }
                .padding(18)
                .frame(maxWidth: .infinity, alignment: .leading)
                .liquidGlass(radius: 26, elevated: false)
            }
        }
    }
}

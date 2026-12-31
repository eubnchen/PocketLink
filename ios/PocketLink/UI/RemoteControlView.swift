import PocketLinkCore
import SwiftUI
import UIKit

struct RemoteControlView: View {
    let device: PairedDevice
    @ObservedObject var settings: AppSettingsStore
    let checkLock: Bool
    let onExit: () -> Void

    @Environment(\.colorScheme) private var scheme
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var dynamicType
    @Environment(\.appEnglish) private var isEn

    @State private var sessionStarted = false
    @StateObject private var controller: WebRtcController
    @State private var streamStarted: Date?
    @State private var destinationAfterPanel: PanelDestination?
    @State private var showToolbar = true
    @State private var showFloatingMenu = false
    @State private var showMoreTools = false
    @State private var showHomeBallGuide = false
    @State private var showFullTouchHint = false
    @State private var exitingWithLock = false
    @State private var showTextBar = false
    @State private var liveKeyboardMode = true
    @State private var textDraft = ""
    @State private var showNotifications = false
    @State private var showQualityPicker = false
    @State private var showSettings = false
    @State private var showDiagnostics = false

    private var isFullTouch: Bool {
        settings.hudStyle == .fullTouch
    }

    init(
        device: PairedDevice,
        settings: AppSettingsStore,
        checkLock: Bool,
        onExit: @escaping () -> Void
    ) {
        self.device = device
        self.settings = settings
        self.checkLock = checkLock
        self.onExit = onExit
        _controller = StateObject(
            wrappedValue: WebRtcController(
                device: device,
                initialQuality: settings.defaultQuality,
                autoCopyClipboard: settings.autoCopyRemoteClipboard,
                adaptive: settings.adaptiveVideo
            )
        )
    }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.black.ignoresSafeArea()

                if sessionStarted {
                    SampleBufferVideoView(engine: controller.displayEngine)
                        .ignoresSafeArea()
                    if controller.state != .streaming {
                        Color.black.ignoresSafeArea()
                    }
                    if needsProtection {
                        RemoteProtectionView(controller: controller, end: exitSession)
                    } else {
                        liveControls(geo)
                    }
                }
                if phase != .active && !(phase == .inactive && (controller.lockApproval.phase == .verifying || controller.autoUnlock.inProgress)) {
                    Color.black.ignoresSafeArea()
                }
                if showHomeBallGuide && !needsProtection {
                    HomeBallGuideOverlay(haptics: settings.hapticFeedbackEnabled) {
                        withAnimation(.easeOut(duration: 0.2)) {
                            showHomeBallGuide = false
                        }
                    }
                    .transition(.opacity)
                    .zIndex(10)
                }
            }
        }
        // In Full-Touchscreen mode, defer iOS system gestures on all edges so the first swipe up
        // controls Android Home/Recents and exiting PocketLink requires a deliberate second swipe up.
        .defersSystemGestures(on: isFullTouch ? .all : [])
        .onChange(of: phase, initial: true) { _, current in sceneChanged(current) }
        .onChange(of: settings.enableFrameReference) { _, enabled in
            controller.setPrivacy(foreground: phase == .active, inBackground: phase == .background, reference: enabled)
        }
        .onChange(of: needsProtection) { _, paused in
            if paused { hideControls() }
        }
        // Keep the video HUD dark while sheets follow the selected app appearance.
        .environment(\.colorScheme, .dark)
        .onChange(of: controller.state, initial: true) { _, state in
            if state == .streaming {
                if streamStarted == nil { streamStarted = Date() }
            } else {
                hideControls()
                if state == .idle { streamStarted = nil }
            }
        }
        .task(id: "\(controller.state == .streaming)-\(isFullTouch)") {
            guard controller.state == .streaming, isFullTouch else {
                showFullTouchHint = false
                return
            }
            withAnimation(.easeOut(duration: 0.25)) {
                showFullTouchHint = true
            }
            do {
                try await Task.sleep(for: .milliseconds(4500))
                withAnimation(.easeInOut(duration: 0.35)) {
                    showFullTouchHint = false
                }
            } catch {}
        }
        .statusBarHidden(settings.hudStyle != .bottomBar || !showToolbar)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = settings.keepScreenAwake
        }
        .onChange(of: settings.autoCopyRemoteClipboard) { _, newValue in
            controller.autoCopyRemoteClipboard = newValue
        }
        .onChange(of: settings.adaptiveVideo) { _, enabled in
            controller.setAdaptive(enabled)
        }
        .onChange(of: settings.keepScreenAwake) { _, newValue in
            UIApplication.shared.isIdleTimerDisabled = newValue
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            stopSession()
        }
        .sheet(isPresented: $showFloatingMenu, onDismiss: finishPanelDismissal) {
            floatingControlSheet
                .preferredColorScheme(settings.themeMode.colorScheme)
                .environment(\.appEnglish, settings.isEnglish)
        }
        .sheet(isPresented: $showNotifications) {
            NotificationDrawerView(
                deviceName: device.name,
                notifications: controller.notifications,
                onClearAll: { controller.clearAllNotifications() }
            )
            .preferredColorScheme(settings.themeMode.colorScheme)
            .environment(\.appEnglish, settings.isEnglish)
        }
        .sheet(isPresented: $showSettings) {
            AppSettingsView(settings: settings)
                .preferredColorScheme(settings.themeMode.colorScheme)
                .environment(\.appEnglish, settings.isEnglish)
        }
        .sheet(isPresented: $showDiagnostics) {
            SessionDiagnosticsView(controller: controller)
                .preferredColorScheme(settings.themeMode.colorScheme)
                .environment(\.appEnglish, settings.isEnglish)
        }
        .confirmationDialog(L("切换远控画质", "Video Quality", en: isEn), isPresented: $showQualityPicker, titleVisibility: .visible) {
            ForEach(VideoQualityPreset.presets, id: \.self) { preset in
                Button(preset.displayLabel(en: isEn)) {
                    triggerHaptic()
                    controller.applyQuality(preset)
                }
            }
        }
    }

    private func liveControls(_ geo: GeometryProxy) -> some View {
        ZStack {
            // Direct UIKit multi-touch overlay mapped to the video aspect-fit rect
            TouchOverlayView(
                videoWidth: controller.videoWidth,
                videoHeight: controller.videoHeight,
                fullTouchMode: isFullTouch,
                onThreeFingerTap: {
                    guard isFullTouch, controller.state == .streaming else { return }
                    triggerHaptic()
                    showTextBar = false
                    showFloatingMenu = true
                }
            ) { action, pid, nx, ny in
                controller.sendTouch(action: action, pointerId: pid, xNorm: nx, yNorm: ny)
            }
            .ignoresSafeArea()
            .allowsHitTesting(controller.acceptsInput)

            // One-handed quick panel trigger at top-center safe-area notch in Full-Touch mode
            // (double-tap only so single-finger pull-down still opens Android's notification shade).
            if isFullTouch && controller.state == .streaming && !showTextBar {
                VStack {
                    Color.clear
                        .frame(width: 148, height: 34)
                        .contentShape(Rectangle())
                        .onTapGesture(count: 2) {
                            triggerHaptic()
                            showTextBar = false
                            showFloatingMenu = true
                        }
                        .accessibilityLabel(L("双击打开远控快捷面板", "Double-tap for remote control panel", en: isEn))
                    Spacer()
                }
                .ignoresSafeArea(edges: .top)
            }

            // Connection status overlay when not yet streaming
            if controller.state != .streaming {
                statusOverlay
            }

            // Top toast banner & HUD controls
            VStack {
                if settings.hudStyle == .bottomBar {
                    topStatusBar
                } else if controller.state != .streaming {
                    HStack {
                        Button {
                            exitSession()
                        } label: {
                            Label(L("返回", "Back", en: isEn), systemImage: "chevron.left")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(.ultraThinMaterial, in: Capsule())
                        }
                        Spacer()
                    }
                }

                if showFullTouchHint && isFullTouch && controller.state == .streaming {
                    Text(L("全触屏模式 · 底部上滑回安卓桌面 · 连续上滑两次退回 iPhone · 三指轻点呼出面板",
                           "Full-Touch · Swipe up for Android Home · Swipe up twice to leave PocketLink · 3-finger tap for panel",
                           en: isEn))
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(.black.opacity(0.76), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 16, style: .continuous)
                                .strokeBorder(.white.opacity(0.24), lineWidth: 0.8)
                        )
                        .padding(.horizontal, 12)
                        .padding(.top, 8)
                        .allowsHitTesting(false)
                        .transition(.opacity.combined(with: .move(edge: .top)))
                }

                if let toast = controller.toastBanner {
                    Button {
                        if !controller.lastRemoteClipboard.isEmpty && (toast.contains("剪贴板") || toast.lowercased().contains("clipboard")) {
                            UIPasteboard.general.string = controller.lastRemoteClipboard
                        }
                    } label: {
                        Text(toast)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(.ultraThinMaterial, in: Capsule())
                    }
                    .transition(.opacity)
                }

                if settings.hudStyle == .floatingBall {
                    FloatingRemoteButton(
                        connected: controller.state == .streaming,
                        hasNotifications: !controller.notifications.isEmpty,
                        haptics: settings.hapticFeedbackEnabled,
                        appearance: settings.ballAppearance,
                        home: { navigateFromBall(.home) },
                        recents: { navigateFromBall(.recents) },
                        menu: {
                            showTextBar = false
                            showFloatingMenu = true
                        }
                    )
                } else {
                    Spacer()
                }

                if showTextBar {
                    NativeKeyboardBar(
                        isPresented: $showTextBar,
                        liveMode: $liveKeyboardMode,
                        draftText: $textDraft,
                        onCommitText: { value in
                            controller.sendText(value)
                        },
                        onBackspace: {
                            controller.sendKey(.delete)
                        },
                        onEnter: {
                            triggerHaptic()
                            controller.sendKey(.enter)
                        },
                        onPasteClipboard: {
                            pasteLocalClipboardToRemote()
                        },
                        onDismiss: {
                            showTextBar = false
                        }
                    )
                }

                if settings.hudStyle == .bottomBar && showToolbar {
                    bottomControlBar
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .frame(width: geo.size.width, height: geo.size.height)
        }
    }

    // MARK: - Session lifecycle

    private var needsProtection: Bool {
        controller.state == .streaming && !controller.screen.acceptsInput
    }

    private func beginSession() {
        guard phase == .active, !settings.needsProtectionReview else { return }
        if controller.state != .idle { controller.disconnect() }
        sessionStarted = true
        controller.connect(checkLock: checkLock)
    }

    private func hideControls() {
        destinationAfterPanel = nil
        showFloatingMenu = false
        showMoreTools = false
        showHomeBallGuide = false
        showTextBar = false
        textDraft = ""
        showNotifications = false
        showQualityPicker = false
    }

    private func stopSession() {
        sessionStarted = false
        hideControls()
        showSettings = false
        showDiagnostics = false
        controller.setPrivacy(foreground: false, inBackground: true, reference: settings.enableFrameReference)
        controller.disconnect()
    }

    private func sceneChanged(_ current: ScenePhase) {
        controller.setPrivacy(foreground: current == .active, inBackground: current == .background, reference: settings.enableFrameReference)
        if current == .active {
            if !sessionStarted { beginSession() }
        } else {
            hideControls()
            if current == .background {
                stopSession()
            }
        }
    }

    // MARK: - Floating controls

    private func navigateFromBall(_ key: AndroidKeycode) {
        showTextBar = false
        controller.sendKey(key)
    }

    private enum PanelDestination {
        case typing, quality, notifications, settings, diagnostics, homeGuide
    }

    private func dismissPanel(to destination: PanelDestination) {
        destinationAfterPanel = destination
        showFloatingMenu = false
    }

    private func finishPanelDismissal() {
        guard let destination = destinationAfterPanel, !needsProtection, sessionStarted else { return }
        destinationAfterPanel = nil
        switch destination {
        case .typing:
            showTextBar = true
        case .quality: showQualityPicker = true
        case .notifications: showNotifications = true
        case .settings: showSettings = true
        case .diagnostics: showDiagnostics = true
        case .homeGuide:
            withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                showHomeBallGuide = true
            }
        }
    }

    private var smartPowerAppearance: (icon: String, title: String, shortTitle: String, tint: Color) {
        if controller.isRemoteAsleep {
            return ("sun.max.fill", L("亮屏唤醒", "Wake Screen", en: isEn), L("唤醒", "Wake", en: isEn), .orange)
        }
        if controller.physicalScreenOff {
            return ("eye.fill", L("点亮屏幕", "Screen On", en: isEn), L("点亮", "Light", en: isEn), .orange)
        }
        return ("moon.fill", L("息屏控机", "Screen Off", en: isEn), L("息屏控", "Stealth", en: isEn), .indigo)
    }

    private func pasteLocalClipboardToRemote() {
        if let clip = UIPasteboard.general.string, !clip.isEmpty {
            triggerHaptic()
            controller.sendClipboard(clip, paste: true)
        } else {
            controller.notifyToast(L("iPhone 剪贴板为空", "iPhone clipboard is empty", en: isEn))
        }
    }

    private var signalColor: Color {
        scheme == .dark ? DashboardInk.green : Color(red: 0.04, green: 0.56, blue: 0.36)
    }

    private var floatingControlSheet: some View {
        ScrollView {
            VStack(spacing: 13) {
                HStack(spacing: 8) {
                    Text(L("远控快捷面板", "Remote Panel", en: isEn))
                        .font(.headline.weight(.bold))
                    Spacer()
                    if settings.hudStyle == .floatingBall {
                        Button {
                            dismissPanel(to: .homeGuide)
                        } label: {
                            Image(systemName: "questionmark")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.primary)
                                .frame(width: 36, height: 36)
                                .liquidGlassCapsule()
                                .frame(minHeight: 44)
                                .contentShape(Rectangle())
                        }
                        .accessibilityLabel(L("悬浮 Home 键操作引导", "Floating Home button guide", en: isEn))
                    }
                    Button {
                        dismissPanel(to: .diagnostics)
                    } label: {
                        Image(systemName: "stethoscope")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .frame(width: 36, height: 36)
                            .liquidGlassCapsule()
                            .frame(minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(L("连接诊断", "Diagnostics", en: isEn))
                    Button(L("关闭", "Close", en: isEn)) { showFloatingMenu = false }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .frame(height: 36)
                        .liquidGlassCapsule()
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                }
                panelStatus
                HStack(spacing: 8) {
                    navPill("chevron.left", L("返回", "Back", en: isEn)) { sendKeyAndCloseMenu(.back) }
                    navPill("circle", L("主页", "Home", en: isEn)) { sendKeyAndCloseMenu(.home) }
                    navPill("square.on.square", L("多任务", "Recents", en: isEn)) { sendKeyAndCloseMenu(.recents) }
                }
                panelActions
                moreToolsSection
                Button {
                    exitSessionAndLock()
                } label: {
                    Label(L("结束远控并锁屏", "Disconnect & Lock", en: isEn), systemImage: "lock.fill")
                        .font(.headline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity, minHeight: 50)
                        .background(
                            LinearGradient(
                                colors: [Color(red: 0.18, green: 0.84, blue: 0.56), Color(red: 0.06, green: 0.60, blue: 0.40)],
                                startPoint: .top,
                                endPoint: .bottom
                            ),
                            in: Capsule()
                        )
                        .overlay(Capsule().strokeBorder(.white.opacity(0.38), lineWidth: 1))
                        .shadow(color: DashboardInk.green.opacity(0.35), radius: 12, y: 6)
                }
                .buttonStyle(.plain)
                .disabled(exitingWithLock)
                Button(role: .destructive) {
                    showFloatingMenu = false
                    exitSession()
                } label: {
                    Label(L("结束远控", "Disconnect", en: isEn), systemImage: "power")
                        .font(.headline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity, minHeight: 50)
                        .background(
                            LinearGradient(
                                colors: [Color(red: 1.00, green: 0.36, blue: 0.42), Color(red: 0.80, green: 0.14, blue: 0.22)],
                                startPoint: .top,
                                endPoint: .bottom
                            ),
                            in: Capsule()
                        )
                        .overlay(Capsule().strokeBorder(.white.opacity(0.38), lineWidth: 1))
                        .shadow(color: DashboardInk.coral.opacity(0.35), radius: 12, y: 6)
                }
                .buttonStyle(.plain)
                .disabled(exitingWithLock)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 16)
        }
        .scrollIndicators(.hidden)
        .background { DashboardBackdrop() }
        .presentationBackground(.ultraThinMaterial)
        .presentationCornerRadius(36)
        .presentationDetents([.height(612), .large])
        .presentationDragIndicator(.visible)
    }

    private var panelStatus: some View {
        let telemetry = controller.telemetry
        let connected = controller.state == .streaming
        return VStack(spacing: 10) {
            HStack(spacing: 9) {
                Circle()
                    .fill(connected ? signalColor : Color.orange)
                    .frame(width: 8, height: 8)
                Text(device.name)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                Spacer(minLength: 2)
                if connected {
                    Text(routeLabel(telemetry.route))
                        .foregroundStyle(signalColor)
                        .font(.caption.weight(.semibold))
                }
                if connected && telemetry.battery >= 0 {
                    batteryIndicator(level: telemetry.battery, charging: telemetry.charging)
                }
            }
            if connected {
                HStack {
                    Text(controller.selectedQuality.displayLabel(en: isEn))
                    Spacer()
                    Text(settings.adaptiveVideo ? L("自动调整", "Adaptive", en: isEn) : L("固定画质", "Fixed", en: isEn))
                }
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
                Divider()
                HStack(spacing: 6) {
                    if let streamStarted {
                        TimelineView(.periodic(from: streamStarted, by: 1)) { context in
                            let elapsed = max(0, Int(context.date.timeIntervalSince(streamStarted)))
                            metric(L("本次控制", "Session", en: isEn), String(format: "%02d:%02d", elapsed / 60, elapsed % 60))
                        }
                    }
                    metric(L("帧率", "FPS", en: isEn), "\(telemetry.fps) fps")
                    metric(L("延迟", "RTT", en: isEn), "\(telemetry.rttMs) ms")
                    metric(L("码率", "Bitrate", en: isEn), String(format: "%.1f Mbps", Double(telemetry.kbps) / 1_000))
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 13)
        .liquidGlass(radius: 26, elevated: false)
    }

    private func routeLabel(_ route: ConnectionPath) -> String {
        guard isEn else { return route.rawValue }
        switch route {
        case .direct: return "Direct"
        case .relay: return "Relay"
        case .unknown: return "Connected"
        }
    }

    private func batteryIndicator(level: Int, charging: Bool) -> some View {
        let tint: Color = level < 20 && !charging ? .orange : signalColor
        return HStack(spacing: 6) {
            if charging {
                Image(systemName: "bolt.fill").foregroundStyle(tint)
            }
            Text("\(level)%")
                .font(.system(.caption, design: .monospaced, weight: .semibold))
            HStack(spacing: 2) {
                ForEach(0..<10, id: \.self) { mark in
                    Capsule().fill(level > mark * 10 ? tint : Color.secondary.opacity(0.18))
                        .frame(width: 4, height: 12)
                }
            }
            .accessibilityHidden(true)
        }
        .font(.caption)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L("电量 \(level)%\(charging ? "，充电中" : "")", "Battery \(level)%\(charging ? ", charging" : "")", en: isEn))
    }

    private func metric(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.system(.footnote, design: .monospaced, weight: .semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.68)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private var panelActions: some View {
        let count = dynamicType.isAccessibilitySize ? 2 : 4
        let columns = Array(repeating: GridItem(.flexible(minimum: 0), spacing: 8), count: count)
        let power = smartPowerAppearance
        return LazyVGrid(columns: columns, spacing: 8) {
            sheetTile("keyboard", L("原机键盘", "Keyboard", en: isEn)) { dismissPanel(to: .typing) }
            sheetTile(power.icon, power.title, tint: power.tint) {
                triggerHaptic()
                controller.toggleSmartScreenPower()
                showFloatingMenu = false
            }
            sheetTile("doc.on.doc", L("发剪贴板", "Send Clip", en: isEn)) {
                if let clip = UIPasteboard.general.string, !clip.isEmpty {
                    triggerHaptic()
                    controller.sendClipboard(clip, paste: false)
                } else {
                    controller.notifyToast(L("iPhone 剪贴板为空", "iPhone clipboard is empty", en: isEn))
                }
                showFloatingMenu = false
            }
            sheetTile("bell.fill", L("通知(\(controller.notifications.count))", "Alerts(\(controller.notifications.count))", en: isEn),
                      tint: controller.notifications.isEmpty ? .secondary : .orange) {
                dismissPanel(to: .notifications)
            }
            sheetTile("speaker.plus", L("音量 +", "Vol +", en: isEn)) {
                triggerHaptic()
                controller.sendKey(.volumeUp)
            }
            sheetTile("speaker.minus", L("音量 -", "Vol -", en: isEn)) {
                triggerHaptic()
                controller.sendKey(.volumeDown)
            }
            sheetTile("rotate.right", L("旋转屏幕", "Rotate", en: isEn)) {
                triggerHaptic()
                controller.rotateDevice()
                showFloatingMenu = false
            }
            sheetTile("sparkles.tv", L("切换画质", "Quality", en: isEn)) { dismissPanel(to: .quality) }
        }
    }

    private var moreToolsSection: some View {
        VStack(spacing: 0) {
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    showMoreTools.toggle()
                }
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "ellipsis.circle.fill")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                    Text(L("更多工具", "More Tools", en: isEn))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Text(L("刷新 · 剪贴板 · 引导 · 设置", "Refresh · Clipboard · Guide · Settings", en: isEn))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    Image(systemName: showMoreTools ? "chevron.up" : "chevron.down")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if showMoreTools {
                Divider().overlay(.primary.opacity(0.08)).padding(.horizontal, 14)
                moreToolRow(
                    icon: "hand.tap",
                    title: L("悬浮 Home 键操作引导", "Floating Home Button Guide", en: isEn),
                    subtitle: L("分步演示单击、双击、上拉面板与贴边拖动", "Step-by-step walkthrough of Home button gestures", en: isEn)
                ) {
                    dismissPanel(to: .homeGuide)
                }
                Divider().overlay(.primary.opacity(0.08)).padding(.horizontal, 14)
                moreToolRow(
                    icon: "arrow.clockwise",
                    title: L("刷新画面", "Refresh Video", en: isEn),
                    subtitle: L("画面卡住、花屏或黑屏时重新拉取关键帧", "Request a fresh keyframe if video freezes", en: isEn)
                ) {
                    triggerHaptic()
                    controller.refreshVideo()
                    showFloatingMenu = false
                }
                Divider().overlay(.primary.opacity(0.08)).padding(.horizontal, 14)
                let remoteClip = controller.lastRemoteClipboard
                moreToolRow(
                    icon: "clipboard",
                    title: L("复制手机剪贴板", "Copy Android Clipboard", en: isEn),
                    subtitle: remoteClip.isEmpty
                        ? L("暂未收到手机复制内容（安卓端复制后自动同步到这里）", "No Android clipboard received yet", en: isEn)
                        : L("点击写入 iPhone：\(remoteClip.prefix(24))", "Copy to iPhone: \(remoteClip.prefix(24))", en: isEn)
                ) {
                    if !remoteClip.isEmpty {
                        triggerHaptic()
                        UIPasteboard.general.string = remoteClip
                        controller.notifyToast(L("已复制手机剪贴板到 iPhone", "Copied Android clipboard to iPhone", en: isEn))
                    } else {
                        controller.notifyToast(L("暂未收到手机剪贴板内容", "No Android clipboard content yet", en: isEn))
                    }
                    showFloatingMenu = false
                }
                Divider().overlay(.primary.opacity(0.08)).padding(.horizontal, 14)
                moreToolRow(
                    icon: "stethoscope",
                    title: L("连接诊断", "Connection Diagnostics", en: isEn),
                    subtitle: L("查看连接路线、帧率与自动解锁日志", "Inspect route, FPS, and auto-unlock logs", en: isEn)
                ) {
                    dismissPanel(to: .diagnostics)
                }
                Divider().overlay(.primary.opacity(0.08)).padding(.horizontal, 14)
                moreToolRow(
                    icon: "gearshape",
                    title: L("App 设置", "App Settings", en: isEn),
                    subtitle: L("主题语言、画质、剪贴板与触控模式", "Theme, language, quality, and control mode", en: isEn)
                ) {
                    dismissPanel(to: .settings)
                }
            }
        }
        .liquidGlass(radius: 22, elevated: false)
    }

    private func moreToolRow(
        icon: String,
        title: String,
        subtitle: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 11) {
                Image(systemName: icon)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(signalColor)
                    .frame(width: 28, height: 28)
                    .background(signalColor.opacity(0.14), in: Circle())
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                    Text(subtitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                Image(systemName: "chevron.right")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func navPill(_ icon: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .frame(maxWidth: .infinity, minHeight: 48)
        }
        .buttonStyle(LiquidGlassPressStyle(radius: 24))
    }

    private func sheetTile(
        _ icon: String,
        _ title: String,
        tint: Color? = nil,
        action: @escaping () -> Void
    ) -> some View {
        let accent = tint ?? signalColor
        return Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(accent)
                    .frame(width: 32, height: 32)
                    .background(accent.opacity(0.14), in: Circle())
                Text(title)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 72)
        }
        .buttonStyle(LiquidGlassPressStyle(radius: 22))
    }

    private func sendKeyAndCloseMenu(_ key: AndroidKeycode) {
        triggerHaptic()
        controller.sendKey(key)
        showFloatingMenu = false
    }

    private func triggerHaptic() {
        guard settings.hapticFeedbackEnabled else { return }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }

    private func exitSession() {
        stopSession()
        onExit()
    }

    private func exitSessionAndLock() {
        guard !exitingWithLock else { return }
        exitingWithLock = true
        triggerHaptic()
        sessionStarted = false
        hideControls()
        showSettings = false
        showDiagnostics = false
        controller.setPrivacy(foreground: false, inBackground: true, reference: settings.enableFrameReference)
        Task { @MainActor in
            await controller.lockRemoteAndDisconnect()
            exitingWithLock = false
            onExit()
        }
    }

    // MARK: - Status & Classic Bottom Bar

    private var statusOverlay: some View {
        VStack(spacing: 14) {
            switch controller.state {
            case .connecting(let msg):
                ProgressView()
                    .scaleEffect(1.3)
                Text(msg)
                    .font(.subheadline)
            case .waitingForHost:
                Image(systemName: "moon.zzz.fill")
                    .font(.largeTitle)
                    .foregroundStyle(.yellow)
                Text(L("\(device.name) 当前离线，等待其常驻服务上线…",
                       "\(device.name) is offline, waiting for host service…", en: isEn))
                    .font(.subheadline)
                    .multilineTextAlignment(.center)
            case .error(let msg):
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.largeTitle)
                    .foregroundStyle(.orange)
                Text(msg)
                    .font(.subheadline)
                    .multilineTextAlignment(.center)
                Button(L("重新连接", "Reconnect", en: isEn)) {
                    beginSession()
                }
                .buttonStyle(.borderedProminent)
            case .idle, .streaming:
                EmptyView()
            }
        }
        .padding(24)
        .liquidGlass(radius: 26, elevated: true)
        .padding()
    }

    private var topStatusBar: some View {
        HStack(spacing: 8) {
            Button {
                exitSession()
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.title3)
            }

            if showToolbar {
                HStack(spacing: 6) {
                    Text(device.name)
                        .font(.caption.bold())
                        .lineLimit(1)
                    if controller.state == .streaming {
                        Text("\(controller.telemetry.fps)fps · \(controller.telemetry.rttMs)ms")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.cyan)
                        if controller.telemetry.battery >= 0 {
                            Text("\(controller.telemetry.battery)%\(controller.telemetry.charging ? "⚡" : "")")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.green)
                        }
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(.ultraThinMaterial, in: Capsule())

                Spacer()

                if !controller.lastRemoteClipboard.isEmpty {
                    Button {
                        UIPasteboard.general.string = controller.lastRemoteClipboard
                    } label: {
                        Image(systemName: "doc.on.clipboard")
                            .font(.subheadline)
                            .padding(7)
                            .background(.ultraThinMaterial, in: Circle())
                    }
                }

                Button {
                    showNotifications = true
                } label: {
                    ZStack(alignment: .topTrailing) {
                        Image(systemName: "bell.fill")
                            .font(.subheadline)
                            .padding(7)
                            .background(.ultraThinMaterial, in: Circle())
                        if !controller.notifications.isEmpty {
                            Text("\(min(controller.notifications.count, 99))")
                                .font(.system(size: 9, weight: .bold))
                                .padding(.horizontal, 4)
                                .background(Color.red, in: Capsule())
                        }
                    }
                }
            } else {
                Spacer()
            }

            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    showToolbar.toggle()
                }
            } label: {
                Image(systemName: showToolbar ? "eye.slash.fill" : "slider.horizontal.3")
                    .font(.subheadline)
                    .padding(7)
                    .background(.ultraThinMaterial, in: Circle())
            }
        }
        .foregroundStyle(.white)
    }

    private var bottomControlBar: some View {
        let power = smartPowerAppearance
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                hudButton("chevron.left", L("返回", "Back", en: isEn)) { triggerHaptic(); controller.sendKey(.back) }
                hudButton("circle", L("主页", "Home", en: isEn)) { triggerHaptic(); controller.sendKey(.home) }
                hudButton("square.on.square", L("多任务", "Recents", en: isEn)) { triggerHaptic(); controller.sendKey(.recents) }
                hudButton("keyboard", L("原机键盘", "Keyboard", en: isEn)) {
                    showTextBar.toggle()
                }
                hudButton("doc.on.doc", L("发剪贴板", "Send Clip", en: isEn)) {
                    if let clip = UIPasteboard.general.string, !clip.isEmpty {
                        triggerHaptic()
                        controller.sendClipboard(clip, paste: false)
                    } else {
                        controller.notifyToast(L("iPhone 剪贴板为空", "iPhone clipboard is empty", en: isEn))
                    }
                }
                hudButton(power.icon, power.shortTitle) {
                    triggerHaptic()
                    controller.toggleSmartScreenPower()
                }
                hudButton("speaker.plus", L("音量+", "Vol+", en: isEn)) { triggerHaptic(); controller.sendKey(.volumeUp) }
                hudButton("speaker.minus", L("音量-", "Vol-", en: isEn)) { triggerHaptic(); controller.sendKey(.volumeDown) }
                hudButton("rotate.right", L("旋转", "Rotate", en: isEn)) { triggerHaptic(); controller.rotateDevice() }
                hudButton("sparkles.tv", L("画质", "Quality", en: isEn)) { showQualityPicker = true }
                hudButton("gearshape", L("设置", "Settings", en: isEn)) { showSettings = true }
                hudButton("arrow.clockwise", L("刷新帧", "Refresh", en: isEn)) {
                    triggerHaptic()
                    controller.refreshVideo()
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
        }
        .liquidGlassCapsule()
    }

    private func hudButton(_ icon: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 2) {
                Image(systemName: icon)
                    .font(.subheadline)
                Text(title)
                    .font(.system(size: 10))
            }
            .foregroundStyle(.white)
            .frame(minWidth: 42)
        }
    }
}

private struct NotificationDrawerView: View {
    let deviceName: String
    let notifications: [SyncedNotification]
    let onClearAll: () -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.appEnglish) private var isEn

    var body: some View {
        NavigationStack {
            Group {
                if notifications.isEmpty {
                    ContentUnavailableView(
                        L("暂无同步通知", "No Synced Alerts", en: isEn),
                        systemImage: "bell.slash",
                        description: Text(L("在 Android 端开启「轻量通知同步」后，连接时将自动显示最近 20 条通知。",
                                            "Enable Lightweight Notification Sync on Android to show up to 20 recent alerts here.", en: isEn))
                    )
                } else {
                    List(notifications) { item in
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(item.app)
                                    .font(.caption.bold())
                                    .foregroundStyle(.cyan)
                                Spacer()
                                Text(Date(timeIntervalSince1970: Double(item.ts) / 1000.0), style: .time)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            if !item.title.isEmpty {
                                Text(item.title)
                                    .font(.subheadline.weight(.semibold))
                            }
                            if !item.text.isEmpty {
                                Text(item.text)
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .padding(.vertical, 2)
                    }
                }
            }
            .navigationTitle(L("\(deviceName) 通知", "\(deviceName) Alerts", en: isEn))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if !notifications.isEmpty {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(role: .destructive) {
                            onClearAll()
                        } label: {
                            Label(L("一键清除", "Clear All", en: isEn), systemImage: "trash")
                        }
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("完成", "Done", en: isEn)) { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

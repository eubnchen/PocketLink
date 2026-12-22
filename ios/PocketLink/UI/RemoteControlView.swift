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
    @State private var sessionStarted = false
    @Environment(\.dynamicTypeSize) private var dynamicType
    @StateObject private var controller: WebRtcController
    @State private var streamStarted: Date?
    @State private var destinationAfterPanel: PanelDestination?
    @State private var showToolbar = true
    @State private var showFloatingMenu = false
    @State private var showMoreTools = false
    @State private var showTextBar = false
    @State private var liveKeyboardMode = true
    @State private var textDraft = ""
    @State private var showNotifications = false
    @State private var showQualityPicker = false
    @State private var showSettings = false
    @State private var showDiagnostics = false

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
            }
        }
        .onChange(of: phase, initial: true) { _, current in sceneChanged(current) }
        .onChange(of: settings.enableFrameReference) { _, enabled in
            controller.setPrivacy(foreground: phase == .active, inBackground: phase == .background, reference: enabled)
        }
        .onChange(of: needsProtection) { _, paused in
            if paused { hideControls() }
        }
        // Keep the video HUD dark while sheets follow the system appearance.
        .environment(\.colorScheme, .dark)
        .onChange(of: controller.state, initial: true) { _, state in
            if state == .streaming {
                if streamStarted == nil { streamStarted = Date() }
            } else {
                hideControls()
                if state == .idle { streamStarted = nil }
            }
        }
        .statusBarHidden(settings.hudStyle == .floatingBall || !showToolbar)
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
        }
        .sheet(isPresented: $showNotifications) {
            NotificationDrawerView(deviceName: device.name, notifications: controller.notifications)
        }
        .sheet(isPresented: $showSettings) {
            AppSettingsView(settings: settings)
        }
        .sheet(isPresented: $showDiagnostics) {
            SessionDiagnosticsView(controller: controller)
        }
        .confirmationDialog("切换远控画质", isPresented: $showQualityPicker, titleVisibility: .visible) {
            ForEach(VideoQualityPreset.presets, id: \.self) { preset in
                Button(preset.label) {
                    triggerHaptic()
                    controller.applyQuality(preset)
                }
            }
        }
    }

    private func liveControls(_ geo: GeometryProxy) -> some View {
        ZStack {
            // Direct UIKit multi-touch overlay mapped strictly to the video aspect-fit rect
            TouchOverlayView(
                videoWidth: controller.videoWidth,
                videoHeight: controller.videoHeight
            ) { action, pid, nx, ny in
                controller.sendTouch(action: action, pointerId: pid, xNorm: nx, yNorm: ny)
            }
            .ignoresSafeArea()
            .allowsHitTesting(controller.acceptsInput)

            // Connection status overlay when not yet streaming
            if controller.state != .streaming {
                statusOverlay
            }

            // Top toast banner & Chinese IME bar
            VStack {
                if settings.hudStyle == .bottomBar {
                    topStatusBar
                } else if controller.state != .streaming {
                    HStack {
                        Button {
                            exitSession()
                        } label: {
                            Label("返回", systemImage: "chevron.left")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(.ultraThinMaterial, in: Capsule())
                        }
                        Spacer()
                    }
                }

                if let toast = controller.toastBanner {
                    Button {
                        if !controller.lastRemoteClipboard.isEmpty && toast.contains("剪贴板") {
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
            // The system biometric prompt itself can temporarily make the scene inactive.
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
        case typing, quality, notifications, settings, diagnostics
    }

    private func dismissPanel(to destination: PanelDestination) {
        destinationAfterPanel = destination
        showFloatingMenu = false
    }

    // Present the next sheet after the previous one has fully dismissed.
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
        }
    }

    private var smartPowerAppearance: (icon: String, title: String, shortTitle: String, tint: Color) {
        if controller.isRemoteAsleep {
            return ("sun.max.fill", "亮屏唤醒", "唤醒", .orange)
        }
        if controller.physicalScreenOff {
            return ("eye.fill", "点亮屏幕", "点亮", .orange)
        }
        return ("moon.fill", "息屏控机", "息屏控", .indigo)
    }

    private func pasteLocalClipboardToRemote() {
        if let clip = UIPasteboard.general.string, !clip.isEmpty {
            triggerHaptic()
            controller.sendClipboard(clip, paste: true)
        } else {
            controller.notifyToast("iPhone 剪贴板为空")
        }
    }

    private var panelCanvas: Color {
        scheme == .dark ? Color(white: 0.075) : Color(red: 0.932, green: 0.935, blue: 0.943)
    }

    private var panelSurface: Color {
        scheme == .dark ? Color(white: 0.155) : .white
    }

    private var signalColor: Color {
        scheme == .dark ? Color(red: 0.43, green: 0.95, blue: 0.66) : Color(red: 0.0, green: 0.48, blue: 0.26)
    }

    private var floatingControlSheet: some View {
        ScrollView {
            VStack(spacing: 12) {
                HStack {
                    Text("远控快捷面板")
                        .font(.headline)
                    Spacer()
                    Button {
                        dismissPanel(to: .diagnostics)
                    } label: {
                        Image(systemName: "stethoscope")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(panelSurface, in: Capsule())
                            .frame(minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("连接诊断")
                    Button("关闭") { showFloatingMenu = false }
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(panelSurface, in: Capsule())
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                }
                panelStatus
                HStack(spacing: 8) {
                    navPill("chevron.left", "返回") { sendKeyAndCloseMenu(.back) }
                    navPill("circle", "主页") { sendKeyAndCloseMenu(.home) }
                    navPill("square.on.square", "多任务") { sendKeyAndCloseMenu(.recents) }
                }
                panelActions
                moreToolsSection
                homeBallGuideCard
                Button(role: .destructive) {
                    showFloatingMenu = false
                    exitSession()
                } label: {
                    Label("结束远控", systemImage: "power")
                        .font(.headline)
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(Color(red: 0.83, green: 0.18, blue: 0.16).gradient,
                                    in: RoundedRectangle(cornerRadius: 17, style: .continuous))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 16)
        }
        .scrollIndicators(.hidden)
        .background(panelCanvas)
        .presentationBackground(panelCanvas)
        .presentationCornerRadius(32)
        .presentationDetents([.height(620), .large])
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
                    Text(telemetry.route.rawValue)
                        .foregroundStyle(signalColor)
                        .font(.caption.weight(.semibold))
                }
                if connected && telemetry.battery >= 0 {
                    batteryIndicator(level: telemetry.battery, charging: telemetry.charging)
                }
            }
            if connected {
                HStack {
                    Text(controller.selectedQuality.label)
                    Spacer()
                    Text(settings.adaptiveVideo ? "自动调整" : "固定画质")
                }
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
                Divider()
                HStack(spacing: 6) {
                    if let streamStarted {
                        TimelineView(.periodic(from: streamStarted, by: 1)) { context in
                            let elapsed = max(0, Int(context.date.timeIntervalSince(streamStarted)))
                            metric("本次控制", String(format: "%02d:%02d", elapsed / 60, elapsed % 60))
                        }
                    }
                    metric("帧率", "\(telemetry.fps) fps")
                    metric("延迟", "\(telemetry.rttMs) ms")
                    metric("码率", String(format: "%.1f Mbps", Double(telemetry.kbps) / 1_000))
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(panelSurface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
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
        .accessibilityLabel("电量 \(level)%\(charging ? "，充电中" : "")")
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
            sheetTile("keyboard", "原机键盘") { dismissPanel(to: .typing) }
            sheetTile(power.icon, power.title, tint: power.tint) {
                triggerHaptic()
                controller.toggleSmartScreenPower()
                showFloatingMenu = false
            }
            sheetTile("doc.on.doc", "发剪贴板") {
                if let clip = UIPasteboard.general.string, !clip.isEmpty {
                    triggerHaptic()
                    controller.sendClipboard(clip, paste: false)
                } else {
                    controller.notifyToast("iPhone 剪贴板为空")
                }
                showFloatingMenu = false
            }
            sheetTile("bell.fill", "通知(\(controller.notifications.count))",
                      tint: controller.notifications.isEmpty ? .secondary : .orange) {
                dismissPanel(to: .notifications)
            }
            sheetTile("speaker.plus", "音量 +") {
                triggerHaptic()
                controller.sendKey(.volumeUp)
            }
            sheetTile("speaker.minus", "音量 -") {
                triggerHaptic()
                controller.sendKey(.volumeDown)
            }
            sheetTile("rotate.right", "旋转屏幕") {
                triggerHaptic()
                controller.rotateDevice()
                showFloatingMenu = false
            }
            sheetTile("sparkles.tv", "切换画质") { dismissPanel(to: .quality) }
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
                    Text("更多工具")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Text("刷新画面 · 剪贴板 · 设置")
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
                Divider().padding(.horizontal, 14)
                moreToolRow(
                    icon: "arrow.clockwise",
                    title: "刷新画面",
                    subtitle: "画面卡住、花屏或黑屏时重新拉取关键帧"
                ) {
                    triggerHaptic()
                    controller.refreshVideo()
                    showFloatingMenu = false
                }
                Divider().padding(.horizontal, 14)
                let remoteClip = controller.lastRemoteClipboard
                moreToolRow(
                    icon: "clipboard",
                    title: "复制手机剪贴板",
                    subtitle: remoteClip.isEmpty
                        ? "暂未收到手机复制内容（安卓端复制后自动同步到这里）"
                        : "点击写入 iPhone：\(remoteClip.prefix(24))"
                ) {
                    if !remoteClip.isEmpty {
                        triggerHaptic()
                        UIPasteboard.general.string = remoteClip
                        controller.notifyToast("已复制手机剪贴板到 iPhone")
                    } else {
                        controller.notifyToast("暂未收到手机剪贴板内容")
                    }
                    showFloatingMenu = false
                }
                Divider().padding(.horizontal, 14)
                moreToolRow(
                    icon: "stethoscope",
                    title: "连接诊断",
                    subtitle: "查看连接路线、帧率与自动解锁日志"
                ) {
                    dismissPanel(to: .diagnostics)
                }
                Divider().padding(.horizontal, 14)
                moreToolRow(
                    icon: "gearshape",
                    title: "App 设置",
                    subtitle: "默认画质、剪贴板自动同步与操作栏样式"
                ) {
                    dismissPanel(to: .settings)
                }
            }
        }
        .background(panelSurface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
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
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(signalColor)
                    .frame(width: 24)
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

    private var homeBallGuideCard: some View {
        let guideCols = [
            GridItem(.flexible(minimum: 0), spacing: 8),
            GridItem(.flexible(minimum: 0), spacing: 8)
        ]
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 7) {
                ZStack {
                    Circle().fill(signalColor.opacity(0.20)).frame(width: 20, height: 20)
                    Circle().fill(signalColor).frame(width: 10, height: 10)
                }
                Text("悬浮 Home 键使用说明")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                Spacer()
                if settings.hudStyle == .bottomBar {
                    Text("当前为底部栏模式")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
            LazyVGrid(columns: guideCols, spacing: 6) {
                guideChip("单击", "返回安卓桌面")
                guideChip("双击", "打开多任务")
                guideChip("上拉", "打开快捷面板")
                guideChip("长按拖动", "贴边自由移位")
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .background(panelSurface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func guideChip(_ gesture: String, _ desc: String) -> some View {
        HStack(spacing: 5) {
            Text(gesture)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(signalColor)
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .background(signalColor.opacity(0.13), in: Capsule())
            Text(desc)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Spacer(minLength: 0)
        }
    }

    private func navPill(_ icon: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .frame(maxWidth: .infinity, minHeight: 48)
        }
        .buttonStyle(PanelKeyStyle(surface: panelSurface))
    }

    private func sheetTile(
        _ icon: String,
        _ title: String,
        tint: Color? = nil,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(tint ?? signalColor)
                    .frame(height: 21)
                Text(title)
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }
            .padding(.vertical, 5)
            .frame(maxWidth: .infinity, minHeight: 62)
        }
        .buttonStyle(PanelKeyStyle(surface: panelSurface))
    }

    private struct PanelKeyStyle: ButtonStyle {
        let surface: Color

        func makeBody(configuration: Configuration) -> some View {
            let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
            configuration.label
                .foregroundStyle(.primary)
                .background(surface.gradient, in: shape)
                .overlay(shape.strokeBorder(.white.opacity(0.13), lineWidth: 0.75))
                .shadow(color: .black.opacity(0.08), radius: 1, y: 2)
                .contentShape(shape)
                .scaleEffect(configuration.isPressed ? 0.94 : 1)
                .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
        }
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

    // MARK: - Status, Classic Bars & Chinese Input Bar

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
                Text("\(device.name) 当前离线，等待其常驻服务上线…")
                    .font(.subheadline)
                    .multilineTextAlignment(.center)
            case .error(let msg):
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.largeTitle)
                    .foregroundStyle(.orange)
                Text(msg)
                    .font(.subheadline)
                    .multilineTextAlignment(.center)
                Button("重新连接") {
                    beginSession()
                }
                .buttonStyle(.borderedProminent)
            case .idle, .streaming:
                EmptyView()
            }
        }
        .padding(24)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18))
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
                hudButton("chevron.left", "返回") { triggerHaptic(); controller.sendKey(.back) }
                hudButton("circle", "主页") { triggerHaptic(); controller.sendKey(.home) }
                hudButton("square.on.square", "多任务") { triggerHaptic(); controller.sendKey(.recents) }
                hudButton("keyboard", "原机键盘") {
                    showTextBar.toggle()
                }
                hudButton("doc.on.doc", "发剪贴板") {
                    if let clip = UIPasteboard.general.string, !clip.isEmpty {
                        triggerHaptic()
                        controller.sendClipboard(clip, paste: false)
                    } else {
                        controller.notifyToast("iPhone 剪贴板为空")
                    }
                }
                hudButton(power.icon, power.shortTitle) {
                    triggerHaptic()
                    controller.toggleSmartScreenPower()
                }
                hudButton("speaker.plus", "音量+") { triggerHaptic(); controller.sendKey(.volumeUp) }
                hudButton("speaker.minus", "音量-") { triggerHaptic(); controller.sendKey(.volumeDown) }
                hudButton("rotate.right", "旋转") { triggerHaptic(); controller.rotateDevice() }
                hudButton("sparkles.tv", "画质") { showQualityPicker = true }
                hudButton("gearshape", "设置") { showSettings = true }
                hudButton("arrow.clockwise", "刷新帧") {
                    triggerHaptic()
                    controller.refreshVideo()
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
        }
        .background(.ultraThinMaterial, in: Capsule())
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
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if notifications.isEmpty {
                    ContentUnavailableView(
                        "暂无同步通知",
                        systemImage: "bell.slash",
                        description: Text("在 Android 端开启「轻量通知同步」后，连接时将自动显示最近 20 条通知。")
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
            .navigationTitle("\(deviceName) 通知")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

import PocketLinkCore
import SwiftUI
import UIKit

struct RemoteControlView: View {
    let device: PairedDevice
    @ObservedObject var settings: AppSettingsStore
    let onExit: () -> Void

    @StateObject private var controller: WebRtcController
    @State private var showToolbar = true
    @State private var showFloatingMenu = false
    @State private var showTextBar = false
    @State private var textDraft = ""
    @State private var showNotifications = false
    @State private var showQualityPicker = false
    @State private var showSettings = false
    @FocusState private var textInputFocused: Bool

    // Draggable floating assistive ball position (edge-snapping)
    @State private var ballPosition: CGPoint? = nil
    @State private var dragStartPosition: CGPoint? = nil

    init(
        device: PairedDevice,
        settings: AppSettingsStore,
        onExit: @escaping () -> Void
    ) {
        self.device = device
        self.settings = settings
        self.onExit = onExit
        _controller = StateObject(
            wrappedValue: WebRtcController(
                device: device,
                initialQuality: settings.defaultQuality,
                autoCopyClipboard: settings.autoCopyRemoteClipboard
            )
        )
    }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.black.ignoresSafeArea()

                // Native VideoToolbox / AVSampleBufferDisplayLayer zero-transcoding view
                SampleBufferVideoView(engine: controller.displayEngine)
                    .ignoresSafeArea()

                // Direct UIKit multi-touch overlay mapped strictly to the video aspect-fit rect
                TouchOverlayView(
                    videoWidth: controller.videoWidth,
                    videoHeight: controller.videoHeight
                ) { action, pid, nx, ny in
                    controller.sendTouch(action: action, pointerId: pid, xNorm: nx, yNorm: ny)
                }
                .ignoresSafeArea()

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

                    Spacer()

                    if showTextBar {
                        chineseInputBar
                    }

                    if settings.hudStyle == .bottomBar && showToolbar {
                        bottomControlBar
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)

                // Draggable floating assistive ball (default clean unobstructed mode)
                if settings.hudStyle == .floatingBall {
                    floatingAssistiveBall(in: geo.size)
                }
            }
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(settings.hudStyle == .floatingBall || !showToolbar)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = settings.keepScreenAwake
            controller.connect()
        }
        .onChange(of: settings.autoCopyRemoteClipboard) { _, newValue in
            controller.autoCopyRemoteClipboard = newValue
        }
        .onChange(of: settings.keepScreenAwake) { _, newValue in
            UIApplication.shared.isIdleTimerDisabled = newValue
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            controller.disconnect(sendBye: true)
        }
        .sheet(isPresented: $showFloatingMenu) {
            floatingControlSheet
        }
        .sheet(isPresented: $showNotifications) {
            NotificationDrawerView(deviceName: device.name, notifications: controller.notifications)
        }
        .sheet(isPresented: $showSettings) {
            AppSettingsView(settings: settings)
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

    // MARK: - Draggable Edge-Snapping Floating Ball

    private func floatingAssistiveBall(in size: CGSize) -> some View {
        let defaultPos = CGPoint(x: max(size.width - 34, 40), y: size.height * 0.62)
        let currentPos = ballPosition ?? defaultPos

        return ZStack(alignment: .topTrailing) {
            ZStack {
                Circle()
                    .fill(.ultraThinMaterial)
                    .frame(width: 48, height: 48)
                    .overlay(
                        Circle()
                            .stroke(Color.white.opacity(0.32), lineWidth: 1.5)
                    )
                Circle()
                    .fill(Color.white.opacity(0.85))
                    .frame(width: 18, height: 18)
            }
            .shadow(color: .black.opacity(0.45), radius: 8, x: 0, y: 3)

            if !controller.notifications.isEmpty {
                Circle()
                    .fill(Color.red)
                    .frame(width: 11, height: 11)
                    .offset(x: -2, y: 2)
            }
        }
        .position(currentPos)
        .highPriorityGesture(
            DragGesture(minimumDistance: 4)
                .onChanged { value in
                    let origin = dragStartPosition ?? currentPos
                    if dragStartPosition == nil { dragStartPosition = origin }
                    let nx = min(max(origin.x + value.translation.width, 28), size.width - 28)
                    let ny = min(max(origin.y + value.translation.height, 64), size.height - 64)
                    ballPosition = CGPoint(x: nx, y: ny)
                }
                .onEnded { _ in
                    defer { dragStartPosition = nil }
                    guard let pos = ballPosition else { return }
                    let snapX: CGFloat = (pos.x < size.width / 2) ? 32 : (size.width - 32)
                    withAnimation(.spring(response: 0.3, dampingFraction: 0.78)) {
                        ballPosition = CGPoint(x: snapX, y: pos.y)
                    }
                }
        )
        .onTapGesture {
            triggerHaptic()
            showFloatingMenu = true
        }
    }

    private var floatingControlSheet: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    // Live Telemetry Summary Pill
                    HStack(spacing: 10) {
                        Circle()
                            .fill(controller.state == .streaming ? Color.green : Color.orange)
                            .frame(width: 9, height: 9)
                        Text(device.name)
                            .font(.headline)
                        Spacer()
                        if controller.state == .streaming {
                            Text("\(controller.telemetry.fps)fps · \(controller.telemetry.rttMs)ms")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.cyan)
                            if controller.telemetry.battery >= 0 {
                                Text("\(controller.telemetry.battery)%\(controller.telemetry.charging ? "⚡" : "")")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.green)
                            }
                        }
                    }
                    .padding(14)
                    .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16))

                    // Primary Android Navigation Row
                    HStack(spacing: 12) {
                        navPill("chevron.left", "返回") {
                            sendKeyAndCloseMenu(.back)
                        }
                        navPill("circle", "主页") {
                            sendKeyAndCloseMenu(.home)
                        }
                        navPill("square.on.square", "多任务") {
                            sendKeyAndCloseMenu(.recents)
                        }
                    }

                    // Quick Action Grid
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 4), spacing: 10) {
                        sheetTile("keyboard", "中文打字") {
                            showFloatingMenu = false
                            showTextBar = true
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                                textInputFocused = true
                            }
                        }
                        sheetTile("doc.on.doc", "发剪贴板") {
                            if let clip = UIPasteboard.general.string, !clip.isEmpty {
                                controller.sendClipboard(clip, paste: false)
                            }
                            showFloatingMenu = false
                        }
                        sheetTile("sun.max.fill", "亮屏唤醒") {
                            controller.wakeDevice()
                            showFloatingMenu = false
                        }
                        sheetTile(
                            controller.physicalScreenOff ? "eye.fill" : "moon.fill",
                            controller.physicalScreenOff ? "恢复亮屏" : "息屏控机"
                        ) {
                            controller.togglePhysicalScreenPower()
                            showFloatingMenu = false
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
                        sheetTile("sparkles.tv", "切换画质") {
                            showFloatingMenu = false
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                                showQualityPicker = true
                            }
                        }
                        sheetTile("bell.fill", "通知(\(controller.notifications.count))") {
                            showFloatingMenu = false
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                                showNotifications = true
                            }
                        }
                        sheetTile("arrow.clockwise", "刷新画面") {
                            triggerHaptic()
                            controller.displayEngine.flushAndAwaitKeyframe()
                            controller.requestVideoReset()
                            showFloatingMenu = false
                        }
                        sheetTile("gearshape", "App 设置") {
                            showFloatingMenu = false
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                                showSettings = true
                            }
                        }
                        sheetTile("clipboard", "复制手机") {
                            if !controller.lastRemoteClipboard.isEmpty {
                                UIPasteboard.general.string = controller.lastRemoteClipboard
                            }
                            showFloatingMenu = false
                        }
                    }

                    Button(role: .destructive) {
                        showFloatingMenu = false
                        exitSession()
                    } label: {
                        Text("结束远控")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(.red)
                }
                .padding(16)
            }
            .navigationTitle("远控快捷面板")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { showFloatingMenu = false }
                }
            }
        }
        .presentationDetents([.medium])
        .presentationDragIndicator(.visible)
    }

    private func navPill(_ icon: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.title3)
                Text(title)
                    .font(.caption.weight(.medium))
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
    }

    private func sheetTile(_ icon: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.headline)
                    .foregroundStyle(.cyan)
                Text(title)
                    .font(.system(size: 11, weight: .medium))
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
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
        controller.disconnect(sendBye: true)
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
                    controller.connect()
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

    private var chineseInputBar: some View {
        HStack(spacing: 8) {
            TextField("输入中文 / 英文后点发送（原生粘贴直出）", text: $textDraft)
                .textFieldStyle(.roundedBorder)
                .focused($textInputFocused)
                .submitLabel(.send)
                .onSubmit {
                    submitText()
                }

            Button("发送") {
                submitText()
            }
            .buttonStyle(.borderedProminent)
            .disabled(textDraft.isEmpty)

            Button {
                if let clip = UIPasteboard.general.string, !clip.isEmpty {
                    controller.sendClipboard(clip, paste: true)
                }
            } label: {
                Image(systemName: "clipboard.fill")
            }
            .buttonStyle(.bordered)

            Button {
                controller.sendKey(.delete)
            } label: {
                Image(systemName: "delete.left")
            }
            .buttonStyle(.bordered)

            Button {
                textInputFocused = false
                showTextBar = false
            } label: {
                Image(systemName: "xmark")
            }
            .buttonStyle(.bordered)
        }
        .padding(8)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
    }

    private func submitText() {
        let value = textDraft
        guard !value.isEmpty else { return }
        triggerHaptic()
        controller.sendText(value)
        textDraft = ""
    }

    private var bottomControlBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                hudButton("chevron.left", "返回") { triggerHaptic(); controller.sendKey(.back) }
                hudButton("circle", "主页") { triggerHaptic(); controller.sendKey(.home) }
                hudButton("square.on.square", "多任务") { triggerHaptic(); controller.sendKey(.recents) }
                hudButton("keyboard", "打字") {
                    showTextBar.toggle()
                    if showTextBar { textInputFocused = true }
                }
                hudButton("doc.on.doc", "发剪贴板") {
                    if let clip = UIPasteboard.general.string, !clip.isEmpty {
                        controller.sendClipboard(clip, paste: false)
                    }
                }
                hudButton("sun.max.fill", "唤醒") { triggerHaptic(); controller.wakeDevice() }
                hudButton(
                    controller.physicalScreenOff ? "eye.fill" : "moon.fill",
                    controller.physicalScreenOff ? "亮屏" : "息屏控"
                ) {
                    triggerHaptic()
                    controller.togglePhysicalScreenPower()
                }
                hudButton("speaker.plus", "音量+") { triggerHaptic(); controller.sendKey(.volumeUp) }
                hudButton("speaker.minus", "音量-") { triggerHaptic(); controller.sendKey(.volumeDown) }
                hudButton("rotate.right", "旋转") { triggerHaptic(); controller.rotateDevice() }
                hudButton("sparkles.tv", "画质") { showQualityPicker = true }
                hudButton("gearshape", "设置") { showSettings = true }
                hudButton("arrow.clockwise", "刷新帧") {
                    triggerHaptic()
                    controller.displayEngine.flushAndAwaitKeyframe()
                    controller.requestVideoReset()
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

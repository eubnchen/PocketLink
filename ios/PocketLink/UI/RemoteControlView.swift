import PocketLinkCore
import SwiftUI
import UIKit

struct RemoteControlView: View {
    let device: PairedDevice
    let onExit: () -> Void

    @StateObject private var controller: WebRtcController
    @State private var showToolbar = true
    @State private var showTextBar = false
    @State private var textDraft = ""
    @State private var showNotifications = false
    @State private var showQualityPicker = false
    @FocusState private var textInputFocused: Bool

    init(device: PairedDevice, onExit: @escaping () -> Void) {
        self.device = device
        self.onExit = onExit
        _controller = StateObject(wrappedValue: WebRtcController(device: device))
    }

    var body: some View {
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

            // Floating HUD & Controls
            VStack {
                topStatusBar
                if let toast = controller.toastBanner {
                    Text(toast)
                        .font(.caption.weight(.medium))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(.ultraThinMaterial, in: Capsule())
                        .transition(.opacity)
                }
                Spacer()
                if showTextBar {
                    chineseInputBar
                }
                if showToolbar {
                    bottomControlBar
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(!showToolbar)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true
            controller.connect()
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            controller.disconnect(sendBye: true)
        }
        .sheet(isPresented: $showNotifications) {
            NotificationDrawerView(deviceName: device.name, notifications: controller.notifications)
        }
        .confirmationDialog("切换远控画质", isPresented: $showQualityPicker, titleVisibility: .visible) {
            ForEach(VideoQualityPreset.presets, id: \.self) { preset in
                Button(preset.label) {
                    controller.applyQuality(preset)
                }
            }
        }
    }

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
                controller.disconnect(sendBye: true)
                onExit()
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
        }
        .padding(8)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
    }

    private func submitText() {
        let value = textDraft
        guard !value.isEmpty else { return }
        controller.sendText(value)
        textDraft = ""
    }

    private var bottomControlBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                hudButton("chevron.left", "返回") { controller.sendKey(.back) }
                hudButton("circle", "主页") { controller.sendKey(.home) }
                hudButton("square.on.square", "多任务") { controller.sendKey(.recents) }
                hudButton("keyboard", "打字") {
                    showTextBar.toggle()
                    if showTextBar { textInputFocused = true }
                }
                hudButton("doc.on.doc", "发剪贴板") {
                    if let clip = UIPasteboard.general.string, !clip.isEmpty {
                        controller.sendClipboard(clip, paste: false)
                    }
                }
                hudButton("sun.max.fill", "唤醒") { controller.wakeDevice() }
                hudButton(
                    controller.physicalScreenOff ? "eye.fill" : "moon.fill",
                    controller.physicalScreenOff ? "亮屏" : "息屏控"
                ) {
                    controller.togglePhysicalScreenPower()
                }
                hudButton("speaker.plus", "音量+") { controller.sendKey(.volumeUp) }
                hudButton("speaker.minus", "音量-") { controller.sendKey(.volumeDown) }
                hudButton("rotate.right", "旋转") { controller.rotateDevice() }
                hudButton("sparkles.tv", "画质") { showQualityPicker = true }
                hudButton("arrow.clockwise", "刷新帧") {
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

import PocketLinkCore
import SwiftUI

/// Deliberately outside the hit-testing tree of the remote touch surface.
struct RemoteProtectionView: View {
    @ObservedObject var controller: WebRtcController
    let end: () -> Void
    @Environment(\.scenePhase) private var scenePhase
    @State private var showPicture = false
    @State private var requesting: Task<Void, Never>?

    private var visibleChallenge: UUID? {
        if controller.lockApproval.phase == .ready {
            guard scenePhase == .active else { return nil }
            // An asleep phone may not produce pictures until the user approves waking it.
            if controller.telemetry.screenOn && controller.screen.waitingForPicture { return nil }
        }
        return controller.lockApproval.id
    }

    private var title: String {
        if controller.waking { return "正在唤醒安卓手机" }
        if controller.lockApproval.phase == .verifying || controller.lockApproval.phase == .ready {
            return "安卓手机已锁定"
        }
        switch controller.screen.lock {
        case .authenticationRequired: return "安卓手机需要本机解锁"
        case .showing: return "安卓仍显示锁屏"
        case .unknown: return "无法确认安卓锁屏状态"
        default: return controller.screen.black ? "检测到黑屏" : "正在等待实时画面"
        }
    }

    private var detail: String {
        if controller.waking { return "正在等待安卓确认亮屏和锁屏状态。" }
        if controller.dismissRequest != nil { return "安卓系统确认解锁后，实时画面将自动恢复。" }
        switch controller.screen.lock {
        case .authenticationRequired:
            switch controller.lockApproval.phase {
            case .ready, .verifying:
                return "请在 iPhone 确认本次唤醒。安卓系统确认解锁后会自动进入远控。"
            case .cancelled:
                return "未通过本机验证，未发出唤醒请求。可重试或结束本次连接。"
            default:
                return "请在安卓手机上使用指纹或密码解锁。解锁后将自动恢复画面。"
            }
        case .showing:
            return "安卓当前无需输入密码。可在 iPhone 验证身份后申请收起锁屏，由安卓系统确认结果。"
        case .unknown:
            return "为避免误触，远程输入已暂停。请检查安卓手机的锁屏状态。"
        default:
            return controller.screen.black
                ? "画面可能受保护或屏幕已熄灭。远程输入已暂停，恢复实时画面后可继续。"
                : "收到新的画面后将恢复控制。"
        }
    }

    var body: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(spacing: 16) {
                    if showPicture, let picture = controller.reference {
                        VStack(spacing: 10) {
                            Label("历史画面 · 只读", systemImage: "clock.arrow.circlepath")
                                .font(.headline)
                                .foregroundStyle(.orange)
                            Text(picture.date.formatted(date: .abbreviated, time: .standard))
                                .font(.subheadline.monospacedDigit())
                            Image(uiImage: picture.image)
                                .resizable().scaledToFit()
                                .frame(maxHeight: geo.size.height * 0.5)
                                .clipShape(RoundedRectangle(cornerRadius: 14))
                                .allowsHitTesting(false)
                                .accessibilityLabel("黑屏前的历史画面，不可操作")
                            Text("键位、金额和收款人可能已变化。请在安卓手机上核对并完成支付。")
                                .font(.footnote)
                            Button("收起参考图") { showPicture = false }
                                .buttonStyle(.borderedProminent)
                        }
                    } else {
                        if controller.screen.waitingForPicture && !controller.screen.black &&
                            (controller.screen.lock == .open || controller.screen.lock == nil) {
                            ProgressView().controlSize(.large)
                        } else {
                            Image(systemName: controller.screen.black ? "eye.slash.fill" : "lock.shield.fill")
                                .font(.system(size: 33))
                                .foregroundStyle(.orange)
                                .accessibilityHidden(true)
                        }
                        Text(title).font(.title3.bold())
                        Text(detail).foregroundStyle(.secondary).font(.subheadline)
                        if let notice = controller.lockNotice ?? controller.toastBanner {
                            Text(notice).font(.footnote).foregroundStyle(.cyan)
                        }
                        if let challenge = controller.lockApproval.id,
                           controller.lockApproval.phase == .cancelled {
                            Button("重新验证\(ControlAccess.name)") {
                                requesting = Task { await controller.verifyLock(challenge, retry: true) }
                            }
                            .buttonStyle(.borderedProminent)
                        }
                        if !controller.waking && controller.screen.canRequestDismissal && controller.dismissRequest == nil {
                            Button("用\(ControlAccess.name)申请收起锁屏") {
                                requesting = Task { await controller.requestDismissal() }
                            }
                            .buttonStyle(.borderedProminent)
                        }
                        if controller.reference != nil {
                            Button("查看黑屏前画面 · 只读") { showPicture = true }
                                .buttonStyle(.borderedProminent)
                        } else if controller.screen.black {
                            Text("暂无可用参考图，请在安卓手机上确认敏感操作。")
                                .font(.footnote).foregroundStyle(.orange)
                        }
                        HStack {
                            if controller.lockApproval.phase == .idle || controller.lockApproval.phase == .verified {
                                Button("亮屏唤醒") { controller.wakeDevice() }
                                    .disabled(controller.waking || controller.dismissRequest != nil)
                            }
                            Button("刷新画面") {
                                controller.displayEngine.flushAndAwaitKeyframe()
                                controller.requestVideoReset()
                            }
                        }.buttonStyle(.bordered)
                    }
                    Button("结束远控", role: .destructive, action: end)
                        .frame(minHeight: 44)
                }
                .multilineTextAlignment(.center)
                .padding(22)
                .frame(maxWidth: 410)
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
                .padding(18)
                .frame(maxWidth: .infinity, minHeight: geo.size.height,
                       alignment: controller.screen.black || showPicture ? .center : .bottom)
            }
        }
        .background(controller.screen.black ? Color.black : Color.black.opacity(0.3))
        .onChange(of: controller.reference == nil) { _, empty in
            if empty { showPicture = false }
        }
        .task(id: visibleChallenge) {
            guard let id = visibleChallenge else { return }
            // Let the remote lock card appear first. The server may also report a
            // local unlock while the stream is starting, which cancels this task.
            do { try await Task.sleep(for: .milliseconds(450)) } catch { return }
            await controller.verifyLock(id, retry: false)
        }
        .onDisappear { requesting?.cancel() }
    }
}

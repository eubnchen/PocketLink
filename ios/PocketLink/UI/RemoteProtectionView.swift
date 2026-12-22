import PocketLinkCore
import SwiftUI
import UIKit

/// The remote touch surface is absent for this entire view. A lock screen stays
/// visible without an app dialog. Protected app video has a separate read-only UI.
struct RemoteProtectionView: View {
    @ObservedObject var controller: WebRtcController
    let end: () -> Void
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.appEnglish) private var isEn
    @State private var showPicture = false
    @State private var showDiagnostics = false
    @State private var requesting: Task<Void, Never>?

    private var visibleChallenge: UUID? {
        // Face ID itself can make the scene inactive. Keep its task alive.
        if controller.lockApproval.phase == .ready &&
            (scenePhase != .active || !controller.canVerifyCurrentLock) { return nil }
        return controller.lockApproval.id
    }

    var body: some View {
        ZStack {
            if showPicture, let picture = controller.reference {
                pictureView(picture)
            } else if controller.screen.showsBlackScreenControls {
                blackScreen
            } else {
                if controller.autoUnlock.inProgress {
                    // Hide the remote keypad video feed on iPhone during automated PIN entry.
                    ZStack {
                        Color(red: 0.03, green: 0.05, blue: 0.10).ignoresSafeArea()
                        Circle()
                            .fill(
                                RadialGradient(
                                    colors: [DashboardInk.green.opacity(0.28), DashboardInk.cyan.opacity(0.12), .clear],
                                    center: .center,
                                    startRadius: 10,
                                    endRadius: 170
                                )
                            )
                            .frame(width: 340, height: 340)
                        VStack(spacing: 14) {
                            Image(systemName: "lock.open.fill")
                                .font(.system(size: 28, weight: .semibold))
                                .foregroundStyle(DashboardInk.green)
                                .frame(width: 68, height: 68)
                                .background(.ultraThinMaterial, in: Circle())
                                .overlay(
                                    Circle().strokeBorder(
                                        LinearGradient(
                                            colors: [.white.opacity(0.65), DashboardInk.green.opacity(0.45)],
                                            startPoint: .topLeading,
                                            endPoint: .bottomTrailing
                                        ),
                                        lineWidth: 1.2
                                    )
                                )
                                .shadow(color: DashboardInk.green.opacity(0.32), radius: 16, y: 6)
                            Text(L("正在安全解锁 \(controller.device.name)…", "Unlocking \(controller.device.name)…", en: isEn))
                                .font(.headline.weight(.bold))
                                .foregroundStyle(.white)
                            Text(L("已隐藏锁屏输入过程，进入桌面后自动显示画面", "Keypad hidden for privacy; screen resumes once unlocked", en: isEn))
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.70))
                                .multilineTextAlignment(.center)
                        }
                        .padding(26)
                        .liquidGlass(radius: 30, tint: DashboardInk.green)
                        .padding(.horizontal, 28)
                    }
                } else {
                    Color.clear
                }
                lockControls
            }
        }
        .onChange(of: controller.reference == nil) { _, empty in
            if empty { showPicture = false }
        }
        .onChange(of: controller.screen.lock) { _, _ in showPicture = false }
        .task(id: visibleChallenge) {
            guard let id = visibleChallenge, controller.lockApproval.phase == .ready else { return }
            await controller.verifyLock(id, retry: false)
        }
        .onDisappear { requesting?.cancel() }
        .sheet(isPresented: $showDiagnostics) {
            SessionDiagnosticsView(controller: controller)
        }
    }

    private var waitingForVideo: Bool {
        controller.screen.waitingForPicture && !controller.screen.black &&
            controller.screen.screenOn == true && controller.lockApproval.phase != .verifying
    }

    private var lockControls: some View {
        VStack {
            HStack(spacing: 8) {
                Button(action: end) { icon("chevron.left") }
                    .accessibilityLabel("结束远控并返回")
                Spacer()
                if controller.autoUnlock.inProgress {
                    HStack(spacing: 7) {
                        ProgressView().tint(.white).controlSize(.small)
                        Text(L("正在解锁手机…", "Unlocking…", en: isEn))
                            .font(.footnote.weight(.medium))
                    }
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(.black.opacity(0.72), in: Capsule())
                } else if waitingForVideo && controller.pictureIssue == nil {
                    HStack(spacing: 7) {
                        ProgressView().tint(.white).controlSize(.small)
                        Text(controller.repairingPicture ? "正在恢复画面" : controller.pictureStage.status)
                            .font(.footnote.weight(.medium)).multilineTextAlignment(.center)
                    }
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(.black.opacity(0.72), in: Capsule())
                    .accessibilityElement(children: .combine)
                }
                if controller.canOfferManualFaceIdUnlock {
                    Button {
                        requesting = Task { await controller.triggerManualFaceIdUnlock() }
                    } label: { icon("faceid") }
                    .accessibilityLabel("使用\(ControlAccess.name)解锁")
                }
                Menu {
                    if let notice = controller.lockNotice {
                        Text(notice)
                    } else if controller.lockApproval.phase == .ready && !controller.screen.canCheckLock {
                        Text("尚未收到可见的锁屏画面，暂不验证。可尝试刷新画面。")
                    } else if controller.screen.waitingForPicture && controller.screen.screenOn == true {
                        Text("正在等待新的实时画面，已暂停输入。")
                    } else if controller.screen.lock == .authenticationRequired {
                        Text("安卓仍要求本机验证，解锁后会自动恢复远控。")
                    } else if controller.screen.lock == .unknown {
                        Text("尚未确认锁屏状态，已暂停输入。")
                    }
                    if controller.lockApproval.dismissalSent && controller.dismissRequest == nil && controller.screen.lock == .showing {
                        Text("本次连接已申请过收起锁屏，不会重复申请。")
                    } else if controller.screen.canRequestDismissal && controller.lockApproval.phase == .idle &&
                                !controller.waking && controller.dismissRequest == nil {
                        Button {
                            requesting = Task { await controller.requestDismissal() }
                        } label: { Label("验证并收起锁屏", systemImage: "lock.open") }
                    }
                    if controller.lockApproval.phase == .idle || controller.lockApproval.phase == .verified ||
                        (controller.lockApproval.phase == .ready && !controller.screen.canCheckLock) {
                        Button { controller.wakeDevice() } label: {
                            Label("亮屏唤醒", systemImage: "sun.max")
                        }
                        .disabled(controller.waking || controller.dismissRequest != nil)
                    }
                    Button(action: refresh) { Label("刷新画面", systemImage: "arrow.clockwise") }
                    Button { showDiagnostics = true } label: {
                        Label("查看连接诊断", systemImage: "stethoscope")
                    }
                    if controller.reference != nil {
                        Button { showPicture = true } label: {
                            Label("查看黑屏前画面 · 只读", systemImage: "clock")
                        }
                    }
                    Button(role: .destructive, action: end) { Label("结束远控", systemImage: "power") }
                } label: {
                    icon(controller.screen.lock == .authenticationRequired || controller.screen.lock == .showing
                         ? "lock.fill" : "ellipsis")
                }
                .accessibilityLabel("锁屏状态与更多操作")
            }
            .buttonStyle(.plain)
            .padding(.horizontal, 10)
            .padding(.top, 4)
            if let banner = controller.autoUnlock.banner {
                VStack(alignment: .leading, spacing: 10) {
                    Text(banner.title)
                        .font(.headline)
                        .foregroundStyle(.primary)
                    Text(banner.message)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    HStack(spacing: 10) {
                        if banner.showManualWake {
                            Button {
                                controller.wakeDevice()
                            } label: {
                                Text("亮屏查看")
                                    .font(.subheadline.weight(.semibold))
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(Color.primary, in: Capsule())
                                    .foregroundStyle(Color(uiColor: .systemBackground))
                            }
                        }
                        Button {
                            controller.dismissUnlockBanner()
                        } label: {
                            Text("知道了")
                                .font(.subheadline.weight(.medium))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(.quaternary, in: Capsule())
                                .foregroundStyle(.primary)
                        }
                    }
                }
                .frame(maxWidth: 380, alignment: .leading)
                .padding(18)
                .liquidGlass(radius: 26, tint: banner.isError ? DashboardInk.coral : DashboardInk.cyan)
                .padding(.horizontal, 16)
                .padding(.top, 6)
            } else if controller.canOfferManualFaceIdUnlock {
                Button {
                    requesting = Task { await controller.triggerManualFaceIdUnlock() }
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "faceid")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(DashboardInk.green)
                        Text(L("使用\(ControlAccess.localizedName(en: isEn))解锁手机", "Unlock with \(ControlAccess.localizedName(en: isEn))", en: isEn))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                    }
                    .padding(.horizontal, 18)
                    .padding(.vertical, 11)
                    .liquidGlassCapsule(tint: DashboardInk.green)
                }
                .padding(.top, 8)
            } else if controller.screen.lock == .authenticationRequired &&
                        !controller.autoUnlock.hostReady &&
                        !controller.autoUnlock.inProgress &&
                        !waitingForVideo {
                HStack(spacing: 10) {
                    Image(systemName: "lock.fill")
                        .font(.caption.weight(.semibold))
                    Text("已锁屏 · 可在安卓端「设置 → 自动解锁」配置密码以启用\(ControlAccess.name)解锁")
                        .font(.caption.weight(.medium))
                        .fixedSize(horizontal: false, vertical: true)
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .background(.black.opacity(0.68), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .padding(.horizontal, 16)
                .padding(.top, 6)
            }
            if waitingForVideo, let issue = controller.pictureIssue {
                VStack(spacing: 10) {
                    Text("连接仍在线").font(.headline)
                    Text(issue).font(.subheadline).foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    HStack(spacing: 10) {
                        Button(action: refresh) {
                            Label("重新启动画面", systemImage: "arrow.clockwise")
                        }.buttonStyle(.borderedProminent)
                        Button { showDiagnostics = true } label: {
                            Label("诊断", systemImage: "stethoscope")
                        }.buttonStyle(.bordered)
                    }
                }
                .padding(16)
                .frame(maxWidth: 360)
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 20))
                .padding(.horizontal, 20)
            }
            Spacer(minLength: 0)
        }
    }

    private func icon(_ symbol: String) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 15, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: 36, height: 36)
            .background(.ultraThinMaterial, in: Circle())
            .overlay(Circle().strokeBorder(.white.opacity(0.36), lineWidth: 1))
            .shadow(color: .black.opacity(0.28), radius: 8, y: 3)
            .frame(width: 44, height: 44)
            .contentShape(Rectangle())
    }

    private func refresh() {
        controller.refreshVideo()
    }

    private var blackScreen: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(spacing: 16) {
                    Image(systemName: "eye.slash.fill")
                        .font(.system(size: 32))
                        .foregroundStyle(.orange)
                        .accessibilityHidden(true)
                    Text(L("远程输入已暂停", "Remote Input Paused", en: isEn)).font(.title3.bold())
                    Text(L("画面可能受保护或屏幕已熄灭。请在安卓手机上核对并完成敏感操作。",
                           "The screen may be protected or turned off. Verify directly on Android for sensitive actions.", en: isEn))
                        .font(.subheadline).foregroundStyle(.secondary)
                    if controller.reference != nil {
                        Button("查看黑屏前画面 · 只读") { showPicture = true }
                            .buttonStyle(.borderedProminent)
                    }
                    HStack {
                        Button("亮屏唤醒") { controller.wakeDevice() }
                        Button("刷新画面", action: refresh)
                    }.buttonStyle(.bordered)
                    Button("结束远控", role: .destructive, action: end).frame(minHeight: 44)
                }
                .padding(22)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 410)
                .frame(maxWidth: .infinity, minHeight: geo.size.height)
            }
        }
        .background(Color.black.ignoresSafeArea())
    }

    private func pictureView(_ picture: ReadOnlyPicture) -> some View {
        GeometryReader { geo in
            ScrollView {
                VStack(spacing: 12) {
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
                    Button("收起参考图") { showPicture = false }.buttonStyle(.borderedProminent)
                    Button("结束远控", role: .destructive, action: end).frame(minHeight: 44)
                }
                .padding(18)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 410)
                .frame(maxWidth: .infinity, minHeight: geo.size.height)
            }
        }
        .background(Color.black.ignoresSafeArea())
    }
}

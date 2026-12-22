import PocketLinkCore
import SwiftUI
import UIKit

struct SessionDiagnosticsView: View {
    @ObservedObject var controller: WebRtcController
    @Environment(\.dismiss) private var dismiss
    @Environment(\.appEnglish) private var isEn
    @State private var copied = false

    var body: some View {
        NavigationStack {
            List {
                Section(L("连接与通道", "Connection & Channel", en: isEn)) {
                    row(L("网络路由", "Route", en: isEn), controller.telemetry.route.rawValue)
                    row(L("安卓后端", "Host Backend", en: isEn), backendLabel(controller.diagnostics.backend))
                    row(L("安卓阶段", "Host Stage", en: isEn), controller.diagnostics.hostStage)
                    if !controller.diagnostics.hostDetail.isEmpty {
                        row(L("错误分类", "Error Detail", en: isEn), controller.diagnostics.hostDetail)
                    }
                    row(L("锁屏 / 亮屏", "Lock / Screen", en: isEn), "\(controller.screen.lock?.rawValue ?? "legacy") / \(powerLabel)")
                    row(L("等待首帧 / 黑帧", "Await Frame / Black", en: isEn), "\(controller.screen.waitingForPicture ? L("是", "Yes", en: isEn) : L("否", "No", en: isEn)) / \(controller.screen.black ? L("是", "Yes", en: isEn) : L("否", "No", en: isEn))")
                    if !controller.diagnostics.lastUnlockStatus.isEmpty {
                        row(L("自动解锁状态", "Auto-Unlock", en: isEn), controller.diagnostics.lastUnlockStatus)
                    }
                }

                Section(L("视频管线计数", "Video Pipeline", en: isEn)) {
                    row(L("安卓已发送", "Host Sent", en: isEn), L("\(controller.diagnostics.hostFramesSent) 帧（关键帧 \(controller.diagnostics.hostKeyframesSent)）", "\(controller.diagnostics.hostFramesSent) frames (\(controller.diagnostics.hostKeyframesSent) IDR)", en: isEn))
                    row(L("iPhone 收到切片", "Chunks Received", en: isEn), "\(controller.diagnostics.chunksReceived)")
                    row(L("iPhone 拼出帧", "Assembled", en: isEn), L("\(controller.diagnostics.framesAssembled)（关键帧 \(controller.diagnostics.keyframesAssembled)）", "\(controller.diagnostics.framesAssembled) (\(controller.diagnostics.keyframesAssembled) IDR)", en: isEn))
                    row(L("主渲染器入队", "Rendered", en: isEn), L("\(controller.diagnostics.framesRendered) 帧（\(controller.diagnostics.displayStatus)）", "\(controller.diagnostics.framesRendered) (\(controller.diagnostics.displayStatus))", en: isEn))
                    if !controller.diagnostics.lastDisplayError.isEmpty {
                        row(L("渲染器错误", "Display Error", en: isEn), controller.diagnostics.lastDisplayError)
                    }
                    row(L("旁路黑帧检测", "Black Monitor", en: isEn), controller.diagnostics.monitorStatus)
                }

                Section(L("关键时间线（相对建连耗时）", "Timeline (Since Connect)", en: isEn)) {
                    if controller.diagnostics.events.isEmpty {
                        Text(L("暂无事件", "No events yet", en: isEn)).foregroundStyle(.secondary)
                    } else {
                        ForEach(Array(controller.diagnostics.events.enumerated()), id: \.offset) { _, event in
                            HStack(alignment: .firstTextBaseline, spacing: 10) {
                                Text("+\(event.elapsedMs)ms")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.secondary)
                                    .frame(width: 72, alignment: .leading)
                                Text(event.label)
                                    .font(.caption.monospaced())
                            }
                        }
                    }
                }

                Section {
                    Button {
                        controller.refreshDiagnostics()
                        UIPasteboard.general.string = controller.formattedDiagnosticsSummary()
                        copied = true
                    } label: {
                        Label(
                            copied ? L("已复制隐私安全诊断摘要", "Copied Privacy-Safe Summary", en: isEn) : L("复制诊断摘要", "Copy Diagnostics Summary", en: isEn),
                            systemImage: copied ? "checkmark.circle.fill" : "doc.on.doc"
                        )
                        .frame(maxWidth: .infinity)
                    }
                } footer: {
                    Text(L("仅包含耗时、计数与状态码，不含密钥、口令、剪贴板、IP 地址或截图。",
                           "Contains only timings, counters, and status codes—no keys, passcodes, clipboard, IPs, or screenshots.", en: isEn))
                }
            }
            .scrollContentBackground(.hidden)
            .background { DashboardBackdrop() }
            .navigationTitle(L("连接诊断", "Diagnostics", en: isEn))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(L("刷新", "Refresh", en: isEn)) { controller.refreshDiagnostics() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("完成", "Done", en: isEn)) { dismiss() }
                }
            }
            .onAppear {
                controller.refreshDiagnostics()
            }
        }
    }

    private var powerLabel: String {
        switch controller.screen.screenOn {
        case true?: return "亮屏"
        case false?: return "息屏"
        case nil: return "未知"
        }
    }

    private func backendLabel(_ raw: String) -> String {
        switch raw {
        case "wireless_adb": return "内置无线调试"
        case "shizuku": return "Shizuku"
        default: return raw.isEmpty ? "待确认" : raw
        }
    }

    private func row(_ title: String, _ value: String) -> some View {
        HStack {
            Text(title)
                .foregroundStyle(.secondary)
            Spacer(minLength: 12)
            Text(value)
                .font(.subheadline.monospaced())
                .multilineTextAlignment(.trailing)
        }
    }
}

import PocketLinkCore
import SwiftUI
import UIKit

struct SessionDiagnosticsView: View {
    @ObservedObject var controller: WebRtcController
    @Environment(\.dismiss) private var dismiss
    @State private var copied = false

    var body: some View {
        NavigationStack {
            List {
                Section("连接与通道") {
                    row("网络路由", controller.telemetry.route.rawValue)
                    row("安卓后端", backendLabel(controller.diagnostics.backend))
                    row("安卓阶段", controller.diagnostics.hostStage)
                    if !controller.diagnostics.hostDetail.isEmpty {
                        row("错误分类", controller.diagnostics.hostDetail)
                    }
                    row("锁屏 / 亮屏", "\(controller.screen.lock?.rawValue ?? "legacy") / \(powerLabel)")
                    row("等待首帧 / 黑帧", "\(controller.screen.waitingForPicture ? "是" : "否") / \(controller.screen.black ? "是" : "否")")
                    if !controller.diagnostics.lastUnlockStatus.isEmpty {
                        row("自动解锁状态", controller.diagnostics.lastUnlockStatus)
                    }
                }

                Section("视频管线计数") {
                    row("安卓已发送", "\(controller.diagnostics.hostFramesSent) 帧（关键帧 \(controller.diagnostics.hostKeyframesSent)）")
                    row("iPhone 收到切片", "\(controller.diagnostics.chunksReceived)")
                    row("iPhone 拼出帧", "\(controller.diagnostics.framesAssembled)（关键帧 \(controller.diagnostics.keyframesAssembled)）")
                    row("主渲染器入队", "\(controller.diagnostics.framesRendered) 帧（\(controller.diagnostics.displayStatus)）")
                    if !controller.diagnostics.lastDisplayError.isEmpty {
                        row("渲染器错误", controller.diagnostics.lastDisplayError)
                    }
                    row("旁路黑帧检测", controller.diagnostics.monitorStatus)
                }

                Section("关键时间线（相对建连耗时）") {
                    if controller.diagnostics.events.isEmpty {
                        Text("暂无事件").foregroundStyle(.secondary)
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
                        Label(copied ? "已复制隐私安全诊断摘要" : "复制诊断摘要", systemImage: copied ? "checkmark.circle.fill" : "doc.on.doc")
                            .frame(maxWidth: .infinity)
                    }
                } footer: {
                    Text("仅包含耗时、计数与状态码，不含密钥、口令、剪贴板、IP 地址或截图。")
                }
            }
            .scrollContentBackground(.hidden)
            .background { DashboardBackdrop() }
            .navigationTitle("连接诊断")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("刷新") { controller.refreshDiagnostics() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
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

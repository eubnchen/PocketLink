import SwiftUI

struct AppSettingsView: View {
    @ObservedObject var settings: AppSettingsStore
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("默认画面质量", selection: $settings.defaultQualityIndex) {
                        ForEach(Array(VideoQualityPreset.presets.enumerated()), id: \.offset) { idx, preset in
                            Text(preset.label).tag(idx)
                        }
                    }
                    Text("进入远控后也可随时在快捷菜单中动态切换画质，无需重新配对。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } header: {
                    Text("视频与清晰度")
                }

                Section {
                    Picker("远控操控栏风格", selection: Binding(
                        get: { settings.hudStyle },
                        set: { settings.hudStyle = $0 }
                    )) {
                        ForEach(RemoteHudStyle.allCases) { style in
                            Text(style.displayName).tag(style)
                        }
                    }

                    if settings.hudStyle == .floatingBall {
                        Text("单击回到安卓桌面，双击查看多任务。按住 3 秒后松开可打开快捷面板，继续按到 5 秒可拖动圆点。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    Toggle("自动同步安卓剪贴板到 iPhone", isOn: $settings.autoCopyRemoteClipboard)
                    Toggle("远控期间保持 iPhone 常亮", isOn: $settings.keepScreenAwake)
                    Toggle("按键触感震动反馈", isOn: $settings.hapticFeedbackEnabled)
                } header: {
                    Text("操控与交互")
                } footer: {
                    Text("关闭「自动同步剪贴板」时，收到手机复制的内容会在顶部轻提示，点击后再写入 iPhone 剪贴板，避免频繁弹出系统粘贴横幅。")
                }

                Section {
                    Label("不占用 iOS 系统 VPN，可与代理工具长期共存", systemImage: "network.badge.shield.half.filled")
                        .font(.subheadline)
                    Label("同 Wi-Fi 自动局域网 P2P 直连，跨网回落 Cloudflare TURN", systemImage: "bolt.horizontal.circle")
                        .font(.subheadline)
                    Label("配对密钥仅存于本机 iOS 钥匙串，信令全程端到端加密", systemImage: "lock.shield")
                        .font(.subheadline)
                } header: {
                    Text("连接与安全特性")
                }

                Section {
                    HStack {
                        Text("版本")
                        Spacer()
                        Text("PocketLink v" + (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "–"))
                            .foregroundStyle(.secondary)
                    }
                } header: {
                    Text("关于")
                }
            }
            .navigationTitle("设置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

import PocketLinkCore
import SwiftUI

struct DeviceListView: View {
    @ObservedObject var store: PairedDeviceStore
    @ObservedObject var settings: AppSettingsStore

    @State private var showScanner = false
    @State private var showSettings = false
    @State private var activeDevice: PairedDevice?
    @State private var renamingDevice: PairedDevice?
    @State private var renameDraft: String = ""

    var body: some View {
        NavigationStack {
            Group {
                if store.devices.isEmpty {
                    ScrollView {
                        VStack(spacing: 22) {
                            Spacer().frame(height: 24)
                            Image(systemName: "iphone.and.arrow.forward")
                                .font(.system(size: 54))
                                .foregroundStyle(.cyan)
                                .padding(22)
                                .background(Color.cyan.opacity(0.12), in: Circle())

                            VStack(spacing: 8) {
                                Text("欢迎使用 PocketLink")
                                    .font(.title2.bold())
                                Text("免账号、端到端加密、不占系统 VPN 的手机远控")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .multilineTextAlignment(.center)
                            }

                            VStack(alignment: .leading, spacing: 12) {
                                stepRow("1", "在安卓手机打开 PocketLink 完成 4 步初始化引导")
                                stepRow("2", "点击下方「扫码配对」扫描安卓端首页二维码")
                                stepRow("3", "点击设备卡片即可随时唤醒并流畅操控")
                            }
                            .padding(18)
                            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18))
                            .padding(.horizontal)

                            VStack(spacing: 12) {
                                Button {
                                    showScanner = true
                                } label: {
                                    Label("扫码配对安卓手机", systemImage: "qrcode.viewfinder")
                                        .font(.headline)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 6)
                                }
                                .buttonStyle(.borderedProminent)
                                .controlSize(.large)

                                Button {
                                    showSettings = true
                                } label: {
                                    Label("查看画质与操控设置", systemImage: "slider.horizontal.3")
                                        .frame(maxWidth: .infinity)
                                }
                                .buttonStyle(.bordered)
                            }
                            .padding(.horizontal)
                        }
                    }
                    .background(Color(.systemGroupedBackground))
                } else {
                    List {
                        Section {
                            ForEach(store.devices) { device in
                                HStack(spacing: 12) {
                                    Button {
                                        activeDevice = device
                                    } label: {
                                        HStack(spacing: 12) {
                                            Image(systemName: "smartphone")
                                                .font(.title2)
                                                .foregroundStyle(.cyan)
                                                .frame(width: 42, height: 42)
                                                .background(Color.cyan.opacity(0.14), in: RoundedRectangle(cornerRadius: 12))

                                            VStack(alignment: .leading, spacing: 3) {
                                                Text(device.name)
                                                    .font(.headline)
                                                    .foregroundStyle(.primary)
                                                Text("点击立即连接 · \(settings.defaultQuality.label)")
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                            }
                                            Spacer()
                                        }
                                        .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)

                                    Menu {
                                        Button {
                                            activeDevice = device
                                        } label: {
                                            Label("立即连接", systemImage: "play.fill")
                                        }
                                        Button {
                                            renameDraft = device.name
                                            renamingDevice = device
                                        } label: {
                                            Label("重命名设备", systemImage: "pencil")
                                        }
                                        Button {
                                            showScanner = true
                                        } label: {
                                            Label("重新扫码更新密钥", systemImage: "qrcode.viewfinder")
                                        }
                                        Divider()
                                        Button(role: .destructive) {
                                            store.remove(id: device.id)
                                        } label: {
                                            Label("删除配对", systemImage: "trash")
                                        }
                                    } label: {
                                        Image(systemName: "ellipsis.circle")
                                            .font(.title3)
                                            .foregroundStyle(.secondary)
                                            .padding(4)
                                    }
                                }
                                .padding(.vertical, 4)
                            }
                            .onDelete { indices in
                                for idx in indices {
                                    store.remove(id: store.devices[idx].id)
                                }
                            }
                        } header: {
                            Text("已配对设备")
                        }

                        Section {
                            Button {
                                showSettings = true
                            } label: {
                                HStack {
                                    Label("画质、剪贴板与悬浮球设置", systemImage: "slider.horizontal.3")
                                    Spacer()
                                    Text(settings.hudStyle == .floatingBall ? "悬浮圆点" : "底部栏")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("PocketLink")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        showSettings = true
                    } label: {
                        Image(systemName: "gearshape")
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showScanner = true
                    } label: {
                        Label("扫码配对", systemImage: "qrcode.viewfinder")
                    }
                }
            }
            .sheet(isPresented: $showScanner) {
                QRScannerSheet { paired in
                    store.upsert(paired)
                }
            }
            .sheet(isPresented: $showSettings) {
                AppSettingsView(settings: settings)
            }
            .alert("重命名设备", isPresented: Binding(
                get: { renamingDevice != nil },
                set: { if !$0 { renamingDevice = nil } }
            )) {
                TextField("设备名称", text: $renameDraft)
                Button("取消", role: .cancel) { renamingDevice = nil }
                Button("保存") {
                    if let target = renamingDevice {
                        store.rename(id: target.id, newName: renameDraft)
                    }
                    renamingDevice = nil
                }
            }
            .fullScreenCover(item: $activeDevice) { device in
                RemoteControlView(device: device, settings: settings) {
                    activeDevice = nil
                }
            }
        }
    }

    private func stepRow(_ number: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text(number)
                .font(.caption.bold())
                .foregroundStyle(.white)
                .frame(width: 22, height: 22)
                .background(Color.cyan, in: Circle())
            Text(text)
                .font(.subheadline)
                .foregroundStyle(.primary)
            Spacer(minLength: 0)
        }
    }
}

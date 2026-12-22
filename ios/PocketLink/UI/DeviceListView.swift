import PocketLinkCore
import SwiftUI

struct DeviceListView: View {
    @ObservedObject var store: PairedDeviceStore
    @ObservedObject var settings: AppSettingsStore
    @ObservedObject private var dashboard = DashboardStore.shared
    @Environment(\.dynamicTypeSize) private var textSize

    @State private var showScanner = false
    @State private var showSettings = false
    @State private var showDevices = false
    @State private var selectedID: String?
    private struct Launch: Identifiable {
        let device: PairedDevice
        let checkLock: Bool
        var id: String { device.id }
    }

    @State private var launch: Launch?
    @State private var renamingDevice: PairedDevice?
    @State private var renameDraft = ""
    @State private var removingDevice: PairedDevice?

    private var selected: PairedDevice? {
        store.devices.first { $0.id == selectedID } ?? store.devices.first
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    header
                    if let device = selected {
                        let snapshot = dashboard.snapshot(for: device.id)
                        deviceSelector(snapshot)
                        DeviceDashboard(snapshot: snapshot) {
                            connectRow(device)
                        }
                        .id(device.id)
                        settingsLink
                    } else {
                        welcome
                    }
                }
                .padding(.horizontal, 18)
                .padding(.top, 10)
                .padding(.bottom, 36)
                .frame(maxWidth: 580)
                .frame(maxWidth: .infinity)
            }
            .background { DashboardBackdrop() }
            .toolbar(.hidden, for: .navigationBar)
            .sheet(isPresented: $showScanner) {
                QRScannerSheet { paired in
                    store.upsert(paired)
                    selectedID = paired.id
                }
            }
            .sheet(isPresented: $showSettings) {
                AppSettingsView(settings: settings)
            }
            .sheet(isPresented: $showDevices) {
                devicePicker
                    .presentationDetents([.medium, .large])
                    .presentationDragIndicator(.visible)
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
            .confirmationDialog("删除配对", isPresented: Binding(
                get: { removingDevice != nil },
                set: { if !$0 { removingDevice = nil } }
            ), titleVisibility: .visible, presenting: removingDevice) { device in
                Button("删除配对", role: .destructive) { store.remove(id: device.id) }
                Button("取消", role: .cancel) {}
            } message: { device in
                Text("删除「\(device.name)」后，需要重新扫码才能连接。")
            }
            .fullScreenCover(item: $launch) { request in
                RemoteControlView(device: request.device, settings: settings, checkLock: request.checkLock) {
                    launch = nil
                }
            }
        }
    }

    private var header: some View {
        HStack(spacing: 10) {
            Text("PocketLink")
                .font(.system(size: 32, weight: .bold, design: .rounded))
                .tracking(-1.1)
                .lineLimit(1)
                .minimumScaleFactor(0.74)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)
            Button { showSettings = true } label: {
                Image(systemName: "gearshape")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(.primary)
                    .frame(width: 44, height: 44)
                    .liquidGlassCapsule()
            }
            .accessibilityLabel("设置")
            Button { showScanner = true } label: {
                Label("扫码配对", systemImage: "qrcode.viewfinder")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.76)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 44)
                    .liquidGlassCapsule(tint: DashboardInk.cyan)
            }
        }
        .buttonStyle(.plain)
    }

    private func deviceSelector(_ snapshot: RemoteDashboard?) -> some View {
        let layout = textSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6))
            : AnyLayout(HStackLayout(spacing: 8))
        return layout {
            Button { showDevices = true } label: {
                HStack(spacing: 5) {
                    Text("已配对设备").fontWeight(.medium)
                    Text("\(store.devices.count)").monospacedDigit()
                    Image(systemName: "chevron.down")
                        .font(.system(size: 10, weight: .bold))
                }
                .font(.subheadline)
                .frame(minHeight: 36)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint("选择或管理设备")
            if !textSize.isAccessibilitySize { Spacer(minLength: 0) }
            Text(DashboardDate.sync(snapshot))
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
                .minimumScaleFactor(0.8)
        }
        .padding(.horizontal, 3)
        .padding(.bottom, -12)
    }

    private func start(_ device: PairedDevice, checkLock: Bool) {
        // All entry points, including "only connect", respect the old owner opt-in.
        guard !settings.needsProtectionReview else {
            showSettings = true
            return
        }
        launch = Launch(device: device, checkLock: checkLock)
    }

    private func connectRow(_ device: PairedDevice) -> some View {
        let review = settings.needsProtectionReview
        return HStack(spacing: 7) {
            Button { start(device, checkLock: settings.checkAndroidLock) } label: {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(device.name)
                            .font(.headline.weight(.bold))
                            .foregroundStyle(.primary)
                            .lineLimit(2)
                        Text(review ? "点此调整旧版连接保护" : "直接连接 · " + settings.defaultQuality.label)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                            .minimumScaleFactor(0.79)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: review ? "gearshape" : "arrow.up.right")
                        .font(.system(size: 17, weight: .bold))
                        .foregroundStyle(Color(red: 0.04, green: 0.16, blue: 0.10))
                        .frame(width: 64, height: 39)
                        .background(LinearGradient(
                            colors: [Color(red: 0.62, green: 1.0, blue: 0.85), DashboardInk.green],
                            startPoint: .top, endPoint: .bottom
                        ), in: Capsule())
                        .overlay(Capsule().strokeBorder(Color.white.opacity(0.76), lineWidth: 1))
                        .shadow(color: DashboardInk.green.opacity(0.36), radius: 10, y: 4)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(review ? "打开设置，确认更改旧版保护" : "连接已配对的安卓手机")
            Menu {
                if review {
                    Button { showSettings = true } label: {
                        Label("调整旧版连接保护", systemImage: "gearshape")
                    }
                } else {
                    Button { start(device, checkLock: true) } label: {
                        Label("锁屏时验证并唤醒", systemImage: "lock")
                    }
                    Button { start(device, checkLock: false) } label: {
                        Label("仅连接，不自动唤醒", systemImage: "play.fill")
                    }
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
                    removingDevice = device
                } label: {
                    Label("删除配对", systemImage: "trash")
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.primary)
                    .frame(width: 40, height: 40)
                    .liquidGlassCapsule()
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("设备选项")
            .tint(.primary)
        }
    }

    private var devicePicker: some View {
        NavigationStack {
            List {
                ForEach(store.devices) { device in
                    Button {
                        selectedID = device.id
                        showDevices = false
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "smartphone").font(.title3)
                            VStack(alignment: .leading, spacing: 5) {
                                Text(device.name).font(.headline)
                                Text(DashboardDate.sync(dashboard.snapshot(for: device.id)))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if device.id == selected?.id {
                                Image(systemName: "checkmark.circle.fill").foregroundStyle(DashboardInk.green)
                            }
                        }
                        .padding(.vertical, 5)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                .onDelete { indices in
                    let ids = indices.map { store.devices[$0].id }
                    for id in ids { store.remove(id: id) }
                    if store.devices.isEmpty { showDevices = false }
                }
            }
            .scrollContentBackground(.hidden)
            .background { DashboardBackdrop() }
            .navigationTitle("已配对设备")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { showDevices = false }
                }
            }
        }
    }

    private var settingsLink: some View {
        Button { showSettings = true } label: {
            HStack(spacing: 10) {
                Image(systemName: "slider.horizontal.3")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(DashboardInk.cyan)
                    .frame(width: 30, height: 30)
                    .background(DashboardInk.cyan.opacity(0.14), in: Circle())
                Text("画质、剪贴板与操控设置")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Spacer(minLength: 0)
                Text(settings.hudStyle == .floatingBall ? "悬浮圆点" : "底部栏")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 4)
                    .background(.primary.opacity(0.07), in: Capsule())
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 13)
            .liquidGlass(radius: 24, elevated: false)
        }
        .buttonStyle(.plain)
    }

    private var welcome: some View {
        VStack(spacing: 20) {
            VStack(alignment: .leading, spacing: 18) {
                VStack(alignment: .leading, spacing: 7) {
                    Image(systemName: "iphone.and.arrow.forward")
                        .font(.title2.weight(.semibold))
                        .padding(14)
                        .background(.ultraThinMaterial, in: Circle())
                        .overlay(Circle().strokeBorder(.white.opacity(0.45), lineWidth: 1))
                    Spacer(minLength: 42)
                    Text("欢迎使用 PocketLink")
                        .font(.title2.bold())
                    Text("免账号、端到端加密、不占系统 VPN 的手机远控")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.86))
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
                .foregroundStyle(.white)
                .background { MistLandscape() }
                .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .strokeBorder(.white.opacity(0.32), lineWidth: 1)
                )
                VStack(alignment: .leading, spacing: 16) {
                    stepRow("1", "在安卓手机打开 PocketLink 完成 4 步初始化引导")
                    stepRow("2", "点击下方「扫码配对」扫描安卓端首页二维码")
                    stepRow("3", "点击设备卡片即可随时唤醒并流畅操控")
                }
                .padding(.horizontal, 10).padding(.bottom, 10)
            }
            .padding(12)
            .liquidGlass(radius: 32)
            Button { showScanner = true } label: {
                Label("扫码配对安卓手机", systemImage: "qrcode.viewfinder")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(Color(red: 0.04, green: 0.16, blue: 0.10))
                    .frame(maxWidth: .infinity, minHeight: 54)
                    .background(
                        LinearGradient(
                            colors: [Color(red: 0.60, green: 1.0, blue: 0.84), DashboardInk.green],
                            startPoint: .top,
                            endPoint: .bottom
                        ),
                        in: Capsule()
                    )
                    .overlay(Capsule().strokeBorder(.white.opacity(0.70), lineWidth: 1))
                    .shadow(color: DashboardInk.green.opacity(0.36), radius: 14, y: 6)
            }
            Button { showSettings = true } label: {
                Label("查看画质与操控设置", systemImage: "slider.horizontal.3")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .liquidGlassCapsule()
            }
        }
        .buttonStyle(.plain)
    }

    private func stepRow(_ number: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text(number)
                .font(.caption.monospacedDigit().bold())
                .foregroundStyle(.white)
                .frame(width: 24, height: 24)
                .background(
                    LinearGradient(
                        colors: [DashboardInk.cyan, DashboardInk.indigo],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    in: Circle()
                )
            Text(text)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

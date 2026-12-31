import PocketLinkCore
import SwiftUI
import UIKit

enum MainTab: Hashable {
    case devices
    case notifications
    case settings
}

struct DeviceListView: View {
    @ObservedObject var store: PairedDeviceStore
    @ObservedObject var settings: AppSettingsStore
    @ObservedObject private var dashboard = DashboardStore.shared
    @StateObject private var presence = DevicePresenceStore()
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.appEnglish) private var isEn

    @State private var activeTab: MainTab = .devices
    @State private var activeIndex: Int = 0
    @State private var activeDeviceId: String?
    @State private var didApplyInitialDevice = false
    @State private var dragOffset: CGFloat = 0
    @State private var horizontalDragging = false
    @State private var periodIndex: Int = 0
    @State private var selectedDayByDevice: [String: Int] = [:]

    @State private var showScanner = false
    @State private var showOrderSheet = false
    @State private var showClockDetail = false
    @State private var renamingDevice: PairedDevice?
    @State private var renameDraft = ""
    @State private var removingDevice: PairedDevice?

    private struct Launch: Identifiable {
        let device: PairedDevice
        let checkLock: Bool
        var id: String { device.id }
    }
    @State private var launch: Launch?

    private var clampedIndex: Int {
        guard !store.devices.isEmpty else { return 0 }
        return max(0, min(store.devices.count - 1, activeIndex))
    }

    private var currentDevice: PairedDevice? {
        guard !store.devices.isEmpty else { return nil }
        return store.devices[clampedIndex]
    }

    private var anyUnreadNotifications: Bool {
        store.devices.contains { device in
            guard let snap = dashboard.snapshot(for: device.id), snap.notificationAccess else {
                return false
            }
            return !snap.notifications.isEmpty
        }
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            DashboardBackdrop()

            VStack(spacing: 0) {
                topHeader
                    .padding(.horizontal, 20)
                    .padding(.top, 10)
                    .padding(.bottom, 8)
                    .frame(maxWidth: 580)

                tabBody
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)

            liquidBottomDock
                .padding(.bottom, 10)
        }
        .onAppear {
            if !didApplyInitialDevice {
                didApplyInitialDevice = true
                activeIndex = store.defaultDeviceIndex
                activeDeviceId = currentDevice?.id
            }
            syncPresence()
        }
        .onChange(of: scenePhase) { _, _ in
            syncPresence()
        }
        .onChange(of: activeIndex) { _, newIndex in
            if store.devices.indices.contains(newIndex) {
                activeDeviceId = store.devices[newIndex].id
            } else {
                activeDeviceId = nil
            }
        }
        .onChange(of: store.devices.map(\.id)) { _, newIds in
            let nextIndex = DeviceOrdering.resolveActiveIndexAfterOrderChange(
                newIds: newIds,
                currentDeviceId: activeDeviceId,
                fallbackIndex: activeIndex
            )
            if nextIndex != activeIndex {
                withAnimation(.spring(response: 0.36, dampingFraction: 0.84)) {
                    activeIndex = nextIndex
                }
            }
            activeDeviceId = newIds.indices.contains(nextIndex) ? newIds[nextIndex] : nil
            syncPresence()
        }
        .onChange(of: launch?.id) { _, newId in
            if newId == nil {
                syncPresence()
            } else {
                presence.suspend()
            }
        }
        .sheet(isPresented: $showScanner) {
            QRScannerSheet { paired in
                store.upsert(paired)
                if let idx = store.devices.firstIndex(where: { $0.id == paired.id }) {
                    activeIndex = idx
                    activeDeviceId = paired.id
                }
                activeTab = .devices
            }
            .preferredColorScheme(settings.themeMode.colorScheme)
            .environment(\.appEnglish, settings.isEnglish)
        }
        .sheet(isPresented: $showOrderSheet) {
            DeviceOrderSheet(
                store: store,
                presence: presence,
                activeDeviceId: currentDevice?.id,
                haptics: settings.hapticFeedbackEnabled
            ) { targetId in
                if let idx = store.devices.firstIndex(where: { $0.id == targetId }) {
                    snapTo(idx)
                }
            }
            .preferredColorScheme(settings.themeMode.colorScheme)
            .environment(\.appEnglish, settings.isEnglish)
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showClockDetail) {
            ClockDetailSheet(snapshot: currentDevice.flatMap { dashboard.snapshot(for: $0.id) })
                .preferredColorScheme(settings.themeMode.colorScheme)
                .environment(\.appEnglish, settings.isEnglish)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .alert(L("重命名设备", "Rename Device", en: isEn), isPresented: Binding(
            get: { renamingDevice != nil },
            set: { if !$0 { renamingDevice = nil } }
        )) {
            TextField(L("设备名称", "Device Name", en: isEn), text: $renameDraft)
            Button(L("取消", "Cancel", en: isEn), role: .cancel) { renamingDevice = nil }
            Button(L("保存", "Save", en: isEn)) {
                if let target = renamingDevice {
                    store.rename(id: target.id, newName: renameDraft)
                }
                renamingDevice = nil
            }
        }
        .confirmationDialog(L("删除配对", "Remove Pairing", en: isEn), isPresented: Binding(
            get: { removingDevice != nil },
            set: { if !$0 { removingDevice = nil } }
        ), titleVisibility: .visible, presenting: removingDevice) { device in
            Button(L("删除配对", "Remove Pairing", en: isEn), role: .destructive) {
                store.remove(id: device.id)
                clampActiveIndex()
            }
            Button(L("取消", "Cancel", en: isEn), role: .cancel) {}
        } message: { device in
            Text(L("删除「\(device.name)」后，需要重新扫码才能连接。",
                   "After removing \"\(device.name)\", you will need to scan its QR code again to connect.", en: isEn))
        }
        .fullScreenCover(item: $launch) { request in
            RemoteControlView(device: request.device, settings: settings, checkLock: request.checkLock) {
                presence.markOnline(request.device.id)
                launch = nil
            }
            .environment(\.appEnglish, settings.isEnglish)
        }
    }

    // MARK: - Top Header (Scan QR strictly on Tab 1 ONLY!)

    private var topHeader: some View {
        HStack(spacing: 10) {
            switch activeTab {
            case .devices:
                Text("PocketLink")
                    .font(.system(size: 28, weight: .bold, design: .rounded))
                    .tracking(-0.8)
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.76)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                Button {
                    showScanner = true
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "plus")
                            .font(.system(size: 13, weight: .bold))
                        Text(L("扫码配对", "Scan QR", en: isEn))
                            .font(.system(size: 13, weight: .semibold))
                    }
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 14)
                    .frame(height: 38)
                    .liquidGlassCapsule()
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L("扫码配对新设备", "Scan QR to pair new device", en: isEn))

            case .notifications:
                Text(L("通知", "Alerts", en: isEn))
                    .font(.system(size: 28, weight: .bold, design: .rounded))
                    .tracking(-0.6)
                    .foregroundStyle(.primary)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                if let currentDevice {
                    Text(currentDevice.name)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 11)
                        .padding(.vertical, 6)
                        .liquidGlassCapsule()
                        .lineLimit(1)
                }

            case .settings:
                Text(L("设置", "Settings", en: isEn))
                    .font(.system(size: 28, weight: .bold, design: .rounded))
                    .tracking(-0.6)
                    .foregroundStyle(.primary)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                Text("v" + (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "2.0.2"))
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
        .frame(minHeight: 40)
    }

    // MARK: - Tab Content

    @ViewBuilder
    private var tabBody: some View {
        switch activeTab {
        case .devices:
            devicesTabView
        case .notifications:
            ScrollView {
                OpticalNotificationsTabView(
                    devices: store.devices,
                    selectedIndex: $activeIndex,
                    dashboard: dashboard,
                    presence: presence,
                    theme: OpticalHeroTheme.forDevice(index: clampedIndex)
                )
                .padding(.horizontal, 20)
                .padding(.top, 10)
                .padding(.bottom, 112)
                .frame(maxWidth: 580)
                .frame(maxWidth: .infinity)
            }
            .scrollClipDisabled()
        case .settings:
            AppSettingsView(settings: settings, deviceStore: store, embedded: true)
        }
    }

    private var devicesTabView: some View {
        ScrollView {
            VStack(spacing: 16) {
                if let device = currentDevice {
                    deviceCarouselSection

                    let snapshot = dashboard.snapshot(for: device.id)
                    let tileLayout = textSize.isAccessibilitySize
                        ? AnyLayout(VStackLayout(spacing: 14))
                        : AnyLayout(HStackLayout(alignment: .top, spacing: 12))

                    tileLayout {
                        OpticalBatteryTile(snapshot: snapshot) {
                            showClockDetail = true
                        }
                        OpticalNotificationTile(snapshot: snapshot) {
                            switchTab(.notifications)
                        }
                    }
                    .padding(.horizontal, 20)
                    .frame(maxWidth: 580)
                    .animation(.easeInOut(duration: 0.24), value: device.id)
                } else {
                    welcomeView
                        .padding(.horizontal, 20)
                        .padding(.top, 6)
                        .frame(maxWidth: 580)
                }
            }
            .padding(.top, 10)
            .padding(.bottom, 114)
            .frame(maxWidth: .infinity)
        }
        .scrollClipDisabled()
    }

    // MARK: - 1:1 Tilted-Arc Multi-Device Carousel

    private var deviceCarouselSection: some View {
        let count = store.devices.count
        return VStack(spacing: 10) {
            GeometryReader { geo in
                let stageW = geo.size.width
                let cardW: CGFloat = count == 1
                    ? min(stageW - 40, 540)
                    : min(stageW - 68, 326)
                let spacing: CGFloat = cardW + 20
                let frac = dragOffset / max(1, spacing)

                ZStack {
                    ForEach(Array(store.devices.enumerated()), id: \.element.id) { idx, device in
                        let rel = CGFloat(idx - clampedIndex) + frac
                        let clamped = max(-1.6, min(1.6, rel))
                        let xShift = count == 1 ? 0 : clamped * spacing
                        let yDrop = count == 1 ? 0 : abs(clamped) * 18
                        let angle = count == 1 ? 0 : Double(clamped) * 10.0
                        let scale = count == 1 ? 1.0 : (1.0 - min(1.0, abs(clamped)) * 0.10)
                        let opacity = abs(rel) > 1.5 ? 0.0 : (1.0 - min(1.0, abs(clamped)) * 0.16)
                        let zOrder = 10.0 - Double(abs(rel)) * 4.0

                        OpticalDeviceHeroCard(
                            device: device,
                            snapshot: dashboard.snapshot(for: device.id),
                            presence: presence.state(for: device.id),
                            qualityLabel: settings.defaultQuality.compactLabel,
                            needsReview: settings.needsProtectionReview,
                            theme: OpticalHeroTheme.forDevice(index: idx),
                            isDefaultHome: count > 1 && store.isDefaultHome(id: device.id),
                            selectedDay: selectedDayBinding(for: device.id),
                            periodIndex: $periodIndex,
                            onConnect: {
                                if idx != clampedIndex {
                                    snapTo(idx)
                                } else {
                                    start(device, checkLock: settings.checkAndroidLock)
                                }
                            },
                            menuContent: {
                                deviceMenu(device)
                            }
                        )
                        .frame(width: cardW)
                        .scaleEffect(scale)
                        .rotationEffect(.degrees(angle), anchor: UnitPoint(x: 0.5, y: 0.78))
                        .offset(x: xShift, y: yDrop)
                        .opacity(opacity)
                        .zIndex(zOrder)
                        .onTapGesture {
                            if idx != clampedIndex {
                                snapTo(idx)
                            }
                        }
                    }
                }
                .frame(width: stageW, height: 286)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 14, coordinateSpace: .local)
                        .onChanged { value in
                            guard count > 1 else { return }
                            let dx = value.translation.width
                            let dy = value.translation.height
                            if !horizontalDragging {
                                guard abs(dx) > abs(dy) * 1.1 else { return }
                                horizontalDragging = true
                            }
                            if (clampedIndex == 0 && dx > 0) || (clampedIndex == count - 1 && dx < 0) {
                                dragOffset = dx * 0.30
                            } else {
                                dragOffset = dx
                            }
                        }
                        .onEnded { value in
                            guard horizontalDragging else { return }
                            horizontalDragging = false
                            let dx = value.translation.width
                            let predicted = value.predictedEndTranslation.width
                            var target = clampedIndex
                            if (dx < -50 || predicted < -110) && clampedIndex < count - 1 {
                                target = clampedIndex + 1
                            } else if (dx > 50 || predicted > 110) && clampedIndex > 0 {
                                target = clampedIndex - 1
                            }
                            snapTo(target)
                        }
                )
            }
            .frame(height: 286)

            if count > 1 {
                ZStack {
                    HStack(spacing: 6) {
                        ForEach(0..<count, id: \.self) { idx in
                            let isSelected = idx == clampedIndex
                            Button {
                                snapTo(idx)
                            } label: {
                                Capsule()
                                    .fill(
                                        isSelected
                                            ? (colorScheme == .dark ? Color.white : Color(red: 0.10, green: 0.14, blue: 0.22))
                                            : (colorScheme == .dark ? Color.white.opacity(0.28) : Color(red: 0.28, green: 0.34, blue: 0.44).opacity(0.36))
                                    )
                                    .frame(width: isSelected ? 22 : 7, height: 6)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(L("切换到第 \(idx + 1) 台设备", "Switch to device \(idx + 1)", en: isEn))
                        }
                    }
                    .animation(.spring(response: 0.32, dampingFraction: 0.80), value: clampedIndex)

                    HStack {
                        Spacer(minLength: 0)
                        Button {
                            if settings.hapticFeedbackEnabled {
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            }
                            showOrderSheet = true
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "arrow.left.arrow.right")
                                    .font(.system(size: 10.5, weight: .semibold))
                                Text(L("排序", "Order", en: isEn))
                                    .font(.system(size: 11.5, weight: .semibold))
                            }
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 11)
                            .frame(height: 28)
                            .liquidGlassCapsule()
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(L("调整主界面设备排序", "Reorder home screen devices", en: isEn))
                    }
                }
                .padding(.horizontal, 20)
                .frame(maxWidth: 580)
            }
        }
    }

    // MARK: - iOS 27 Liquid Glass Icon-Only Bottom Dock (Devices · Notifications · Settings)

    private var liquidBottomDock: some View {
        HStack(spacing: 6) {
            dockButton(tab: .devices, symbol: "iphone", label: L("设备", "Devices", en: isEn), showDot: false)
            dockButton(tab: .notifications, symbol: "bell", label: L("通知", "Alerts", en: isEn), showDot: anyUnreadNotifications)
            dockButton(tab: .settings, symbol: "gearshape", label: L("设置", "Settings", en: isEn), showDot: false)
        }
        .padding(6)
        .liquidGlassDock()
    }

    private func dockButton(tab: MainTab, symbol: String, label: String, showDot: Bool) -> some View {
        let selected = activeTab == tab
        let dark = colorScheme == .dark
        return Button {
            switchTab(tab)
        } label: {
            ZStack(alignment: .topTrailing) {
                Image(systemName: selected ? filledSymbol(for: symbol) : symbol)
                    .font(.system(size: 19, weight: selected ? .semibold : .medium))
                    .foregroundStyle(
                        selected
                            ? (dark ? Color.white : Color(red: 0.06, green: 0.09, blue: 0.15))
                            : (dark ? Color.white.opacity(0.64) : Color(red: 0.26, green: 0.32, blue: 0.42))
                    )
                    .frame(width: 58, height: 44)
                    .background {
                        if selected {
                            Capsule()
                                .fill(
                                    LinearGradient(
                                        colors: dark
                                            ? [Color.white.opacity(0.32), Color.white.opacity(0.14)]
                                            : [Color.white.opacity(0.98), Color(red: 0.92, green: 0.96, blue: 1.0).opacity(0.86)],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    )
                                )
                                .overlay(
                                    Capsule().strokeBorder(
                                        dark ? Color.white.opacity(0.45) : Color.white,
                                        lineWidth: 1
                                    )
                                )
                                .shadow(color: Color.black.opacity(dark ? 0.34 : 0.12), radius: 8, y: 3)
                        }
                    }
                    .contentShape(Capsule())

                if showDot {
                    Circle()
                        .fill(DashboardInk.coral)
                        .frame(width: 8, height: 8)
                        .overlay(Circle().strokeBorder(.white, lineWidth: 1.25))
                        .offset(x: -14, y: 9)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func filledSymbol(for symbol: String) -> String {
        switch symbol {
        case "bell": return "bell.fill"
        case "gearshape": return "gearshape.fill"
        default: return symbol
        }
    }

    // MARK: - Device Menu & Empty Welcome

    @ViewBuilder
    private func deviceMenu(_ device: PairedDevice) -> some View {
        if settings.needsProtectionReview {
            Button { switchTab(.settings) } label: {
                Label(L("调整旧版连接保护", "Review Legacy Protection", en: isEn), systemImage: "gearshape")
            }
        } else {
            Button { start(device, checkLock: true) } label: {
                Label(L("锁屏时验证并唤醒", "Verify & Wake When Locked", en: isEn), systemImage: "lock")
            }
            Button { start(device, checkLock: false) } label: {
                Label(L("仅连接，不自动唤醒", "Connect Without Auto-Wake", en: isEn), systemImage: "play.fill")
            }
        }
        Button {
            showClockDetail = true
        } label: {
            Label(L("查看锁屏时钟快照", "Lock Clock Snapshot", en: isEn), systemImage: "clock")
        }
        Button {
            renameDraft = device.name
            renamingDevice = device
        } label: {
            Label(L("重命名设备", "Rename Device", en: isEn), systemImage: "pencil")
        }
        Button {
            showScanner = true
        } label: {
            Label(L("重新扫码更新密钥", "Rescan QR to Update Key", en: isEn), systemImage: "qrcode.viewfinder")
        }
        if store.devices.count > 1,
           let idx = store.devices.firstIndex(where: { $0.id == device.id }) {
            let count = store.devices.count
            let isDefault = store.isDefaultHome(id: device.id)
            Divider()
            if idx > 0 {
                Button {
                    moveDevice(device.id, delta: -1)
                } label: {
                    Label(L("向左移一位", "Move Left", en: isEn), systemImage: "arrow.left")
                }
            }
            if idx < count - 1 {
                Button {
                    moveDevice(device.id, delta: 1)
                } label: {
                    Label(L("向右移一位", "Move Right", en: isEn), systemImage: "arrow.right")
                }
            }
            if count >= 3 && idx != DeviceOrdering.centerIndex(count: count) {
                Button {
                    moveDeviceToCenter(device.id)
                } label: {
                    Label(L("移到正中位置", "Move to Center", en: isEn), systemImage: "arrow.left.and.right.circle")
                }
            }
            Button {
                if settings.hapticFeedbackEnabled {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                }
                store.toggleDefaultDevice(id: device.id)
            } label: {
                Label(
                    isDefault
                        ? L("取消默认首屏", "Clear Default Home", en: isEn)
                        : L("设为默认首屏", "Set as Default Home", en: isEn),
                    systemImage: isDefault ? "star.slash" : "star.fill"
                )
            }
            Button {
                showOrderSheet = true
            } label: {
                Label(L("调整设备排序…", "Reorder Devices…", en: isEn), systemImage: "arrow.up.arrow.down")
            }
        }
        Divider()
        Button(role: .destructive) {
            removingDevice = device
        } label: {
            Label(L("删除配对", "Remove Pairing", en: isEn), systemImage: "trash")
        }
    }

    private var welcomeView: some View {
        VStack(spacing: 18) {
            VStack(alignment: .leading, spacing: 18) {
                VStack(alignment: .leading, spacing: 8) {
                    Image(systemName: "iphone.and.arrow.forward")
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(14)
                        .background(.white.opacity(0.14), in: Circle())
                        .overlay(Circle().strokeBorder(.white.opacity(0.38), lineWidth: 1))
                    Spacer(minLength: 28)
                    Text(L("欢迎使用 PocketLink", "Welcome to PocketLink", en: isEn))
                        .font(.title2.bold())
                        .foregroundStyle(.white)
                    Text(L("免账号、端到端加密、不占系统 VPN 的手机远控",
                           "Account-free, end-to-end encrypted remote control without using iOS VPN", en: isEn))
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.80))
                }

                Divider().overlay(.white.opacity(0.16))

                VStack(alignment: .leading, spacing: 14) {
                    welcomeStep("1", L("在安卓手机打开 PocketLink 完成 4 步初始化引导",
                                       "Open PocketLink on Android and complete the 4-step setup wizard", en: isEn))
                    welcomeStep("2", L("点击下方「扫码配对」扫描安卓端首页二维码",
                                       "Tap Scan QR below and scan the QR code on Android", en: isEn))
                    welcomeStep("3", L("点击设备卡片即可随时唤醒并流畅操控",
                                       "Tap the device card anytime to wake and control smoothly", en: isEn))
                }
            }
            .padding(22)
            .opticalHeroGlass(radius: 34)

            Button {
                showScanner = true
            } label: {
                Label(L("扫码配对安卓手机", "Scan QR to Pair Android", en: isEn), systemImage: "qrcode.viewfinder")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 54)
                    .opticalTileGlass(radius: 26, palette: .batteryHigh)
            }
            .buttonStyle(.plain)
        }
    }

    private func welcomeStep(_ number: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text(number)
                .font(.caption.monospacedDigit().bold())
                .foregroundStyle(Color(red: 0.08, green: 0.12, blue: 0.18))
                .frame(width: 24, height: 24)
                .background(Color.white, in: Circle())
            Text(text)
                .font(.subheadline)
                .foregroundStyle(.white.opacity(0.84))
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    // MARK: - Actions & Helpers

    private func selectedDayBinding(for deviceId: String) -> Binding<Int> {
        Binding(
            get: {
                if let saved = selectedDayByDevice[deviceId] {
                    return saved
                }
                let zone = dashboard.snapshot(for: deviceId)?.timeZone ?? .current
                return DashboardDate.mondayWeekdayIndex(zone: zone)
            },
            set: { newValue in
                selectedDayByDevice[deviceId] = max(0, min(6, newValue))
            }
        )
    }

    private func switchTab(_ tab: MainTab) {
        if activeTab != tab && settings.hapticFeedbackEnabled {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
            activeTab = tab
        }
    }

    private func snapTo(_ index: Int) {
        guard !store.devices.isEmpty else { return }
        let safe = max(0, min(store.devices.count - 1, index))
        let changed = safe != clampedIndex
        if changed && settings.hapticFeedbackEnabled {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        withAnimation(.spring(response: 0.42, dampingFraction: 0.82)) {
            activeIndex = safe
            activeDeviceId = store.devices[safe].id
            dragOffset = 0
        }
    }

    private func moveDevice(_ id: String, delta: Int) {
        if settings.hapticFeedbackEnabled {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        activeDeviceId = id
        withAnimation(.spring(response: 0.36, dampingFraction: 0.84)) {
            store.move(id: id, delta: delta)
        }
    }

    private func moveDeviceToCenter(_ id: String) {
        if settings.hapticFeedbackEnabled {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        activeDeviceId = id
        withAnimation(.spring(response: 0.36, dampingFraction: 0.84)) {
            store.moveToCenter(id: id)
        }
    }

    private func clampActiveIndex() {
        if store.devices.isEmpty {
            activeIndex = 0
            activeDeviceId = nil
        } else if activeIndex >= store.devices.count {
            activeIndex = store.devices.count - 1
            activeDeviceId = store.devices[activeIndex].id
        } else {
            activeDeviceId = store.devices[activeIndex].id
        }
    }

    private func syncPresence() {
        let shouldWatch = scenePhase == .active && launch == nil
        presence.sync(devices: store.devices, active: shouldWatch)
    }

    private func start(_ device: PairedDevice, checkLock: Bool) {
        guard !settings.needsProtectionReview else {
            switchTab(.settings)
            return
        }
        presence.suspend()
        launch = Launch(device: device, checkLock: checkLock)
    }
}

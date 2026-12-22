import PocketLinkCore
import SwiftUI

enum DashboardDate {
    static func text(_ date: Date, zone: TimeZone, format: String) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = zone
        formatter.dateFormat = format
        return formatter.string(from: date)
    }

    static func sync(_ snapshot: RemoteDashboard?) -> String {
        guard let snapshot else { return "连接后同步" }
        let stamp = text(snapshot.updatedAt, zone: snapshot.timeZone, format: "M月d日 HH:mm")
        return "上次同步 \(stamp)"
    }

    /// Returns 0...6 for Monday...Sunday in the given timezone.
    static func mondayWeekdayIndex(for date: Date = Date(), zone: TimeZone = .current) -> Int {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let weekday = cal.component(.weekday, from: date)
        return (weekday + 5) % 7
    }

    static func compactDuration(seconds: Int) -> String {
        let clamped = max(0, seconds)
        let hours = clamped / 3600
        let mins = (clamped % 3600) / 60
        if hours > 0 {
            return String(format: "%02d:%02d", hours, mins)
        }
        return "\(mins)m"
    }

    static func dayMinutesLabel(seconds: Int) -> String {
        let clamped = max(0, seconds)
        if clamped == 0 { return "0m" }
        if clamped < 60 { return "<1m" }
        let hours = clamped / 3600
        let mins = (clamped % 3600) / 60
        if hours > 0 {
            return mins > 0 ? "\(hours)h\(mins)m" : "\(hours)h"
        }
        return "\(mins)m"
    }
}

/// Optical frosted squircle hero card (Scheme 2):
/// Device name + real-time Online/Offline indicator + hairline ↗ connect +
/// interactive Mon–Sun glowing Bezier usage curve + period switcher.
struct OpticalDeviceHeroCard<MenuContent: View>: View {
    let device: PairedDevice
    let snapshot: RemoteDashboard?
    let presence: DevicePresenceState
    let qualityLabel: String
    let needsReview: Bool
    @Binding var selectedDay: Int
    @Binding var periodIndex: Int
    let onConnect: () -> Void
    @ViewBuilder let menuContent: () -> MenuContent

    private let days = ["一", "二", "三", "四", "五", "六", "日"]

    private var weekSeconds: [Int] {
        if let week = snapshot?.weekSec, week.count == 7 {
            return week
        }
        return Array(repeating: 0, count: 7)
    }

    private var periodTitleAndValue: String {
        var cal = Calendar(identifier: .gregorian)
        if let snapshot { cal.timeZone = snapshot.timeZone }
        let stale = snapshot.map { !cal.isDateInToday($0.updatedAt) } ?? false
        let labels = stale ? ["当日", "当周", "当月", "累计"] : ["今日", "本周", "本月", "累计"]
        let idx = max(0, min(3, periodIndex))
        let label = labels[idx]
        guard let items = snapshot?.durationSec, items.indices.contains(idx) else {
            return "\(label) —"
        }
        return "\(label) \(DashboardDate.compactDuration(seconds: items[idx]))"
    }

    private var selectedDayLabel: String {
        let safeDay = max(0, min(6, selectedDay))
        let sec = weekSeconds[safeDay]
        return "周\(days[safeDay]) \(DashboardDate.dayMinutesLabel(seconds: sec))"
    }

    var body: some View {
        VStack(spacing: 12) {
            // Top Row: Device Name + Live Presence + Menu + Hairline Connect Orb
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 5) {
                    Text(device.name)
                        .font(.system(size: 18, weight: .semibold, design: .rounded))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)

                    HStack(spacing: 7) {
                        PresenceStatusBadge(state: presence)
                        TimelineView(.everyMinute) { timeline in
                            let zone = snapshot?.timeZone ?? .current
                            Text("\(DashboardDate.text(timeline.date, zone: zone, format: "HH:mm")) · \(qualityLabel)")
                                .font(.system(size: 11, weight: .medium).monospacedDigit())
                                .foregroundStyle(.white.opacity(0.62))
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        }
                    }
                }

                Spacer(minLength: 4)

                HStack(spacing: 8) {
                    Menu {
                        menuContent()
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(.white.opacity(0.88))
                            .frame(width: 36, height: 36)
                            .background(.white.opacity(0.10), in: Circle())
                            .overlay(Circle().strokeBorder(.white.opacity(0.28), lineWidth: 1))
                    }
                    .accessibilityLabel("设备选项")

                    Button(action: onConnect) {
                        Image(systemName: needsReview ? "gearshape" : "arrow.up.right")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 42, height: 42)
                            .background(
                                Circle()
                                    .fill(presence == .online ? DashboardInk.green.opacity(0.24) : Color.white.opacity(0.11))
                            )
                            .overlay(
                                Circle()
                                    .strokeBorder(
                                        presence == .online ? DashboardInk.green.opacity(0.75) : Color.white.opacity(0.45),
                                        lineWidth: 1.1
                                    )
                            )
                    }
                    .buttonStyle(ScalePressButtonStyle())
                    .accessibilityLabel(needsReview ? "调整连接保护" : "一键连接 \(device.name)")
                }
            }

            // Interactive Glowing Bezier Usage Curve (Mon–Sun)
            OpticalUsageCurveView(
                weekSeconds: weekSeconds,
                selectedDay: max(0, min(6, selectedDay))
            )
            .frame(height: 72)

            // 7 Circular Mon–Sun Selector Buttons
            HStack(spacing: 0) {
                ForEach(0..<7, id: \.self) { day in
                    let isSelected = day == max(0, min(6, selectedDay))
                    Button {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.78)) {
                            selectedDay = day
                        }
                    } label: {
                        Text(days[day])
                            .font(.system(size: 11, weight: isSelected ? .bold : .semibold))
                            .foregroundStyle(isSelected ? Color(red: 0.08, green: 0.11, blue: 0.16) : .white.opacity(0.72))
                            .frame(width: 30, height: 30)
                            .background {
                                if isSelected {
                                    Circle()
                                        .fill(Color.white)
                                        .shadow(color: .white.opacity(0.42), radius: 6, y: 2)
                                } else {
                                    Circle()
                                        .fill(Color.white.opacity(0.04))
                                        .overlay(Circle().strokeBorder(.white.opacity(0.26), lineWidth: 1))
                                }
                            }
                            .scaleEffect(isSelected ? 1.06 : 1.0)
                    }
                    .buttonStyle(.plain)
                    .frame(maxWidth: .infinity)
                    .accessibilityLabel("周\(days[day])")
                }
            }

            // Bottom Period Switcher Row (< 今日 01:28 · 周三 45m >)
            HStack(spacing: 10) {
                Button {
                    withAnimation(.easeInOut(duration: 0.2)) {
                        periodIndex = (periodIndex + 3) % 4
                    }
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.74))
                        .frame(width: 28, height: 26)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("上一个统计周期")

                Text("\(periodTitleAndValue) · \(selectedDayLabel)")
                    .font(.system(size: 12, weight: .medium, design: .monospaced))
                    .foregroundStyle(.white.opacity(0.88))
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
                    .contentTransition(.numericText())

                Button {
                    withAnimation(.easeInOut(duration: 0.2)) {
                        periodIndex = (periodIndex + 1) % 4
                    }
                } label: {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.74))
                        .frame(width: 28, height: 26)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("下一个统计周期")
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 18)
        .opticalHeroGlass(radius: 34)
    }
}

/// Real-time Online / Offline indicator with gentle emerald breathing halo when online.
struct PresenceStatusBadge: View {
    let state: DevicePresenceState
    @State private var pulsing = false

    private var label: String {
        switch state {
        case .online: return "在线"
        case .offline: return "离线"
        case .checking: return "检测中"
        }
    }

    private var dotColor: Color {
        switch state {
        case .online: return DashboardInk.green
        case .offline: return Color.white.opacity(0.45)
        case .checking: return DashboardInk.amber
        }
    }

    private var textColor: Color {
        switch state {
        case .online: return Color(red: 0.56, green: 0.98, blue: 0.80)
        case .offline: return Color.white.opacity(0.58)
        case .checking: return Color(red: 1.0, green: 0.84, blue: 0.55)
        }
    }

    var body: some View {
        HStack(spacing: 5) {
            ZStack {
                if state == .online {
                    Circle()
                        .fill(dotColor.opacity(0.42))
                        .frame(width: pulsing ? 13 : 7, height: pulsing ? 13 : 7)
                        .opacity(pulsing ? 0 : 0.9)
                        .animation(.easeOut(duration: 1.8).repeatForever(autoreverses: false), value: pulsing)
                }
                Circle()
                    .fill(dotColor)
                    .frame(width: 6.5, height: 6.5)
            }
            .frame(width: 12, height: 12)

            Text(label)
                .font(.system(size: 11.5, weight: .semibold))
                .foregroundStyle(textColor)
        }
        .onAppear {
            if state == .online { pulsing = true }
        }
        .onChange(of: state) { _, newState in
            pulsing = (newState == .online)
        }
    }
}

/// Smooth luminous Bezier curve with optical focus lens aligned to Mon–Sun points.
private struct OpticalUsageCurveView: View {
    let weekSeconds: [Int]
    let selectedDay: Int

    var body: some View {
        GeometryReader { geo in
            let w = max(1, geo.size.width)
            let h = max(1, geo.size.height)
            let insetX: CGFloat = 15
            let topPad: CGFloat = 14
            let bottomLineY = h - 10
            let peak = CGFloat(max(weekSeconds.max() ?? 0, 60))
            let hasAny = weekSeconds.contains { $0 > 0 }

            let points: [CGPoint] = (0..<7).map { idx in
                let x = insetX + (CGFloat(idx) / 6.0) * max(1, w - insetX * 2)
                let val = weekSeconds.indices.contains(idx) ? CGFloat(max(0, weekSeconds[idx])) : 0
                let norm: CGFloat = hasAny ? (val / peak) : 0.14
                let y = bottomLineY - norm * (bottomLineY - topPad)
                return CGPoint(x: x, y: y)
            }
            let focus = points[max(0, min(6, selectedDay))]

            ZStack {
                Canvas { context, size in
                    // Horizontal dashed reference baselines
                    for guideY in [bottomLineY, topPad + (bottomLineY - topPad) * 0.48] {
                        var guide = Path()
                        guide.move(to: CGPoint(x: 4, y: guideY))
                        guide.addLine(to: CGPoint(x: size.width - 4, y: guideY))
                        context.stroke(
                            guide,
                            with: .color(.white.opacity(guideY == bottomLineY ? 0.22 : 0.11)),
                            style: StrokeStyle(lineWidth: 1, dash: [2.5, 3.5])
                        )
                    }

                    // Smooth cubic midpoint Bezier curve
                    var curve = Path()
                    if let first = points.first {
                        curve.move(to: first)
                        for idx in 0..<(points.count - 1) {
                            let p0 = points[idx]
                            let p1 = points[idx + 1]
                            let midX = (p0.x + p1.x) * 0.5
                            curve.addCurve(
                                to: p1,
                                control1: CGPoint(x: midX, y: p0.y),
                                control2: CGPoint(x: midX, y: p1.y)
                            )
                        }
                    }

                    // Soft luminous bloom beneath stroke
                    context.stroke(
                        curve,
                        with: .color(.white.opacity(0.24)),
                        style: StrokeStyle(lineWidth: 5.0, lineCap: .round, lineJoin: .round)
                    )
                    // Primary crisp optical line
                    context.stroke(
                        curve,
                        with: .color(.white.opacity(0.92)),
                        style: StrokeStyle(lineWidth: 1.75, lineCap: .round, lineJoin: .round)
                    )
                }

                // Animated vertical drop hairline + optical focus lens
                Path { path in
                    path.move(to: CGPoint(x: focus.x, y: focus.y + 4))
                    path.addLine(to: CGPoint(x: focus.x, y: bottomLineY))
                }
                .stroke(Color.white.opacity(0.62), style: StrokeStyle(lineWidth: 1, dash: [2.5, 2.5]))

                ZStack {
                    Circle()
                        .fill(Color.white.opacity(0.18))
                        .frame(width: 22, height: 22)
                    Circle()
                        .strokeBorder(Color.white.opacity(0.64), lineWidth: 1)
                        .frame(width: 22, height: 22)
                    Circle()
                        .fill(Color.white)
                        .frame(width: 6, height: 6)
                        .shadow(color: .white.opacity(0.85), radius: 5)
                }
                .position(focus)
            }
            .animation(.spring(response: 0.34, dampingFraction: 0.78), value: selectedDay)
        }
        .accessibilityHidden(true)
    }
}

/// Scheme 2 Lower Left Optical Card (matching 34pt squircle rounded corners — NOT a capsule!):
/// Battery luminous readout + progress strip + lock-clock status tap entry.
struct OpticalBatteryTile: View {
    let snapshot: RemoteDashboard?
    let onOpenClockDetail: () -> Void

    private var charge: Int? {
        guard let value = snapshot?.battery, (0...100).contains(value) else { return nil }
        return value
    }

    private var palette: OpticalTilePalette {
        guard let charge else { return .emerald }
        return charge <= 25 ? .amber : .emerald
    }

    private var statusTag: String {
        guard let charge else { return "待同步" }
        if charge >= 80 { return "电量充足" }
        if charge <= 25 { return "低电量" }
        return "状态良好"
    }

    var body: some View {
        Button(action: onOpenClockDetail) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 6) {
                    Text("设备电量")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.84))
                    Spacer(minLength: 4)
                    Text(statusTag)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.92))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3.5)
                        .background(.white.opacity(0.14), in: Capsule())
                        .overlay(Capsule().strokeBorder(.white.opacity(0.32), lineWidth: 0.75))
                        .lineLimit(1)
                }

                Spacer(minLength: 4)

                HStack(alignment: .firstTextBaseline, spacing: 2) {
                    Text(charge.map { "\($0)" } ?? "—")
                        .font(.system(size: 36, weight: .bold, design: .monospaced))
                        .tracking(-1.0)
                        .foregroundStyle(.white)
                        .shadow(color: .white.opacity(0.55), radius: 8)
                        .contentTransition(.numericText())
                    if charge != nil {
                        Text("%")
                            .font(.system(size: 15, weight: .semibold, design: .monospaced))
                            .foregroundStyle(.white.opacity(0.82))
                    }
                }

                Spacer(minLength: 4)

                VStack(alignment: .leading, spacing: 7) {
                    GeometryReader { geo in
                        let fraction = CGFloat(charge ?? 0) / 100.0
                        ZStack(alignment: .leading) {
                            Capsule()
                                .fill(Color.white.opacity(0.20))
                            if fraction > 0 {
                                Capsule()
                                    .fill(Color.white.opacity(0.92))
                                    .frame(width: max(10, geo.size.width * fraction))
                                    .shadow(color: .white.opacity(0.50), radius: 5)
                            }
                        }
                    }
                    .frame(height: 8)

                    HStack(spacing: 5) {
                        Circle()
                            .fill(snapshot?.captureEnabled == true ? Color.white : Color.white.opacity(0.45))
                            .frame(width: 6, height: 6)
                        Text(snapshot == nil ? "连接后同步" : (snapshot?.captureEnabled == true ? "锁屏时钟已开启" : "锁屏时钟已关闭"))
                            .font(.system(size: 11, weight: .medium))
                            .foregroundStyle(.white.opacity(0.78))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                }
            }
            .frame(maxWidth: .infinity, minHeight: 174, alignment: .topLeading)
            .padding(16)
            .opticalTileGlass(radius: 34, palette: palette)
            .contentShape(RoundedRectangle(cornerRadius: 34, style: .continuous))
        }
        .buttonStyle(ScalePressButtonStyle())
        .accessibilityHint("查看锁屏时钟快照详情")
    }
}

/// Scheme 2 Lower Right Optical Card (matching 34pt squircle rounded corners — NOT a capsule!):
/// Android notification count + top 3 per-app breakdown inside a frosted inner panel.
struct OpticalNotificationTile: View {
    let snapshot: RemoteDashboard?
    let onOpenNotifications: () -> Void

    private let dotColors: [Color] = [
        Color(red: 0.28, green: 0.90, blue: 0.65),
        Color(red: 0.34, green: 0.78, blue: 0.98),
        Color(red: 0.98, green: 0.76, blue: 0.28)
    ]

    private var totalCount: Int {
        guard let snapshot, snapshot.notificationAccess else { return 0 }
        return snapshot.notifications.reduce(0) { $0 + $1.count }
    }

    var body: some View {
        Button(action: onOpenNotifications) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 6) {
                    Text("安卓通知")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.84))
                    Spacer(minLength: 4)
                    Image(systemName: "arrow.up.right")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.white.opacity(0.82))
                }

                HStack(alignment: .firstTextBaseline, spacing: 3) {
                    if let snapshot, snapshot.notificationAccess {
                        Text("\(totalCount)")
                            .font(.system(size: 32, weight: .bold, design: .monospaced))
                            .tracking(-0.8)
                            .foregroundStyle(.white)
                            .shadow(color: .white.opacity(0.55), radius: 8)
                            .contentTransition(.numericText())
                        Text("条")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.white.opacity(0.82))
                    } else {
                        Text("—")
                            .font(.system(size: 32, weight: .bold, design: .monospaced))
                            .foregroundStyle(.white.opacity(0.9))
                    }
                }

                Spacer(minLength: 0)

                VStack(alignment: .leading, spacing: 5) {
                    if let snapshot, snapshot.notificationAccess, !snapshot.notifications.isEmpty {
                        ForEach(Array(snapshot.notifications.prefix(3).enumerated()), id: \.offset) { index, app in
                            HStack(spacing: 6) {
                                Circle()
                                    .fill(dotColors[index % dotColors.count])
                                    .frame(width: 6, height: 6)
                                Text(app.name)
                                    .font(.system(size: 11, weight: .medium))
                                    .foregroundStyle(.white.opacity(0.92))
                                    .lineLimit(1)
                                Spacer(minLength: 2)
                                Text("\(app.count)")
                                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                                    .foregroundStyle(.white)
                            }
                        }
                    } else {
                        HStack(spacing: 6) {
                            Image(systemName: snapshot?.notificationAccess == true ? "bell" : "bell.slash")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(.white.opacity(0.70))
                            Text(emptyMessage)
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(.white.opacity(0.76))
                                .lineLimit(2)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(
                    Color.black.opacity(0.20),
                    in: RoundedRectangle(cornerRadius: 16, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .strokeBorder(.white.opacity(0.16), lineWidth: 0.75)
                )
                .privacySensitive()
            }
            .frame(maxWidth: .infinity, minHeight: 174, alignment: .topLeading)
            .padding(16)
            .opticalTileGlass(radius: 34, palette: .cobalt)
            .contentShape(RoundedRectangle(cornerRadius: 34, style: .continuous))
        }
        .buttonStyle(ScalePressButtonStyle())
        .accessibilityHint("前往通知页查看全部应用通知汇总")
    }

    private var emptyMessage: String {
        guard let snapshot else { return "连接后同步" }
        return snapshot.notificationAccess ? "暂无活动通知" : "安卓未开启同步"
    }
}

/// Inline Notifications tab view (Tab 2 — strictly zero Scan QR button).
struct OpticalNotificationsTabView: View {
    let devices: [PairedDevice]
    @Binding var selectedIndex: Int
    @ObservedObject var dashboard: DashboardStore
    @ObservedObject var presence: DevicePresenceStore

    private let dotColors: [Color] = [
        Color(red: 0.28, green: 0.90, blue: 0.65),
        Color(red: 0.34, green: 0.78, blue: 0.98),
        Color(red: 0.98, green: 0.76, blue: 0.28),
        Color(red: 0.74, green: 0.56, blue: 0.98)
    ]

    private var currentDevice: PairedDevice? {
        guard !devices.isEmpty else { return nil }
        return devices[max(0, min(devices.count - 1, selectedIndex))]
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if devices.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(Array(devices.enumerated()), id: \.element.id) { idx, item in
                            let isCurrent = idx == max(0, min(devices.count - 1, selectedIndex))
                            let state = presence.state(for: item.id)
                            Button {
                                withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) {
                                    selectedIndex = idx
                                }
                            } label: {
                                HStack(spacing: 6) {
                                    Circle()
                                        .fill(state == .online ? DashboardInk.green : Color.secondary.opacity(0.5))
                                        .frame(width: 7, height: 7)
                                    Text(item.name)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(isCurrent ? .white : .primary)
                                        .lineLimit(1)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background {
                                    if isCurrent {
                                        Capsule().fill(Color(red: 0.14, green: 0.20, blue: 0.30).opacity(0.90))
                                            .overlay(Capsule().strokeBorder(.white.opacity(0.42), lineWidth: 1))
                                    } else {
                                        Capsule().fill(.ultraThinMaterial)
                                            .overlay(Capsule().strokeBorder(.white.opacity(0.45), lineWidth: 0.8))
                                    }
                                }
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 2)
                }
            }

            if let device = currentDevice {
                let snapshot = dashboard.snapshot(for: device.id)
                let total = (snapshot?.notificationAccess == true)
                    ? (snapshot?.notifications.reduce(0) { $0 + $1.count } ?? 0)
                    : 0

                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 8) {
                        Text("\(device.name) · 活动通知")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.84))
                        Spacer()
                        Text("\(total) 条")
                            .font(.subheadline.weight(.bold).monospacedDigit())
                            .foregroundStyle(.white)
                    }

                    if let snapshot, snapshot.notificationAccess {
                        if snapshot.notifications.isEmpty {
                            VStack(spacing: 10) {
                                Image(systemName: "bell.slash")
                                    .font(.title2)
                                    .foregroundStyle(.white.opacity(0.55))
                                Text("当前暂无活动通知")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.white.opacity(0.75))
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 30)
                        } else {
                            VStack(spacing: 0) {
                                ForEach(Array(snapshot.notifications.enumerated()), id: \.offset) { index, app in
                                    if index > 0 {
                                        Divider().overlay(.white.opacity(0.14))
                                    }
                                    HStack(spacing: 10) {
                                        Circle()
                                            .fill(dotColors[index % dotColors.count])
                                            .frame(width: 9, height: 9)
                                        Text(app.name)
                                            .font(.subheadline.weight(.medium))
                                            .foregroundStyle(.white)
                                        Spacer()
                                        Text("\(app.count) 条")
                                            .font(.caption.weight(.bold).monospacedDigit())
                                            .foregroundStyle(.white)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 4)
                                            .background(.white.opacity(0.14), in: Capsule())
                                            .overlay(Capsule().strokeBorder(.white.opacity(0.24), lineWidth: 0.75))
                                    }
                                    .padding(.vertical, 11)
                                }
                            }
                            .privacySensitive()
                        }
                    } else {
                        VStack(alignment: .leading, spacing: 8) {
                            Image(systemName: "bell.badge")
                                .font(.title2)
                                .foregroundStyle(.white.opacity(0.70))
                            Text(snapshot == nil ? "连接安卓设备后将自动同步通知统计" : "安卓端尚未开启通知使用权")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.white.opacity(0.88))
                            Text("在安卓端开启轻量通知同步并允许通知使用权，下次连接后这里会按应用汇总未读条数。")
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.64))
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(.vertical, 12)
                    }

                    Divider().overlay(.white.opacity(0.14))

                    HStack {
                        Text(DashboardDate.sync(snapshot))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.white.opacity(0.60))
                        Spacer()
                        PresenceStatusBadge(state: presence.state(for: device.id))
                    }
                }
                .padding(20)
                .opticalHeroGlass(radius: 34)

                Text("统计上次连接时安卓通知栏中仍保留的活动通知条数，应用内已读消息不计入；多设备在首页横拖切换时，此处会自动同步对应手机的通知。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 6)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                VStack(spacing: 12) {
                    Image(systemName: "iphone.slash")
                        .font(.title)
                        .foregroundStyle(.white.opacity(0.65))
                    Text("尚未配对安卓设备")
                        .font(.headline)
                        .foregroundStyle(.white)
                    Text("请回到第一页「设备」完成扫码配对。")
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.72))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 44)
                .padding(.horizontal, 20)
                .opticalHeroGlass(radius: 34)
            }
        }
    }
}

/// Lock-screen clock snapshot detail modal (accessible from battery tile lock-clock footer or device menu).
struct ClockDetailSheet: View {
    let snapshot: RemoteDashboard?
    @Environment(\.dismiss) private var dismiss

    private var explanation: String {
        guard let snapshot else { return "首次连接后会同步安卓手机的时区。当前时钟使用 iPhone 本地时间。" }
        if !snapshot.captureEnabled { return "可在安卓端开启锁屏时钟。未开启时，按上次同步的安卓时区显示时间。" }
        if snapshot.clockImage == nil { return "已开启锁屏时钟，等待远控期间安卓手机出现可采集的锁屏画面。当前按安卓时区显示时间。" }
        return "上方是连接时获取的安卓锁屏日期和时间快照。关闭安卓端的锁屏时钟并重新连接，可清除已同步的快照。"
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    ClockSnapshotPreview(snapshot: snapshot)
                        .frame(maxWidth: .infinity)
                        .frame(height: 210)
                        .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 26, style: .continuous)
                                .strokeBorder(.white.opacity(0.32), lineWidth: 1)
                        )
                    Text(explanation)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(22)
            }
            .background { DashboardBackdrop() }
            .navigationTitle("锁屏时钟")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                        .tint(.primary)
                }
            }
        }
    }
}

private struct ClockSnapshotPreview: View {
    let snapshot: RemoteDashboard?

    var body: some View {
        if let snapshot, snapshot.captureEnabled, let image = snapshot.clockImage {
            VStack(spacing: 6) {
                Text("锁屏快照")
                    .font(.caption2.weight(.medium))
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .accessibilityLabel("安卓手机锁屏日期和时间")
                    .privacySensitive()
                if let stamp = snapshot.capturedAt {
                    Text(DashboardDate.text(stamp, zone: snapshot.timeZone, format: "M月d日 HH:mm"))
                        .font(.caption2.monospacedDigit())
                }
            }
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .foregroundStyle(.white)
            .background {
                GeometryReader { frame in
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: frame.size.width, height: frame.size.height)
                        .clipped()
                        .blur(radius: 18)
                        .overlay(.black.opacity(0.5))
                        .accessibilityHidden(true)
                        .privacySensitive()
                }
                .background(DashboardInk.ink)
            }
        } else {
            TimelineView(.everyMinute) { timeline in
                let zone = snapshot?.timeZone ?? .current
                VStack(spacing: 6) {
                    Text(DashboardDate.text(timeline.date, zone: zone, format: "HH:mm"))
                        .font(.system(size: 40, weight: .medium, design: .monospaced))
                        .tracking(-1.2)
                    Text(DashboardDate.text(timeline.date, zone: zone, format: "M月d日 EEEE"))
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.white.opacity(0.84))
                }
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background { MistLandscape() }
            }
        }
    }
}

private struct ScalePressButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.96 : 1.0)
            .animation(.spring(response: 0.24, dampingFraction: 0.78), value: configuration.isPressed)
    }
}

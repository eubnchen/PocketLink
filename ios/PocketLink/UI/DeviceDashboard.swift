import PocketLinkCore
import SwiftUI

enum DashboardDate {
    static func text(_ date: Date, zone: TimeZone, format: String, en: Bool = false) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: en ? "en_US_POSIX" : "zh_CN")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = zone
        formatter.dateFormat = format
        return formatter.string(from: date)
    }

    static func sync(_ snapshot: RemoteDashboard?, en: Bool = false) -> String {
        guard let snapshot else { return en ? "Syncs on connect" : "连接后同步" }
        let fmt = en ? "MMM d, HH:mm" : "M月d日 HH:mm"
        let stamp = text(snapshot.updatedAt, zone: snapshot.timeZone, format: fmt, en: en)
        return en ? "Last sync \(stamp)" : "上次同步 \(stamp)"
    }

    /// Returns 0...6 for Monday...Sunday in the given timezone.
    static func mondayWeekdayIndex(for date: Date = Date(), zone: TimeZone = .current) -> Int {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let weekday = cal.component(.weekday, from: date)
        return (weekday + 5) % 7
    }

    /// Natural localized duration ("56 分钟", "1 小时 28 分钟" / "56 min", "1h 28m").
    static func durationText(seconds: Int, en: Bool) -> String {
        let clamped = max(0, seconds)
        if clamped == 0 {
            return en ? "0 min" : "0 分钟"
        }
        if clamped < 60 {
            return en ? "<1 min" : "不足 1 分钟"
        }
        let hours = clamped / 3600
        let mins = (clamped % 3600) / 60
        if hours > 0 {
            if mins > 0 {
                return en ? "\(hours)h \(mins)m" : "\(hours) 小时 \(mins) 分钟"
            }
            return en ? "\(hours)h" : "\(hours) 小时"
        }
        return en ? "\(mins) min" : "\(mins) 分钟"
    }
}

/// Sculpted milky-rimmed optical hero card:
/// Airy typography + real-time Online/Offline status + hairline ↗ orb +
/// feathered fine white Bezier curve + glassy focus lens + whisper-thin Mon–Sun day rings.
struct OpticalDeviceHeroCard<MenuContent: View>: View {
    let device: PairedDevice
    let snapshot: RemoteDashboard?
    let presence: DevicePresenceState
    let qualityLabel: String
    let needsReview: Bool
    var theme: OpticalHeroTheme = .ocean
    var isDefaultHome: Bool = false
    @Binding var selectedDay: Int
    @Binding var periodIndex: Int
    let onConnect: () -> Void
    @ViewBuilder let menuContent: () -> MenuContent

    @Environment(\.appEnglish) private var isEn

    private var days: [String] {
        isEn ? ["M", "T", "W", "T", "F", "S", "S"] : ["一", "二", "三", "四", "五", "六", "日"]
    }

    private var dayShortNames: [String] {
        isEn ? ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"] : ["周一", "周二", "周三", "周四", "周五", "周六", "周日"]
    }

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
        let labels: [String] = if isEn {
            stale ? ["Day", "Week", "Month", "Total"] : ["Today", "Week", "Month", "Total"]
        } else {
            stale ? ["当日", "当周", "当月", "累计"] : ["今日", "本周", "本月", "累计"]
        }
        let idx = max(0, min(3, periodIndex))
        let label = labels[idx]
        guard let items = snapshot?.durationSec, items.indices.contains(idx) else {
            return "\(label) —"
        }
        return "\(label) \(DashboardDate.durationText(seconds: items[idx], en: isEn))"
    }

    private var selectedDayLabel: String {
        let safeDay = max(0, min(6, selectedDay))
        let sec = weekSeconds[safeDay]
        return "\(dayShortNames[safeDay]) \(DashboardDate.durationText(seconds: sec, en: isEn))"
    }

    var body: some View {
        VStack(spacing: 12) {
            // Top Row: Airy Regular Title + Live Presence + Hairline Menu & ↗ Orb
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(device.name)
                            .font(.system(size: 19, weight: .regular))
                            .tracking(-0.2)
                            .foregroundStyle(.white.opacity(0.95))
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                        if isDefaultHome {
                            Image(systemName: "star.fill")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(Color(red: 1.0, green: 0.84, blue: 0.36))
                                .accessibilityLabel(L("默认首屏设备", "Default home device", en: isEn))
                        }
                    }

                    HStack(spacing: 7) {
                        PresenceStatusBadge(state: presence)
                        TimelineView(.everyMinute) { timeline in
                            let zone = snapshot?.timeZone ?? .current
                            Text("\(DashboardDate.text(timeline.date, zone: zone, format: "HH:mm", en: isEn)) · \(qualityLabel)")
                                .font(.system(size: 11, weight: .regular).monospacedDigit())
                                .foregroundStyle(.white.opacity(0.58))
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        }
                    }
                }

                Spacer(minLength: 4)

                HStack(spacing: 10) {
                    Menu {
                        menuContent()
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 14, weight: .medium))
                            .foregroundStyle(.white.opacity(0.86))
                            .frame(width: 36, height: 36)
                            .background(.white.opacity(0.08), in: Circle())
                            .overlay(Circle().strokeBorder(.white.opacity(0.32), lineWidth: 0.9))
                    }
                    .accessibilityLabel(L("设备选项", "Device options", en: isEn))

                    Button(action: onConnect) {
                        let connectColors: [Color] = if needsReview {
                            [Color(red: 1.00, green: 0.72, blue: 0.28), Color(red: 0.88, green: 0.46, blue: 0.14)]
                        } else {
                            switch presence {
                            case .online:
                                [Color(red: 0.24, green: 0.94, blue: 0.68), Color(red: 0.05, green: 0.68, blue: 0.48)]
                            case .checking:
                                [Color(red: 0.34, green: 0.78, blue: 1.00), Color(red: 0.14, green: 0.48, blue: 0.92)]
                            case .offline:
                                [Color.white.opacity(0.34), Color.white.opacity(0.16)]
                            }
                        }
                        let glowColor: Color = if needsReview {
                            DashboardInk.amber.opacity(0.45)
                        } else {
                            switch presence {
                            case .online: DashboardInk.green.opacity(0.55)
                            case .checking: DashboardInk.cyan.opacity(0.42)
                            case .offline: Color.black.opacity(0.26)
                            }
                        }

                        Image(systemName: needsReview ? "gearshape.fill" : "arrow.up.right")
                            .font(.system(size: 21, weight: .bold))
                            .foregroundStyle(.white)
                            .shadow(color: Color.black.opacity(0.20), radius: 2, y: 1)
                            .frame(width: 54, height: 54)
                            .background(
                                Circle()
                                    .fill(
                                        LinearGradient(
                                            colors: connectColors,
                                            startPoint: .topLeading,
                                            endPoint: .bottomTrailing
                                        )
                                    )
                            )
                            .overlay(
                                Circle()
                                    .strokeBorder(
                                        LinearGradient(
                                            colors: [Color.white.opacity(0.84), Color.white.opacity(0.28)],
                                            startPoint: .topLeading,
                                            endPoint: .bottomTrailing
                                        ),
                                        lineWidth: 1.5
                                    )
                            )
                            .shadow(color: glowColor, radius: 14, y: 5)
                    }
                    .buttonStyle(ScalePressButtonStyle())
                    .accessibilityLabel(
                        needsReview
                            ? L("调整连接保护", "Review connection protection", en: isEn)
                            : L("一键连接 \(device.name)", "Connect to \(device.name)", en: isEn)
                    )
                }
            }

            // Feather-Faded Delicate Glowing White Bezier Curve + Glassy Focus Lens
            OpticalUsageCurveView(
                weekSeconds: weekSeconds,
                selectedDay: max(0, min(6, selectedDay))
            )
            .frame(height: 76)

            // 7 Whisper-Thin Circular Day Buttons (Mon–Sun)
            HStack(spacing: 0) {
                ForEach(0..<7, id: \.self) { day in
                    let isSelected = day == max(0, min(6, selectedDay))
                    Button {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.78)) {
                            selectedDay = day
                        }
                    } label: {
                        Text(days[day])
                            .font(.system(size: 10.5, weight: isSelected ? .semibold : .regular))
                            .foregroundStyle(isSelected ? Color(red: 0.08, green: 0.11, blue: 0.16) : .white.opacity(0.58))
                            .frame(width: 30, height: 30)
                            .background {
                                if isSelected {
                                    Circle()
                                        .fill(Color.white)
                                        .shadow(color: .white.opacity(0.52), radius: 8, y: 1)
                                } else {
                                    Circle()
                                        .fill(Color.white.opacity(0.03))
                                        .overlay(Circle().strokeBorder(.white.opacity(0.24), lineWidth: 0.8))
                                }
                            }
                            .scaleEffect(isSelected ? 1.05 : 1.0)
                    }
                    .buttonStyle(.plain)
                    .frame(maxWidth: .infinity)
                    .accessibilityLabel(dayShortNames[day])
                }
            }

            // Bottom Airy Period Switcher (< 今日 6 分钟 · 周三 6 分钟 >)
            HStack(spacing: 8) {
                Button {
                    withAnimation(.easeInOut(duration: 0.2)) {
                        periodIndex = (periodIndex + 3) % 4
                    }
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 11, weight: .light))
                        .foregroundStyle(.white.opacity(0.68))
                        .frame(width: 26, height: 24)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L("上一个统计周期", "Previous period", en: isEn))

                Text("\(periodTitleAndValue) · \(selectedDayLabel)")
                    .font(.system(size: 12, weight: .regular).monospacedDigit())
                    .foregroundStyle(.white.opacity(0.86))
                    .lineLimit(1)
                    .minimumScaleFactor(0.72)
                    .contentTransition(.numericText())

                Button {
                    withAnimation(.easeInOut(duration: 0.2)) {
                        periodIndex = (periodIndex + 1) % 4
                    }
                } label: {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 11, weight: .light))
                        .foregroundStyle(.white.opacity(0.68))
                        .frame(width: 26, height: 24)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L("下一个统计周期", "Next period", en: isEn))
            }
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 20)
        .opticalHeroGlass(radius: 36, theme: theme)
    }
}

/// Real-time Online / Offline indicator with gentle emerald breathing halo when online.
struct PresenceStatusBadge: View {
    let state: DevicePresenceState
    @Environment(\.appEnglish) private var isEn
    @State private var pulsing = false

    private var label: String {
        switch state {
        case .online: return L("在线", "Online", en: isEn)
        case .offline: return L("离线", "Offline", en: isEn)
        case .checking: return L("检测中", "Checking", en: isEn)
        }
    }

    private var dotColor: Color {
        switch state {
        case .online: return DashboardInk.green
        case .offline: return Color.white.opacity(0.42)
        case .checking: return DashboardInk.amber
        }
    }

    private var textColor: Color {
        switch state {
        case .online: return Color(red: 0.58, green: 0.98, blue: 0.82)
        case .offline: return Color.white.opacity(0.56)
        case .checking: return Color(red: 1.0, green: 0.84, blue: 0.55)
        }
    }

    var body: some View {
        HStack(spacing: 4) {
            ZStack {
                if state == .online {
                    Circle()
                        .fill(dotColor.opacity(0.42))
                        .frame(width: pulsing ? 12 : 6, height: pulsing ? 12 : 6)
                        .opacity(pulsing ? 0 : 0.9)
                        .animation(.easeOut(duration: 1.8).repeatForever(autoreverses: false), value: pulsing)
                }
                Circle()
                    .fill(dotColor)
                    .frame(width: 6, height: 6)
            }
            .frame(width: 11, height: 11)

            Text(label)
                .font(.system(size: 11, weight: .medium))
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

/// Delicate feathered white Bezier curve with glassy optical focus lens aligned to Mon–Sun points.
private struct OpticalUsageCurveView: View {
    let weekSeconds: [Int]
    let selectedDay: Int

    var body: some View {
        GeometryReader { geo in
            let w = max(1, geo.size.width)
            let h = max(1, geo.size.height)
            let insetX: CGFloat = 15
            let topPad: CGFloat = 16
            let bottomLineY = h - 10
            let peak = CGFloat(max(weekSeconds.max() ?? 0, 60))
            let hasAny = weekSeconds.contains { $0 > 0 }

            let points: [CGPoint] = (0..<7).map { idx in
                let x = insetX + (CGFloat(idx) / 6.0) * max(1, w - insetX * 2)
                let val = weekSeconds.indices.contains(idx) ? CGFloat(max(0, weekSeconds[idx])) : 0
                let norm: CGFloat = hasAny ? (val / peak) : 0.16
                let y = bottomLineY - norm * (bottomLineY - topPad)
                return CGPoint(x: x, y: y)
            }
            let focus = points[max(0, min(6, selectedDay))]

            ZStack {
                Canvas { context, size in
                    // Two whisper-thin dotted reference baselines
                    for (idx, guideY) in [bottomLineY, topPad + (bottomLineY - topPad) * 0.46].enumerated() {
                        var guide = Path()
                        guide.move(to: CGPoint(x: 2, y: guideY))
                        guide.addLine(to: CGPoint(x: size.width - 2, y: guideY))
                        context.stroke(
                            guide,
                            with: .color(.white.opacity(idx == 0 ? 0.18 : 0.11)),
                            style: StrokeStyle(lineWidth: 0.85, dash: [1.5, 3.5])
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

                    // Feathered horizontal gradient fading gently at the far left & right ends
                    let featheredStroke = GraphicsContext.Shading.linearGradient(
                        Gradient(stops: [
                            .init(color: .white.opacity(0.18), location: 0.0),
                            .init(color: .white.opacity(0.92), location: 0.22),
                            .init(color: .white.opacity(0.95), location: 0.78),
                            .init(color: .white.opacity(0.18), location: 1.0)
                        ]),
                        startPoint: CGPoint(x: 0, y: 0),
                        endPoint: CGPoint(x: size.width, y: 0)
                    )

                    context.stroke(
                        curve,
                        with: .color(.white.opacity(0.16)),
                        style: StrokeStyle(lineWidth: 3.6, lineCap: .round, lineJoin: .round)
                    )
                    context.stroke(
                        curve,
                        with: featheredStroke,
                        style: StrokeStyle(lineWidth: 1.25, lineCap: .round, lineJoin: .round)
                    )
                }

                // Razor-thin vertical dotted stem + glassy focus lens
                Path { path in
                    path.move(to: CGPoint(x: focus.x, y: focus.y + 4))
                    path.addLine(to: CGPoint(x: focus.x, y: bottomLineY))
                }
                .stroke(Color.white.opacity(0.56), style: StrokeStyle(lineWidth: 0.85, dash: [1.5, 2.5]))

                ZStack {
                    Circle()
                        .fill(Color.white.opacity(0.14))
                        .frame(width: 26, height: 26)
                    Circle()
                        .strokeBorder(Color.white.opacity(0.52), lineWidth: 0.85)
                        .frame(width: 26, height: 26)
                    Circle()
                        .fill(Color.white)
                        .frame(width: 5, height: 5)
                        .shadow(color: .white.opacity(0.92), radius: 5)
                }
                .position(focus)
            }
            .animation(.spring(response: 0.34, dampingFraction: 0.78), value: selectedDay)
        }
        .accessibilityHidden(true)
    }
}

/// Sculpted milky-rimmed optical Battery capsule tile (matched horizontal stadium pill):
/// Dynamic 3-tier chromatic glass glow (Low Coral-Rose / Mid Golden-Sunset / High Emerald-Mint) +
/// pixel-aligned 5×7 LED dot-matrix numeral readout matching the Notifications capsule 1:1.
struct OpticalBatteryTile: View {
    let snapshot: RemoteDashboard?
    let onOpenClockDetail: () -> Void
    @Environment(\.appEnglish) private var isEn

    private var charge: Int? {
        guard let value = snapshot?.battery, (0...100).contains(value) else { return nil }
        return value
    }

    private var palette: OpticalTilePalette {
        guard let charge else { return .slate }
        switch charge {
        case ...25: return .batteryLow
        case 26...65: return .batteryMid
        default: return .batteryHigh
        }
    }

    private var statusTag: String {
        guard let charge else { return L("待同步", "Pending", en: isEn) }
        switch charge {
        case ...25: return L("电量不足", "Low", en: isEn)
        case 26...65: return L("半格电量", "Medium", en: isEn)
        default: return L("电量充足", "Healthy", en: isEn)
        }
    }

    var body: some View {
        Button(action: onOpenClockDetail) {
            VStack(spacing: 9) {
                Text(L("设备电量", "Battery", en: isEn))
                    .font(.system(size: 11.5, weight: .regular))
                    .foregroundStyle(.white.opacity(0.88))
                    .frame(height: 16)

                HStack(alignment: .center, spacing: 6) {
                    HStack(alignment: .bottom, spacing: 3) {
                        OpticalDotMatrixText(
                            text: charge.map { "\($0)" } ?? "—",
                            dotSize: charge == 100 ? 2.9 : 3.3,
                            spacing: 1.25,
                            charGap: 3.8
                        )
                        if charge != nil {
                            Text("%")
                                .font(.system(size: 11.5, weight: .light, design: .monospaced))
                                .foregroundStyle(.white.opacity(0.80))
                                .padding(.bottom, 1)
                        }
                    }

                    Spacer(minLength: 4)

                    Text(statusTag)
                        .font(.system(size: 10, weight: .regular))
                        .foregroundStyle(.white.opacity(0.94))
                        .padding(.horizontal, 9)
                        .frame(height: 23)
                        .background(.white.opacity(0.10), in: Capsule())
                        .overlay(Capsule().strokeBorder(.white.opacity(0.46), lineWidth: 0.8))
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                .frame(height: 34)

                HStack(spacing: 4) {
                    Circle()
                        .fill(snapshot?.captureEnabled == true ? Color.white.opacity(0.92) : Color.white.opacity(0.42))
                        .frame(width: 4.5, height: 4.5)
                    Text(clockFooterText)
                        .font(.system(size: 10, weight: .regular))
                        .foregroundStyle(.white.opacity(0.76))
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                .frame(height: 15)
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity, minHeight: 116, maxHeight: 116)
            .opticalCapsuleTile(palette: palette)
            .animation(.easeInOut(duration: 0.35), value: charge)
            .contentShape(Capsule())
        }
        .buttonStyle(ScalePressButtonStyle())
        .accessibilityHint(L("查看锁屏时钟快照详情", "View lock-screen clock snapshot details", en: isEn))
    }

    private var clockFooterText: String {
        guard let snapshot else { return L("连接后同步", "Syncs on connect", en: isEn) }
        return snapshot.captureEnabled
            ? L("锁屏时钟已开启", "Lock clock on", en: isEn)
            : L("锁屏时钟已关闭", "Lock clock off", en: isEn)
    }
}

/// Sculpted milky-rimmed optical Notifications capsule tile (clean, no arc, simple summary only):
/// Pixel-aligned with the Battery capsule so `99%` and `1 条` sit on the exact same horizontal line.
struct OpticalNotificationTile: View {
    let snapshot: RemoteDashboard?
    let onOpenNotifications: () -> Void
    @Environment(\.appEnglish) private var isEn

    private var totalCount: Int {
        guard let snapshot, snapshot.notificationAccess else { return 0 }
        return snapshot.notifications.reduce(0) { $0 + $1.count }
    }

    private var statusPillText: String {
        guard let snapshot else { return L("详情 ↗", "View ↗", en: isEn) }
        if !snapshot.notificationAccess {
            return L("未开启", "Off", en: isEn)
        }
        return L("详情 ↗", "View ↗", en: isEn)
    }

    private var compactSummaryText: String {
        guard let snapshot else { return L("连接后同步", "Syncs on connect", en: isEn) }
        guard snapshot.notificationAccess else { return L("安卓未开启同步", "Sync disabled", en: isEn) }
        guard let first = snapshot.notifications.first else { return L("暂无活动通知", "No active alerts", en: isEn) }
        if snapshot.notifications.count == 1 {
            return "\(first.name) \(first.count)"
        }
        return isEn
            ? "\(first.name) +\(snapshot.notifications.count - 1)"
            : "\(first.name)等 \(snapshot.notifications.count) 个应用"
    }

    var body: some View {
        Button(action: onOpenNotifications) {
            VStack(spacing: 9) {
                Text(L("安卓通知", "Alerts", en: isEn))
                    .font(.system(size: 11.5, weight: .regular))
                    .foregroundStyle(.white.opacity(0.88))
                    .frame(height: 16)

                HStack(alignment: .center, spacing: 6) {
                    HStack(alignment: .bottom, spacing: 3) {
                        if let snapshot, snapshot.notificationAccess {
                            OpticalDotMatrixText(
                                text: "\(totalCount)",
                                dotSize: totalCount >= 100 ? 2.9 : 3.3,
                                spacing: 1.25,
                                charGap: 3.8
                            )
                            Text(L("条", totalCount == 1 ? "item" : "items", en: isEn))
                                .font(.system(size: 11.5, weight: .regular))
                                .foregroundStyle(.white.opacity(0.80))
                                .padding(.bottom, 1)
                        } else {
                            OpticalDotMatrixText(text: "—", dotSize: 3.3, spacing: 1.25, charGap: 3.8)
                        }
                    }

                    Spacer(minLength: 4)

                    Text(statusPillText)
                        .font(.system(size: 10, weight: .regular))
                        .foregroundStyle(.white.opacity(0.94))
                        .padding(.horizontal, 9)
                        .frame(height: 23)
                        .background(.white.opacity(0.10), in: Capsule())
                        .overlay(Capsule().strokeBorder(.white.opacity(0.46), lineWidth: 0.8))
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                .frame(height: 34)

                Text(compactSummaryText)
                    .font(.system(size: 10, weight: .regular))
                    .foregroundStyle(.white.opacity(0.76))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .frame(height: 15)
                    .privacySensitive()
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity, minHeight: 116, maxHeight: 116)
            .opticalCapsuleTile(palette: .cobalt)
            .contentShape(Capsule())
        }
        .buttonStyle(ScalePressButtonStyle())
        .accessibilityHint(L("前往通知页查看全部应用通知汇总", "Open notifications tab", en: isEn))
    }
}

/// Inline Notifications tab view (Tab 2 — strictly zero Scan QR button).
struct OpticalNotificationsTabView: View {
    let devices: [PairedDevice]
    @Binding var selectedIndex: Int
    @ObservedObject var dashboard: DashboardStore
    @ObservedObject var presence: DevicePresenceStore
    var theme: OpticalHeroTheme = .ocean
    @Environment(\.appEnglish) private var isEn

    private let dotColors: [Color] = [
        Color(red: 0.34, green: 0.94, blue: 0.70),
        Color(red: 0.42, green: 0.82, blue: 1.00),
        Color(red: 1.00, green: 0.78, blue: 0.34),
        Color(red: 0.76, green: 0.60, blue: 0.98)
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
                        Text("\(device.name) · \(L("活动通知", "Active Alerts", en: isEn))")
                            .font(.subheadline.weight(.regular))
                            .foregroundStyle(.white.opacity(0.86))
                        Spacer()
                        if let snapshot, snapshot.notificationAccess, !snapshot.notifications.isEmpty {
                            Button {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    dashboard.clearNotifications(for: device.id)
                                }
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "trash")
                                        .font(.system(size: 10, weight: .medium))
                                    Text(L("一键清除", "Clear", en: isEn))
                                        .font(.caption2.weight(.medium))
                                }
                                .foregroundStyle(.white.opacity(0.92))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4.5)
                                .background(.white.opacity(0.12), in: Capsule())
                                .overlay(Capsule().strokeBorder(.white.opacity(0.36), lineWidth: 0.75))
                            }
                            .buttonStyle(.plain)
                        }
                        Text(isEn ? "\(total)" : "\(total) 条")
                            .font(.subheadline.weight(.medium).monospacedDigit())
                            .foregroundStyle(.white)
                    }

                    if let snapshot, snapshot.notificationAccess {
                        if snapshot.notifications.isEmpty {
                            VStack(spacing: 10) {
                                Image(systemName: "bell.slash")
                                    .font(.title2)
                                    .foregroundStyle(.white.opacity(0.55))
                                Text(L("当前暂无活动通知", "No active notifications", en: isEn))
                                    .font(.subheadline.weight(.regular))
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
                                            .frame(width: 8, height: 8)
                                        Text(app.name)
                                            .font(.subheadline.weight(.regular))
                                            .foregroundStyle(.white)
                                        Spacer()
                                        Text(isEn ? "\(app.count)" : "\(app.count) 条")
                                            .font(.caption.weight(.medium).monospacedDigit())
                                            .foregroundStyle(.white)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 4)
                                            .background(.white.opacity(0.10), in: Capsule())
                                            .overlay(Capsule().strokeBorder(.white.opacity(0.32), lineWidth: 0.75))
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
                            Text(snapshot == nil
                                 ? L("连接安卓设备后将自动同步通知统计", "Notification counts sync automatically when connected", en: isEn)
                                 : L("安卓端尚未开启通知使用权", "Notification access not granted on Android", en: isEn))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.white.opacity(0.88))
                            Text(L("在安卓端开启轻量通知同步并允许通知使用权，下次连接后这里会按应用汇总未读条数。",
                                   "Enable Lightweight Notification Sync and grant Notification Access on Android to see per-app counts here.", en: isEn))
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.64))
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(.vertical, 12)
                    }

                    Divider().overlay(.white.opacity(0.14))

                    HStack {
                        Text(DashboardDate.sync(snapshot, en: isEn))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.white.opacity(0.60))
                        Spacer()
                        PresenceStatusBadge(state: presence.state(for: device.id))
                    }
                }
                .padding(22)
                .opticalHeroGlass(radius: 36, theme: theme)

                Text(L("统计上次连接时安卓通知栏中仍保留的活动通知条数，应用内已读消息不计入；多设备在首页横拖切换时，此处会自动同步对应手机的通知。",
                       "Counts reflect active notifications present in the Android shade during your last connection and follow whichever device you select on the Devices tab.", en: isEn))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 6)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                VStack(spacing: 12) {
                    Image(systemName: "iphone.slash")
                        .font(.title)
                        .foregroundStyle(.white.opacity(0.65))
                    Text(L("尚未配对安卓设备", "No Android device paired", en: isEn))
                        .font(.headline)
                        .foregroundStyle(.white)
                    Text(L("请回到第一页「设备」完成扫码配对。", "Switch to the Devices tab to pair by QR code.", en: isEn))
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.72))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 44)
                .padding(.horizontal, 20)
                .opticalHeroGlass(radius: 36)
            }
        }
    }
}

/// Lock-screen clock snapshot detail modal (accessible from battery tile lock-clock footer or device menu).
struct ClockDetailSheet: View {
    let snapshot: RemoteDashboard?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.appEnglish) private var isEn

    private var explanation: String {
        guard let snapshot else {
            return L("首次连接后会同步安卓手机的时区。当前时钟使用 iPhone 本地时间。",
                     "Your Android phone's timezone syncs on first connection. Showing iPhone local time for now.", en: isEn)
        }
        if !snapshot.captureEnabled {
            return L("可在安卓端开启锁屏时钟。未开启时，按上次同步的安卓时区显示时间。",
                     "Enable Lock Clock on Android to sync lock-screen clock snapshots. Otherwise the last synced Android timezone is shown.", en: isEn)
        }
        if snapshot.clockImage == nil {
            return L("已开启锁屏时钟，等待远控期间安卓手机出现可采集的锁屏画面。当前按安卓时区显示时间。",
                     "Lock Clock is enabled and waiting for a readable lock screen during remote control. Showing Android timezone.", en: isEn)
        }
        return L("上方是连接时获取的安卓锁屏日期和时间快照。关闭安卓端的锁屏时钟并重新连接，可清除已同步的快照。",
                 "Snapshot of your Android lock-screen clock captured during connection. Disable Lock Clock on Android and reconnect to clear it.", en: isEn)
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
            .navigationTitle(L("锁屏时钟", "Lock Clock", en: isEn))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("完成", "Done", en: isEn)) { dismiss() }
                        .tint(.primary)
                }
            }
        }
    }
}

private struct ClockSnapshotPreview: View {
    let snapshot: RemoteDashboard?
    @Environment(\.appEnglish) private var isEn

    var body: some View {
        if let snapshot, snapshot.captureEnabled, let image = snapshot.clockImage {
            VStack(spacing: 6) {
                Text(L("锁屏快照", "Lock Snapshot", en: isEn))
                    .font(.caption2.weight(.medium))
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .accessibilityLabel(L("安卓手机锁屏日期和时间", "Android lock-screen clock snapshot", en: isEn))
                    .privacySensitive()
                if let stamp = snapshot.capturedAt {
                    Text(DashboardDate.text(stamp, zone: snapshot.timeZone, format: isEn ? "MMM d, HH:mm" : "M月d日 HH:mm", en: isEn))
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
                    Text(DashboardDate.text(timeline.date, zone: zone, format: "HH:mm", en: isEn))
                        .font(.system(size: 40, weight: .medium, design: .monospaced))
                        .tracking(-1.2)
                    Text(DashboardDate.text(timeline.date, zone: zone, format: isEn ? "EEE, MMM d" : "M月d日 EEEE", en: isEn))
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

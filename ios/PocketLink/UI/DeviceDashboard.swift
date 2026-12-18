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
}

struct DeviceDashboard<Connection: View>: View {
    let snapshot: RemoteDashboard?
    @ViewBuilder let connection: () -> Connection

    @Environment(\.dynamicTypeSize) private var textSize
    @State private var showClock = false
    @State private var showNotifications = false

    private var tileLayout: AnyLayout {
        textSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: 16))
            : AnyLayout(HStackLayout(alignment: .top, spacing: 14))
    }

    var body: some View {
        VStack(spacing: 21) {
            VStack(spacing: 0) {
                tileLayout {
                    Button { showClock = true } label: {
                        ClockFace(snapshot: snapshot)
                            .frame(maxWidth: .infinity)
                            .frame(height: textSize.isAccessibilitySize ? 206 : 160)
                            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("查看锁屏时钟详情")
                    UsageSummary(snapshot: snapshot)
                        .frame(maxWidth: .infinity)
                        .padding(.trailing, 6)
                }
                .padding(10)
                Divider().overlay(Color.black.opacity(0.11)).padding(.horizontal, 15)
                connection()
                    .padding(.horizontal, 15)
                    .padding(.vertical, 12)
            }
            .dashboardPaper(radius: 29)

            tileLayout {
                BatteryGauge(snapshot: snapshot)
                Button { showNotifications = true } label: {
                    NotificationTicket(snapshot: snapshot)
                }
                .buttonStyle(.plain)
                .accessibilityHint("查看所有应用的通知统计")
            }
        }
        .sheet(isPresented: $showClock) {
            ClockDetail(snapshot: snapshot)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showNotifications) {
            NotificationDetail(snapshot: snapshot)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
    }
}

private struct ClockFace: View {
    let snapshot: RemoteDashboard?

    var body: some View {
        if let snapshot, snapshot.captureEnabled, let image = snapshot.clockImage {
            VStack(spacing: 5) {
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
            .padding(.vertical, 8)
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
                let zone = snapshot?.timeZone ?? TimeZone.current
                VStack(spacing: 5) {
                    HStack {
                        Label(snapshot == nil ? "本机时间" : "安卓时区", systemImage: "clock")
                            .font(.system(size: 10, weight: .medium))
                            .padding(.horizontal, 8).padding(.vertical, 5)
                            .background(Color.black.opacity(0.68), in: Capsule())
                        Spacer()
                    }
                    Spacer(minLength: 10)
                    Text(DashboardDate.text(timeline.date, zone: zone, format: "HH:mm"))
                        .font(.system(size: 33, weight: .medium, design: .monospaced))
                        .tracking(-1.2)
                    Text(DashboardDate.text(timeline.date, zone: zone, format: "M月d日 EEEE"))
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.white.opacity(0.84))
                }
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .foregroundStyle(.white)
                .padding(11)
                .padding(.bottom, 7)
                .background { MistLandscape() }
            }
        }
    }
}

private struct ClockDetail: View {
    let snapshot: RemoteDashboard?

    private var explanation: String {
        guard let snapshot else { return "首次连接后会同步安卓手机的时区。当前时钟使用 iPhone 本地时间。" }
        if !snapshot.captureEnabled { return "可在安卓端开启锁屏时钟。未开启时，按上次同步的安卓时区显示时间。" }
        if snapshot.clockImage == nil { return "已开启锁屏时钟，等待远控期间安卓手机出现可采集的锁屏画面。当前按安卓时区显示时间。" }
        return "上方是连接时获取的安卓锁屏日期和时间快照。关闭安卓端的锁屏时钟并重新连接，可清除已同步的快照。"
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("锁屏时钟").font(.title2.bold())
                ClockFace(snapshot: snapshot)
                    .frame(maxWidth: .infinity).frame(height: 205)
                    .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                Text(explanation).font(.subheadline).foregroundStyle(.secondary)
            }
            .padding(22)
        }
        .background { DashboardBackdrop() }
    }
}

private struct UsageSummary: View {
    let snapshot: RemoteDashboard?
    @State private var period = 0

    private var heading: String {
        var cal = Calendar(identifier: .gregorian)
        if let snapshot { cal.timeZone = snapshot.timeZone }
        let stale = snapshot.map { !cal.isDateInToday($0.updatedAt) } ?? false
        let names = stale ? ["当日", "当周", "当月", "累计"] : ["今日", "本周", "本月", "累计"]
        return names[period] + "控制时长"
    }

    private var duration: String {
        guard let items = snapshot?.durationSec, items.indices.contains(period) else { return "—" }
        let seconds = max(0, items[period])
        return String(format: "%02ld:%02ld:%02ld", seconds / 3600, seconds / 60 % 60, seconds % 60)
    }

    var body: some View {
        Button { period = (period + 1) % 4 } label: {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 3) {
                    Text(heading).font(.caption.weight(.semibold))
                    Spacer(minLength: 0)
                    Image(systemName: "arrow.triangle.2.circlepath")
                        .font(.system(size: 12, weight: .medium))
                }
                .foregroundStyle(DashboardInk.graphite)
                Text(duration)
                    .font(.system(size: 27, weight: .bold, design: .monospaced))
                    .tracking(-1.1)
                    .lineLimit(1)
                    .minimumScaleFactor(0.48)
                    .contentTransition(.numericText())

                HStack(spacing: 4) {
                    ForEach(0..<4, id: \.self) { index in
                        Capsule().fill(index == period ? DashboardInk.green : .black.opacity(0.1))
                            .frame(width: index == period ? 17 : 6, height: 4)
                    }
                    Spacer(minLength: 0)
                    Text(snapshot == nil ? "点按切换" : "周分布")
                        .font(.caption2).foregroundStyle(DashboardInk.graphite)
                }
                WeekChart(values: snapshot?.weekSec ?? [])
            }
            .padding(.vertical, 5)
            .frame(maxWidth: .infinity, minHeight: 160)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(.easeInOut(duration: 0.2), value: period)
        .accessibilityLabel(heading + " " + duration)
        .accessibilityHint("轻点切换日、周、月和累计控制时长")
    }
}

private struct WeekChart: View {
    let values: [Int]
    private let days = ["一", "二", "三", "四", "五", "六", "日"]

    var body: some View {
        let peak = max(values.max() ?? 0, 1)
        HStack(spacing: 4) {
            ForEach(0..<7, id: \.self) { day in
                let value = values.indices.contains(day) ? max(0, values[day]) : 0
                VStack(spacing: 4) {
                    ZStack(alignment: .bottom) {
                        Color.black.opacity(0.055)
                        if value > 0 {
                            DashboardStripes(color: value == peak ? DashboardInk.coral : DashboardInk.amber)
                                .frame(height: max(3, CGFloat(value) / CGFloat(peak) * 35))
                        }
                    }
                    .frame(height: 35)
                    .clipShape(RoundedRectangle(cornerRadius: 4))
                    Text(days[day]).font(.system(size: 10, weight: .medium))
                        .foregroundStyle(DashboardInk.graphite)
                }
                .frame(maxWidth: .infinity)
            }
        }
        .accessibilityHidden(true)
    }
}

private struct BatteryGauge: View {
    let snapshot: RemoteDashboard?

    private var charge: Int? {
        guard let value = snapshot?.battery, (0...100).contains(value) else { return nil }
        return value
    }
    private var batteryIcon: String {
        guard let charge else { return "battery.0percent" }
        let step = min(4, max(0, (charge + 12) / 25))
        return "battery.\(step * 25)percent"
    }
    private var tint: Color {
        guard let charge else { return .clear }
        return charge <= 20 ? DashboardInk.coral : charge <= 40 ? DashboardInk.amber : DashboardInk.green
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("设备电量")
                Spacer()
                Image(systemName: batteryIcon).accessibilityHidden(true)
            }
            .font(.caption.weight(.semibold))
            .foregroundStyle(DashboardInk.graphite)
            Text(charge.map { "\($0)%" } ?? "—")
                .font(.system(size: 31, weight: .semibold, design: .monospaced))
                .tracking(-1.2)
            GeometryReader { bounds in
                let fraction = CGFloat(charge ?? 0) / 100
                DashboardStripes(color: Color.black.opacity(0.03))
                    .overlay(alignment: .leading) {
                        DashboardStripes(color: tint)
                            .frame(width: bounds.size.width * fraction)
                            .clipShape(RoundedRectangle(cornerRadius: 5))
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 5))
                    .shadow(color: tint.opacity(0.23), radius: 5, y: 4)
            }
            .frame(height: 17)
            Spacer(minLength: 3)
            Divider().overlay(Color.black.opacity(0.1))
            HStack(spacing: 6) {
                Circle().fill(snapshot?.captureEnabled == true ? DashboardInk.green : .gray.opacity(0.55))
                    .frame(width: 7, height: 7)
                Text(snapshot == nil ? "等待同步" : (snapshot?.captureEnabled == true ? "锁屏时钟已开启" : "锁屏时钟已关闭"))
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(DashboardInk.graphite)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 148, alignment: .topLeading)
        .padding(16)
        .dashboardPaper()
    }
}

private struct NotificationTicket: View {
    let snapshot: RemoteDashboard?

    private var status: String {
        guard let snapshot else { return "连接后同步" }
        return snapshot.notificationAccess ? "暂无通知" : "安卓端未开启通知同步"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("安卓通知")
                Spacer()
                Image(systemName: "arrow.up.right")
            }
            .font(.caption.weight(.semibold))
            .foregroundStyle(DashboardInk.graphite)
            if let snapshot, snapshot.notificationAccess, !snapshot.notifications.isEmpty {
                Text("\(snapshot.notifications.reduce(0) { $0 + $1.count }) 条")
                    .font(.system(size: 23, weight: .semibold, design: .monospaced))
                    .lineLimit(1).minimumScaleFactor(0.6)
                VStack(spacing: 3) {
                    ForEach(Array(snapshot.notifications.prefix(3).enumerated()), id: \.offset) { index, app in
                        HStack(spacing: 6) {
                            Capsule().fill([DashboardInk.green, DashboardInk.coral, DashboardInk.amber][index])
                                .frame(width: 3, height: 13)
                            Text(app.name).lineLimit(1)
                            Spacer(minLength: 0)
                            Text("\(app.count)").monospacedDigit().bold()
                        }
                        .font(.caption)
                    }
                }
                .padding(8)
                .padding(.bottom, 6)
                .background(Color.white)
                .clipShape(TicketEdge())
                .shadow(color: .black.opacity(0.06), radius: 3, y: 3)
                .privacySensitive()
                Spacer(minLength: 0)
            } else {
                Spacer(minLength: 0)
                Image(systemName: snapshot?.notificationAccess == true ? "bell" : "bell.slash")
                    .font(.title2)
                Text(status).font(.caption.weight(.medium))
                    .foregroundStyle(DashboardInk.graphite)
                Spacer(minLength: 0)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 148, alignment: .topLeading)
        .padding(16)
        .dashboardPaper()
        .contentShape(Rectangle())
    }
}

private struct TicketEdge: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: .zero)
        path.addLine(to: CGPoint(x: rect.width, y: 0))
        let width = rect.width / 12
        for i in 0..<12 {
            let x = rect.width - width * CGFloat(i)
            path.addLine(to: CGPoint(x: x, y: rect.height))
            path.addLine(to: CGPoint(x: x - width / 2, y: rect.height - 4))
        }
        path.addLine(to: CGPoint(x: 0, y: rect.height))
        path.closeSubpath()
        return path
    }
}

private struct NotificationDetail: View {
    let snapshot: RemoteDashboard?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("安卓通知").font(.title2.bold())
                Text(DashboardDate.sync(snapshot)).font(.caption).foregroundStyle(.secondary)
                if let snapshot, snapshot.notificationAccess {
                    if snapshot.notifications.isEmpty {
                        Text("暂无通知")
                    } else {
                        VStack(spacing: 13) {
                            ForEach(Array(snapshot.notifications.enumerated()), id: \.offset) { index, app in
                                if index > 0 { Divider().overlay(Color.black.opacity(0.1)) }
                                HStack {
                                    Text(app.name)
                                    Spacer()
                                    Text("\(app.count) 条").monospacedDigit().bold()
                                }
                            }
                        }
                        .padding(18)
                        .dashboardPaper()
                        .privacySensitive()
                    }
                    Text("统计上次连接时安卓通知栏里仍显示的通知条数，可能与应用内的未读消息数不同。")
                        .font(.subheadline).foregroundStyle(.secondary)
                } else {
                    Text("在安卓端开启轻量通知同步并允许通知使用权，下次连接后这里会按应用汇总通知条数。")
                        .font(.subheadline).foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(22)
        }
        .background { DashboardBackdrop() }
    }
}

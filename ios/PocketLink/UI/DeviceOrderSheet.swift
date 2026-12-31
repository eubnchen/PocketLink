import PocketLinkCore
import SwiftUI
import UIKit

/// Interactive Home-screen sheet for drag-to-reorder and pinning a default landing device
/// (e.g. putting a frequently used phone in the middle slot and opening straight to it).
struct DeviceOrderSheet: View {
    @ObservedObject var store: PairedDeviceStore
    @ObservedObject var presence: DevicePresenceStore
    let activeDeviceId: String?
    let haptics: Bool
    let onSelectDevice: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.appEnglish) private var isEn
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        NavigationStack {
            ZStack {
                DashboardBackdrop()

                VStack(spacing: 14) {
                    carouselPreviewStrip
                        .padding(.top, 8)

                    Text(L(
                        "按住右侧手柄拖动可调整主界面从左到右的顺序；点亮 ★ 可将该设备设为每次打开时的默认首屏。",
                        "Drag handles to arrange cards from left to right. Tap ★ to open directly on that device.",
                        en: isEn
                    ))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20)

                    List {
                        ForEach(Array(store.devices.enumerated()), id: \.element.id) { idx, device in
                            orderRow(device: device, index: idx)
                                .listRowInsets(EdgeInsets(top: 5, leading: 16, bottom: 5, trailing: 16))
                                .listRowBackground(Color.clear)
                                .listRowSeparator(.hidden)
                                .deleteDisabled(true)
                        }
                        .onMove { offsets, destination in
                            if haptics {
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            }
                            withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                                store.move(fromOffsets: offsets, toOffset: destination)
                            }
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                    .environment(\.editMode, .constant(.active))
                }
            }
            .navigationTitle(L("调整设备排序", "Reorder Devices", en: isEn))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("完成", "Done", en: isEn)) {
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
    }

    private var carouselPreviewStrip: some View {
        let count = store.devices.count
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(Array(store.devices.enumerated()), id: \.element.id) { idx, device in
                    let isSelected = device.id == activeDeviceId
                    let isDefault = store.isDefaultHome(id: device.id)
                    let posLabel = DeviceOrdering.positionLabel(index: idx, count: count, en: isEn)

                    Button {
                        if haptics {
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        }
                        onSelectDevice(device.id)
                    } label: {
                        HStack(spacing: 5) {
                            if isDefault {
                                Image(systemName: "star.fill")
                                    .font(.system(size: 10, weight: .bold))
                                    .foregroundStyle(Color(red: 1.0, green: 0.80, blue: 0.24))
                            }
                            if let posLabel {
                                Text(posLabel)
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(
                                        isSelected
                                            ? Color.white.opacity(0.84)
                                            : Color.secondary
                                    )
                            }
                            Text(device.name)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(isSelected ? Color.white : Color.primary)
                                .lineLimit(1)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background {
                            if isSelected {
                                Capsule().fill(Color(red: 0.12, green: 0.18, blue: 0.28))
                                    .overlay(Capsule().strokeBorder(Color.white.opacity(0.38), lineWidth: 0.9))
                            } else {
                                Capsule()
                                    .fill(colorScheme == .dark ? Color.white.opacity(0.10) : Color.white.opacity(0.76))
                                    .overlay(
                                        Capsule().strokeBorder(
                                            colorScheme == .dark ? Color.white.opacity(0.20) : Color.white,
                                            lineWidth: 0.85
                                        )
                                    )
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 2)
        }
    }

    private func orderRow(device: PairedDevice, index: Int) -> some View {
        let count = store.devices.count
        let isDefault = store.isDefaultHome(id: device.id)
        let isCenter = count >= 3 && count % 2 == 1 && index == DeviceOrdering.centerIndex(count: count)
        let posLabel = DeviceOrdering.positionLabel(index: index, count: count, en: isEn)
        let online = presence.state(for: device.id) == .online

        return HStack(spacing: 10) {
            Text("\(index + 1)")
                .font(.caption.weight(.bold).monospacedDigit())
                .foregroundStyle(isCenter ? DashboardInk.cyan : DashboardInk.green)
                .frame(width: 26, height: 26)
                .background((isCenter ? DashboardInk.cyan : DashboardInk.green).opacity(0.16), in: Circle())

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Circle()
                        .fill(online ? DashboardInk.green : Color.secondary.opacity(0.42))
                        .frame(width: 6.5, height: 6.5)
                    Text(device.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                }

                if let posLabel {
                    Text(posLabel)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(isCenter ? DashboardInk.cyan : .secondary)
                }
            }

            Spacer(minLength: 4)

            if count >= 3 && !isCenter {
                Button {
                    if haptics {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    }
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                        store.moveToCenter(id: device.id)
                    }
                } label: {
                    Text(L("置中", "Center", en: isEn))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 5)
                        .background(.primary.opacity(0.06), in: Capsule())
                }
                .buttonStyle(.borderless)
                .accessibilityLabel(L("将 \(device.name) 移到正中", "Move \(device.name) to center", en: isEn))
            }

            Button {
                if haptics {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                }
                withAnimation(.spring(response: 0.25, dampingFraction: 0.82)) {
                    store.toggleDefaultDevice(id: device.id)
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: isDefault ? "star.fill" : "star")
                        .font(.caption.weight(.semibold))
                    Text(isDefault ? L("默认首屏", "Default", en: isEn) : L("设为默认", "Pin", en: isEn))
                        .font(.caption2.weight(.semibold))
                }
                .foregroundStyle(isDefault ? Color(red: 0.96, green: 0.72, blue: 0.12) : .secondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(
                    (isDefault ? Color(red: 1.0, green: 0.78, blue: 0.18).opacity(0.18) : Color.primary.opacity(0.06)),
                    in: Capsule()
                )
            }
            .buttonStyle(.borderless)
            .accessibilityLabel(
                isDefault
                    ? L("取消 \(device.name) 默认首屏", "Unpin \(device.name) as default home", en: isEn)
                    : L("将 \(device.name) 设为默认首屏", "Set \(device.name) as default home", en: isEn)
            )
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .liquidGlass(radius: 20, elevated: false)
    }
}

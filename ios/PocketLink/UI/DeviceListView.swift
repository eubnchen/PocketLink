import PocketLinkCore
import SwiftUI

struct DeviceListView: View {
    @ObservedObject var store: PairedDeviceStore
    @State private var showScanner = false
    @State private var activeDevice: PairedDevice?

    var body: some View {
        NavigationStack {
            Group {
                if store.devices.isEmpty {
                    ContentUnavailableView {
                        Label("尚未配对被控手机", systemImage: "iphone.and.arrow.forward")
                    } description: {
                        Text("打开 Android 手机上的 PocketLink，点击右上角「扫码配对」面对面交换端到端加密密钥。")
                    } actions: {
                        Button {
                            showScanner = true
                        } label: {
                            Label("扫码配对", systemImage: "qrcode.viewfinder")
                        }
                        .buttonStyle(.borderedProminent)
                    }
                } else {
                    List {
                        Section("已配对设备（密钥存于 iOS 钥匙串）") {
                            ForEach(store.devices) { device in
                                Button {
                                    activeDevice = device
                                } label: {
                                    HStack(spacing: 12) {
                                        Image(systemName: "smartphone")
                                            .font(.title2)
                                            .foregroundStyle(.cyan)
                                            .frame(width: 38, height: 38)
                                            .background(Color.cyan.opacity(0.14), in: RoundedRectangle(cornerRadius: 10))

                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(device.name)
                                                .font(.headline)
                                                .foregroundStyle(.primary)
                                            Text(device.signalingUrl)
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                        Image(systemName: "play.circle.fill")
                                            .font(.title2)
                                            .foregroundStyle(.cyan)
                                    }
                                    .padding(.vertical, 4)
                                }
                            }
                            .onDelete { indices in
                                for idx in indices {
                                    store.remove(id: store.devices[idx].id)
                                }
                            }
                        }

                        Section {
                            Text("不占用 iOS 系统 VPN，可与 Shadowrocket / Surge / Clash 共存。优先局域网与 P2P 直连，自动回落 Cloudflare Calls 免费 TURN。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("PocketLink")
            .toolbar {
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
            .fullScreenCover(item: $activeDevice) { device in
                RemoteControlView(device: device) {
                    activeDevice = nil
                }
            }
        }
    }
}

import AVFoundation
import PocketLinkCore
import SwiftUI

struct QRScannerSheet: View {
    let onPaired: (PairedDevice) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.appEnglish) private var isEn

    @State private var manualUri: String = ""
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                ZStack {
                    CameraQRPreview { scanned in
                        handleUri(scanned)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 28, style: .continuous)
                            .strokeBorder(
                                LinearGradient(
                                    colors: [.white.opacity(0.75), DashboardInk.cyan.opacity(0.70), DashboardInk.green.opacity(0.65)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                ),
                                lineWidth: 1.5
                            )
                    )
                    .shadow(color: DashboardInk.cyan.opacity(0.22), radius: 18, y: 8)
                    .frame(height: 300)

                    RoundedRectangle(cornerRadius: 20, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.92), style: StrokeStyle(lineWidth: 2, dash: [12, 8]))
                        .frame(width: 210, height: 210)
                }
                .padding(.horizontal)

                Text(L("对准 Android 端 PocketLink 首页二维码即可完成端到端密钥交换",
                       "Align with the QR code on Android PocketLink to complete end-to-end key exchange", en: isEn))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal)

                VStack(alignment: .leading, spacing: 10) {
                    Text(L("或手动粘贴配对链接 (pocketlink://pair?...)", "Or paste pairing URI (pocketlink://pair?...)", en: isEn))
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                    HStack(spacing: 8) {
                        TextField("pocketlink://pair?v=1&...", text: $manualUri)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                            .background(.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        Button(L("导入", "Import", en: isEn)) {
                            handleUri(manualUri)
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color(red: 0.04, green: 0.16, blue: 0.10))
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(
                            LinearGradient(
                                colors: [Color(red: 0.62, green: 1.0, blue: 0.85), DashboardInk.green],
                                startPoint: .top,
                                endPoint: .bottom
                            ),
                            in: Capsule()
                        )
                        .disabled(manualUri.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
                .padding(16)
                .liquidGlass(radius: 24)
                .padding(.horizontal)

                if let errorMessage {
                    Text(errorMessage)
                        .font(.caption)
                        .foregroundStyle(DashboardInk.coral)
                        .padding(.horizontal)
                }
                Spacer()
            }
            .padding(.top)
            .background { DashboardBackdrop() }
            .navigationTitle(L("扫码配对被控端", "Scan Pairing QR", en: isEn))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("关闭", "Close", en: isEn)) { dismiss() }
                }
            }
        }
    }

    private func handleUri(_ raw: String) {
        do {
            let device = try PairingPayloadParser.parse(raw)
            onPaired(device)
            dismiss()
        } catch {
            errorMessage = L("二维码无效或格式不匹配（\(error)）", "Invalid QR code format (\(error))", en: isEn)
        }
    }
}

private struct CameraQRPreview: UIViewControllerRepresentable {
    let onScanned: (String) -> Void

    func makeUIViewController(context: Context) -> QRScannerViewController {
        let vc = QRScannerViewController()
        vc.onScanned = onScanned
        return vc
    }

    func updateUIViewController(_ uiViewController: QRScannerViewController, context: Context) {}
}

private final class QRScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onScanned: ((String) -> Void)?
    private let session = AVCaptureSession()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var didEmit = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            return
        }
        session.addInput(input)

        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]

        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.videoGravity = .resizeAspectFill
        preview.frame = view.bounds
        view.layer.addSublayer(preview)
        self.previewLayer = preview
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        didEmit = false
        DispatchQueue.global(qos: .userInitiated).async { [session] in
            if !session.isRunning { session.startRunning() }
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        DispatchQueue.global(qos: .userInitiated).async { [session] in
            if session.isRunning { session.stopRunning() }
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !didEmit,
              let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              let value = obj.stringValue,
              value.lowercased().hasPrefix("pocketlink://") else {
            return
        }
        didEmit = true
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        onScanned?(value)
    }
}

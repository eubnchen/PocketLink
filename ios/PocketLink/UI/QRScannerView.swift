import AVFoundation
import PocketLinkCore
import SwiftUI

struct QRScannerSheet: View {
    let onPaired: (PairedDevice) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var manualUri: String = ""
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                ZStack {
                    CameraQRPreview { scanned in
                        handleUri(scanned)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 18))
                    .overlay(
                        RoundedRectangle(cornerRadius: 18)
                            .stroke(Color.cyan.opacity(0.8), lineWidth: 2)
                    )
                    .frame(height: 300)

                    RoundedRectangle(cornerRadius: 14)
                        .strokeBorder(Color.white.opacity(0.9), style: StrokeStyle(lineWidth: 2, dash: [10]))
                        .frame(width: 210, height: 210)
                }
                .padding(.horizontal)

                Text("对准 Android 端 PocketLink 首页二维码即可完成端到端密钥交换")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal)

                Divider()

                VStack(alignment: .leading, spacing: 8) {
                    Text("或手动粘贴配对链接 (pocketlink://pair?...)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    HStack {
                        TextField("pocketlink://pair?v=1&...", text: $manualUri)
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Button("导入") {
                            handleUri(manualUri)
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(manualUri.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
                .padding(.horizontal)

                if let errorMessage {
                    Text(errorMessage)
                        .font(.caption)
                        .foregroundStyle(.red)
                        .padding(.horizontal)
                }
                Spacer()
            }
            .padding(.top)
            .navigationTitle("扫码配对被控端")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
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
            errorMessage = "二维码无效或格式不匹配（\(error)）"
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

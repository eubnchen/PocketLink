import CoreImage
import Foundation
import PocketLinkCore
import UIKit
import VideoToolbox

/// Optional, read-only observation of the authenticated video. The normal display path
/// is independent. No view capture, file access or synthetic input is involved.
final class RemoteFrameMonitor {
    /// Delivered off-main. A nil image with black=true keeps controls paused.
    var onChange: ((Bool, UIImage?, Date?) -> Void)?

    private let queue = DispatchQueue(label: "com.pocketlink.reference.decoding", qos: .utility)
    private let pending = DispatchSemaphore(value: 4)
    private let context = CIContext(options: [.cacheIntermediates: false])
    private var decoder: VTDecompressionSession?
    private var format: CMVideoFormatDescription?
    private var sps: Data?
    private var pps: Data?
    private var size = CGSize.zero
    private var lastID: UInt32?
    private var lastProbe: TimeInterval = 0
    private var window = ReferenceFrameWindow<UIImage>()
    private var timer: DispatchSourceTimer?

    deinit {
        timer?.cancel()
        if let decoder { VTDecompressionSessionInvalidate(decoder) }
    }

    /// Never block the WebRTC queue. An overrun skips to a new independently decodable frame.
    func ingest(_ frame: AssembledH264Frame, sps: Data? = nil, pps: Data? = nil) {
        guard pending.wait(timeout: .now()) == .success else { return }
        let now = ProcessInfo.processInfo.systemUptime
        let date = Date()
        queue.async { [weak self, pending] in
            defer { pending.signal() }
            guard let self else { return }
            autoreleasepool {
                self.decode(frame, sps: frame.sps ?? sps, pps: frame.pps ?? pps,
                            time: now, date: date)
            }
        }
    }

    func reset() {
        queue.async { [weak self] in
            self?.clear()
        }
    }

    private func clear(formatChanged: Bool = false) {
        timer?.cancel()
        timer = nil
        releaseDecoder()
        sps = nil
        pps = nil
        size = .zero
        lastID = nil
        lastProbe = 0
        if formatChanged {
            let change = window.formatChanged()
            publish(change)
        } else {
            // Reset is silent. Only an actual decoded visible frame can confirm recovery.
            window = ReferenceFrameWindow()
        }
    }

    private func releaseDecoder() {
        if let decoder { VTDecompressionSessionInvalidate(decoder) }
        decoder = nil
        format = nil
    }

    private func decode(_ frame: AssembledH264Frame, sps newSPS: Data?, pps newPPS: Data?,
                        time: TimeInterval, date: Date) {
        let dimensions = CGSize(width: frame.width, height: frame.height)
        if dimensions != size ||
            (sps != nil && newSPS != nil && sps != newSPS) ||
            (pps != nil && newPPS != nil && pps != newPPS) {
            clear(formatChanged: true)
            size = dimensions
        }
        if let newSPS { sps = newSPS }
        if let newPPS { pps = newPPS }

        if let lastID, frame.frameId != lastID &+ 1 { releaseDecoder() }
        lastID = frame.frameId
        guard !frame.avccData.isEmpty else { return }
        if decoder == nil {
            guard frame.isKeyFrame, let sps, let pps else { return }
            prepare(sps: sps, pps: pps)
        }
        guard let decoder, let format,
              let sample = sampleBuffer(frame.avccData, format: format) else { return }

        // Keep H.264 prediction intact but only analyse a few luma planes per second.
        // No asynchronous/temporal flags: VideoToolbox completes the block before return.
        let output = Output()
        let status = VTDecompressionSessionDecodeFrame(
            decoder, sampleBuffer: sample, flags: [], infoFlagsOut: nil
        ) { status, _, image, _, _ in
            if status == noErr { output.buffer = image }
        }
        guard status == noErr else { releaseDecoder(); return }
        guard time - lastProbe >= 0.08, let pixelBuffer = output.buffer,
              let dark = isBlack(pixelBuffer) else { return }
        lastProbe = time
        if timer == nil { startExpiryTimer() }
        let renderer = context
        let change = window.observe(black: dark, time: time, date: date) {
            Self.thumbnail(pixelBuffer, context: renderer)
        }
        publish(change)
    }

    private final class Output: @unchecked Sendable {
        var buffer: CVPixelBuffer?
    }

    private func startExpiryTimer() {
        let ticker = DispatchSource.makeTimerSource(queue: queue)
        ticker.schedule(deadline: .now() + 0.25, repeating: 0.25)
        ticker.setEventHandler { [weak self] in
            guard let self else { return }
            let event = self.window.expire(at: ProcessInfo.processInfo.systemUptime)
            self.publish(event)
        }
        timer = ticker
        ticker.resume()
    }

    private func publish(_ event: ReferenceFrameWindow<UIImage>.Change?) {
        switch event {
        case .black(let reference): onChange?(true, reference?.thumbnail, reference?.date)
        case .live: onChange?(false, nil, nil)
        case .expired: onChange?(true, nil, nil)
        case nil: break
        }
    }

    private func prepare(sps: Data, pps: Data) {
        guard !sps.isEmpty, !pps.isEmpty else { return }
        var description: CMVideoFormatDescription?
        let result = sps.withUnsafeBytes { a in
            pps.withUnsafeBytes { b -> OSStatus in
                guard let p = a.bindMemory(to: UInt8.self).baseAddress,
                      let q = b.bindMemory(to: UInt8.self).baseAddress else { return kCMFormatDescriptionError_InvalidParameter }
                return CMVideoFormatDescriptionCreateFromH264ParameterSets(
                    allocator: kCFAllocatorDefault, parameterSetCount: 2,
                    parameterSetPointers: [p, q], parameterSetSizes: [sps.count, pps.count],
                    nalUnitHeaderLength: 4, formatDescriptionOut: &description)
            }
        }
        guard result == noErr, let description else { return }
        let dimensions = CMVideoFormatDescriptionGetDimensions(description)
        guard (1...4096).contains(dimensions.width), (1...4096).contains(dimensions.height) else { return }
        let hardware = [kVTVideoDecoderSpecification_RequireHardwareAcceleratedVideoDecoder: true] as CFDictionary
        let attributes = [kCVPixelBufferPixelFormatTypeKey: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange] as CFDictionary
        var session: VTDecompressionSession?
        guard VTDecompressionSessionCreate(
            allocator: nil, formatDescription: description, decoderSpecification: hardware,
            imageBufferAttributes: attributes, outputCallback: nil, decompressionSessionOut: &session
        ) == noErr, let session else { return }
        decoder = session
        format = description
    }

    private func sampleBuffer(_ data: Data, format: CMVideoFormatDescription) -> CMSampleBuffer? {
        var block: CMBlockBuffer?
        guard CMBlockBufferCreateWithMemoryBlock(
            allocator: kCFAllocatorDefault, memoryBlock: nil, blockLength: data.count,
            blockAllocator: kCFAllocatorDefault, customBlockSource: nil, offsetToData: 0,
            dataLength: data.count, flags: 0, blockBufferOut: &block
        ) == noErr, let block else { return nil }
        let copied = data.withUnsafeBytes { bytes -> OSStatus in
            guard let pointer = bytes.baseAddress else { return kCMBlockBufferBadCustomBlockSourceErr }
            return CMBlockBufferReplaceDataBytes(with: pointer, blockBuffer: block,
                                                 offsetIntoDestination: 0, dataLength: data.count)
        }
        guard copied == noErr else { return nil }
        var size = data.count
        var sample: CMSampleBuffer?
        let status = CMSampleBufferCreateReady(
            allocator: kCFAllocatorDefault, dataBuffer: block, formatDescription: format,
            sampleCount: 1, sampleTimingEntryCount: 0, sampleTimingArray: nil,
            sampleSizeEntryCount: 1, sampleSizeArray: &size, sampleBufferOut: &sample)
        return status == noErr ? sample : nil
    }

    /// Uniform black is a heuristic only. A missing/unreadable frame is never classified.
    private func isBlack(_ buffer: CVPixelBuffer) -> Bool? {
        guard CVPixelBufferGetPixelFormatType(buffer) == kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
              CVPixelBufferGetPlaneCount(buffer) == 2,
              CVPixelBufferLockBaseAddress(buffer, .readOnly) == kCVReturnSuccess else { return nil }
        defer { CVPixelBufferUnlockBaseAddress(buffer, .readOnly) }
        guard let y = CVPixelBufferGetBaseAddressOfPlane(buffer, 0)?.assumingMemoryBound(to: UInt8.self) else { return nil }
        let width = CVPixelBufferGetWidthOfPlane(buffer, 0)
        let height = CVPixelBufferGetHeightOfPlane(buffer, 0)
        let pitch = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        guard width >= 64, height >= 64, pitch >= width else { return nil }
        // Video-range black is 16. Only exclude narrow system/status edges.
        let rows = stride(from: height / 20, to: height - height / 20, by: max(1, height / 80))
        for row in rows {
            for x in stride(from: width / 30, to: width - width / 30, by: max(1, width / 64)) {
                if y[row * pitch + x] > 21 { return false }
            }
        }
        return true
    }

    private static func thumbnail(_ buffer: CVPixelBuffer, context: CIContext) -> UIImage? {
        let input = CIImage(cvPixelBuffer: buffer)
        let scale = min(1, 480 / max(input.extent.width, input.extent.height))
        let image = input.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cg = context.createCGImage(image, from: image.extent.integral,
                                             format: .RGBA8, colorSpace: CGColorSpaceCreateDeviceRGB(),
                                             deferred: false) else { return nil }
        return UIImage(cgImage: cg)
    }
}

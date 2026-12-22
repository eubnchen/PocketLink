import CoreImage
import Foundation
import PocketLinkCore
import UIKit
import VideoToolbox

/// Non-blocking passive luminance observer for protected (FLAG_SECURE) black frames
/// and optional read-only pre-black reference thumbnails. Never blocks or interrupts
/// primary H.264 display rendering on unlocked screens.
final class RemoteFrameMonitor {
    typealias Window = ReferenceFrameWindow<UIImage>
    var onChange: ((Window.Change) -> Void)?
    var onNeedPicture: (() -> Void)?
    var onStatus: ((String) -> Void)?
    private let retainReference: Bool
    private var window: Window
    // Only touched on the serial video ingest queue.
    private var reportedOverflow = false
    private var lastRefresh: TimeInterval?
    private var needsKeyframeSync = true

    init(retainReference: Bool, initiallyBlack: Bool) {
        self.retainReference = retainReference
        window = Window(retainReference: retainReference, initiallyBlack: initiallyBlack)
    }

    private let queue = DispatchQueue(label: "com.pocketlink.reference.decoding", qos: .utility)
    private let pending = DispatchSemaphore(value: 8)
    private lazy var context = CIContext(options: [.cacheIntermediates: false])
    private var decoder: VTDecompressionSession?
    private var format: CMVideoFormatDescription?
    private var sps: Data?
    private var pps: Data?
    private var size = CGSize.zero
    private var lastID: UInt32?
    private var timer: DispatchSourceTimer?

    deinit {
        timer?.cancel()
        if let decoder { VTDecompressionSessionInvalidate(decoder) }
    }

    /// Never block the WebRTC queue. On bursts, quietly drop frames until the next keyframe
    /// resynchronizes this passive observer—never tear down the primary stream.
    func ingest(_ frame: AssembledH264Frame, sps: Data? = nil, pps: Data? = nil) {
        guard pending.wait(timeout: .now()) == .success else {
            if !reportedOverflow {
                reportedOverflow = true
                queue.async { [weak self] in
                    guard let self else { return }
                    self.needsKeyframeSync = true
                    self.onStatus?("burst_skip")
                }
            }
            return
        }
        reportedOverflow = false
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
        needsKeyframeSync = true
        if formatChanged {
            // Only discard stale black-screen thumbnails; never lock out live display.
            _ = window.formatChanged()
        } else {
            window = Window(retainReference: retainReference)
        }
    }

    private func releaseDecoder() {
        if let decoder { VTDecompressionSessionInvalidate(decoder) }
        decoder = nil
        format = nil
    }

    private func resyncSilently(status: String) {
        releaseDecoder()
        needsKeyframeSync = true
        onStatus?(status)
        // Only ask for a fresh keyframe when actively stuck in confirmed black-screen protection.
        guard window.black else { return }
        let now = ProcessInfo.processInfo.systemUptime
        if let lastRefresh, now - lastRefresh < 1.5 { return }
        lastRefresh = now
        onNeedPicture?()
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

        if let lastID, frame.frameId != lastID &+ 1 {
            if frame.isKeyFrame {
                releaseDecoder()
                needsKeyframeSync = false
            } else {
                needsKeyframeSync = true
            }
        }
        lastID = frame.frameId
        guard !frame.isConfig, !frame.avccData.isEmpty else { return }

        if needsKeyframeSync || decoder == nil {
            guard frame.isKeyFrame, let sps, let pps else { return }
            releaseDecoder()
            prepare(sps: sps, pps: pps)
            needsKeyframeSync = false
        }
        guard let decoder, let format,
              let sample = sampleBuffer(frame.avccData, format: format) else {
            resyncSilently(status: "sample_err")
            return
        }

        // No asynchronous/temporal flags: VideoToolbox completes the block before return.
        let output = Output()
        let status = VTDecompressionSessionDecodeFrame(
            decoder, sampleBuffer: sample, flags: [], infoFlagsOut: nil
        ) { cbStatus, _, image, _, _ in
            output.status = cbStatus
            if cbStatus == noErr { output.buffer = image }
        }
        guard status == noErr, output.status == noErr, let pixelBuffer = output.buffer else {
            let code = status != noErr ? status : output.status
            resyncSilently(status: "vt_err:\(code)")
            return
        }
        guard let dark = isBlack(pixelBuffer) else {
            let fmt = CVPixelBufferGetPixelFormatType(pixelBuffer)
            resyncSilently(status: "fmt_err:\(fmt)")
            return
        }
        onStatus?(dark ? "black" : "ok")
        if retainReference && timer == nil { startExpiryTimer() }
        let renderer = retainReference ? context : nil
        let change = window.observe(black: dark, time: time, date: date) {
            guard let renderer else { return nil }
            return Self.thumbnail(pixelBuffer, context: renderer)
        }
        if case .recovering = change {
            // Static screens sometimes send only one visible frame. Ask for one more.
            for delay in [0.3, 0.95] {
                queue.asyncAfter(deadline: .now() + delay) { [weak self] in
                    guard let self, self.window.recoveryStarted == time else { return }
                    self.onNeedPicture?()
                }
            }
        } else {
            publish(change)
        }
    }

    private final class Output: @unchecked Sendable {
        var buffer: CVPixelBuffer?
        var status: OSStatus = noErr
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
        if let event { onChange?(event) }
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
        let attributes = [kCVPixelBufferPixelFormatTypeKey: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange] as CFDictionary
        var session: VTDecompressionSession?
        guard VTDecompressionSessionCreate(
            allocator: nil, formatDescription: description, decoderSpecification: nil,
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

    /// Screen darkness is only a safety signal. It cannot identify the current app or unlock UI.
    private func isBlack(_ buffer: CVPixelBuffer) -> Bool? {
        let formatType = CVPixelBufferGetPixelFormatType(buffer)
        let threshold: UInt8
        switch formatType {
        case kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange:
            threshold = 21
        case kCVPixelFormatType_420YpCbCr8BiPlanarFullRange:
            threshold = 8
        default:
            return nil
        }
        guard CVPixelBufferGetPlaneCount(buffer) == 2,
              CVPixelBufferLockBaseAddress(buffer, .readOnly) == kCVReturnSuccess else { return nil }
        defer { CVPixelBufferUnlockBaseAddress(buffer, .readOnly) }
        guard let y = CVPixelBufferGetBaseAddressOfPlane(buffer, 0)?.assumingMemoryBound(to: UInt8.self) else { return nil }
        let width = CVPixelBufferGetWidthOfPlane(buffer, 0)
        let height = CVPixelBufferGetHeightOfPlane(buffer, 0)
        let pitch = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        guard pitch >= width else { return nil }
        return FrameLuminance.isBlack(width: width, height: height, threshold: threshold) { x, row in
            y[row * pitch + x]
        }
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

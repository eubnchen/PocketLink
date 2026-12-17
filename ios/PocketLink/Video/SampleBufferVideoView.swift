import AVFoundation
import CoreMedia
import PocketLinkCore
import SwiftUI
import UIKit

/// Hardware-accelerated H.264 renderer backed directly by AVSampleBufferDisplayLayer (VideoToolbox).
/// Consumes reassembled AVCC NALUs with zero transcoding and immediate display scheduling.
final class H264DisplayEngine {
    let displayLayer = AVSampleBufferDisplayLayer()

    private let decodeQueue = DispatchQueue(label: "com.pocketlink.h264.display", qos: .userInteractive)
    private var formatDescription: CMVideoFormatDescription?
    private var cachedSps: Data?
    private var cachedPps: Data?
    private var awaitingKeyframe = true

    var onRequestVideoReset: (() -> Void)?

    init() {
        displayLayer.videoGravity = .resizeAspect
        displayLayer.backgroundColor = UIColor.black.cgColor
    }

    func flushAndAwaitKeyframe() {
        decodeQueue.async { [weak self] in
            guard let self else { return }
            self.awaitingKeyframe = true
            DispatchQueue.main.async {
                self.displayLayer.sampleBufferRenderer.flush()
            }
        }
    }

    func enqueue(frame: AssembledH264Frame) {
        decodeQueue.async { [weak self] in
            self?.processOnQueue(frame)
        }
    }

    private func processOnQueue(_ frame: AssembledH264Frame) {
        var parameterSetsChanged = false
        if let sps = frame.sps, sps != cachedSps {
            cachedSps = sps
            parameterSetsChanged = true
        }
        if let pps = frame.pps, pps != cachedPps {
            cachedPps = pps
            parameterSetsChanged = true
        }

        if parameterSetsChanged || formatDescription == nil {
            if let sps = cachedSps, let pps = cachedPps {
                formatDescription = createFormatDescription(sps: sps, pps: pps)
                awaitingKeyframe = true
            }
        }

        guard let formatDesc = formatDescription, !frame.avccData.isEmpty else {
            return
        }

        if awaitingKeyframe {
            guard frame.isKeyFrame else { return }
            awaitingKeyframe = false
        }

        let renderer = displayLayer.sampleBufferRenderer
        if renderer.status == .failed || renderer.requiresFlushToResumeDecoding {
            renderer.flush()
            awaitingKeyframe = true
            onRequestVideoReset?()
            guard frame.isKeyFrame else { return }
            awaitingKeyframe = false
        }

        guard let sampleBuffer = createSampleBuffer(avccData: frame.avccData, formatDescription: formatDesc) else {
            return
        }

        if renderer.isReadyForMoreMediaData {
            renderer.enqueue(sampleBuffer)
        }
    }

    private func createFormatDescription(sps: Data, pps: Data) -> CMVideoFormatDescription? {
        var desc: CMVideoFormatDescription?
        let status: OSStatus = sps.withUnsafeBytes { spsBuf in
            pps.withUnsafeBytes { ppsBuf in
                guard let spsPtr = spsBuf.bindMemory(to: UInt8.self).baseAddress,
                      let ppsPtr = ppsBuf.bindMemory(to: UInt8.self).baseAddress else {
                    return kCMFormatDescriptionError_InvalidParameter
                }
                let pointers: [UnsafePointer<UInt8>] = [spsPtr, ppsPtr]
                let sizes: [Int] = [sps.count, pps.count]
                return CMVideoFormatDescriptionCreateFromH264ParameterSets(
                    allocator: kCFAllocatorDefault,
                    parameterSetCount: 2,
                    parameterSetPointers: pointers,
                    parameterSetSizes: sizes,
                    nalUnitHeaderLength: 4,
                    formatDescriptionOut: &desc
                )
            }
        }
        return status == noErr ? desc : nil
    }

    private func createSampleBuffer(
        avccData: Data,
        formatDescription: CMVideoFormatDescription
    ) -> CMSampleBuffer? {
        let count = avccData.count
        var blockBuffer: CMBlockBuffer?
        let allocStatus = CMBlockBufferCreateWithMemoryBlock(
            allocator: kCFAllocatorDefault,
            memoryBlock: nil,
            blockLength: count,
            blockAllocator: kCFAllocatorDefault,
            customBlockSource: nil,
            offsetToData: 0,
            dataLength: count,
            flags: 0,
            blockBufferOut: &blockBuffer
        )
        guard allocStatus == kCMBlockBufferNoErr, let block = blockBuffer else {
            return nil
        }

        let replaceStatus = avccData.withUnsafeBytes { rawBuf -> OSStatus in
            guard let ptr = rawBuf.baseAddress else { return kCMBlockBufferBadCustomBlockSourceErr }
            return CMBlockBufferReplaceDataBytes(
                with: ptr,
                blockBuffer: block,
                offsetIntoDestination: 0,
                dataLength: count
            )
        }
        guard replaceStatus == kCMBlockBufferNoErr else { return nil }

        var sampleBuffer: CMSampleBuffer?
        var sampleSize = count
        var timing = CMSampleTimingInfo(
            duration: .invalid,
            presentationTimeStamp: .zero,
            decodeTimeStamp: .invalid
        )
        let sbStatus = CMSampleBufferCreateReady(
            allocator: kCFAllocatorDefault,
            dataBuffer: block,
            formatDescription: formatDescription,
            sampleCount: 1,
            sampleTimingEntryCount: 1,
            sampleTimingArray: &timing,
            sampleSizeEntryCount: 1,
            sampleSizeArray: &sampleSize,
            sampleBufferOut: &sampleBuffer
        )
        guard sbStatus == noErr, let sb = sampleBuffer else { return nil }

        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: true) {
            let dict = unsafeBitCast(CFArrayGetValueAtIndex(attachments, 0), to: CFMutableDictionary.self)
            CFDictionarySetValue(
                dict,
                Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                Unmanaged.passUnretained(kCFBooleanTrue).toOpaque()
            )
        }
        return sb
    }
}

final class SampleBufferContainerView: UIView {
    private let displayLayer: AVSampleBufferDisplayLayer

    init(displayLayer: AVSampleBufferDisplayLayer) {
        self.displayLayer = displayLayer
        super.init(frame: .zero)
        backgroundColor = .black
        layer.addSublayer(displayLayer)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        displayLayer.frame = bounds
        CATransaction.commit()
    }
}

struct SampleBufferVideoView: UIViewRepresentable {
    let engine: H264DisplayEngine

    func makeUIView(context: Context) -> SampleBufferContainerView {
        SampleBufferContainerView(displayLayer: engine.displayLayer)
    }

    func updateUIView(_ uiView: SampleBufferContainerView, context: Context) {
        uiView.setNeedsLayout()
    }
}

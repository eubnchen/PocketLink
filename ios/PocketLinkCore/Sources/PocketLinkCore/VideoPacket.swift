import Foundation

public struct VideoPacketHeader: Equatable, Sendable {
    public static let version: UInt8 = 0x01
    public static let headerBytes = 20

    public static let flagConfig: UInt8 = 0x01
    public static let flagKeyframe: UInt8 = 0x02
    public static let flagFirst: UInt8 = 0x04
    public static let flagLast: UInt8 = 0x08

    public let version: UInt8
    public let flags: UInt8
    public let chunkIdx: UInt16
    public let chunkCount: UInt16
    public let width: UInt16
    public let height: UInt16
    public let frameId: UInt32
    public let ptsMs: UInt32

    public var isConfig: Bool { (flags & Self.flagConfig) != 0 }
    public var isKeyFrame: Bool { (flags & Self.flagKeyframe) != 0 }
    public var isFirst: Bool { (flags & Self.flagFirst) != 0 }
    public var isLast: Bool { (flags & Self.flagLast) != 0 }

    public static func parse(_ data: Data) -> (header: VideoPacketHeader, payload: Data)? {
        guard data.count >= headerBytes else { return nil }
        let base = data.startIndex
        let ver = data[base]
        guard ver == version else { return nil }

        func u16(_ offset: Int) -> UInt16 {
            (UInt16(data[base + offset]) << 8) | UInt16(data[base + offset + 1])
        }
        func u32(_ offset: Int) -> UInt32 {
            (UInt32(data[base + offset]) << 24)
                | (UInt32(data[base + offset + 1]) << 16)
                | (UInt32(data[base + offset + 2]) << 8)
                | UInt32(data[base + offset + 3])
        }

        let header = VideoPacketHeader(
            version: ver,
            flags: data[base + 1],
            chunkIdx: u16(2),
            chunkCount: u16(4),
            width: u16(6),
            height: u16(8),
            frameId: u32(12),
            ptsMs: u32(16)
        )
        let payload = data.subdata(in: (base + headerBytes)..<data.endIndex)
        return (header, payload)
    }
}

public struct AssembledH264Frame: Equatable, Sendable {
    public let frameId: UInt32
    public let ptsMs: UInt32
    public let width: Int
    public let height: Int
    public let isConfig: Bool
    public let isKeyFrame: Bool
    public let sps: Data?
    public let pps: Data?
    /// 4-byte big-endian length-prefixed AVCC NALUs ready for CMBlockBuffer / AVSampleBufferDisplayLayer
    public let avccData: Data
}

/// Reassembles 16 KiB WebRTC DataChannel video chunks into complete H.264 frames,
/// extracts SPS/PPS parameter sets, and converts Annex-B NALUs into AVCC format for VideoToolbox.
public final class H264StreamReassembler {
    private var activeFrameId: UInt32?
    private var expectedChunks: UInt16 = 0
    private var nextChunkIdx: UInt16 = 0
    private var buffer = Data()

    public private(set) var latestSps: Data?
    public private(set) var latestPps: Data?
    public private(set) var latestWidth: Int = 0
    public private(set) var latestHeight: Int = 0

    public init() {}

    public func reset() {
        activeFrameId = nil
        expectedChunks = 0
        nextChunkIdx = 0
        buffer.removeAll(keepingCapacity: true)
    }

    public func ingestChunk(_ packet: Data) -> AssembledH264Frame? {
        guard let (header, payload) = VideoPacketHeader.parse(packet),
              header.chunkCount > 0,
              header.chunkIdx < header.chunkCount else {
            return nil
        }

        if header.width > 0 && header.height > 0 {
            latestWidth = Int(header.width)
            latestHeight = Int(header.height)
        }

        if header.chunkIdx == 0 {
            activeFrameId = header.frameId
            expectedChunks = header.chunkCount
            nextChunkIdx = 1
            buffer.removeAll(keepingCapacity: true)
            buffer.append(payload)
        } else {
            guard activeFrameId == header.frameId,
                  header.chunkIdx == nextChunkIdx,
                  header.chunkCount == expectedChunks else {
                // Out-of-order or incomplete prior frame; drop partial state cleanly
                reset()
                return nil
            }
            buffer.append(payload)
            nextChunkIdx += 1
        }

        guard nextChunkIdx == expectedChunks else {
            return nil
        }

        let annexB = buffer
        reset()

        let nalus = AnnexBParser.splitNALUnits(annexB)
        var sps: Data?
        var pps: Data?
        var avcc = Data()
        avcc.reserveCapacity(annexB.count + nalus.count * 4)

        for nalu in nalus {
            guard let firstByte = nalu.first else { continue }
            let naluType = firstByte & 0x1F
            switch naluType {
            case 7: // SPS
                sps = nalu
                latestSps = nalu
            case 8: // PPS
                pps = nalu
                latestPps = nalu
            default:
                var lenBE = UInt32(nalu.count).bigEndian
                withUnsafeBytes(of: &lenBE) { avcc.append(contentsOf: $0) }
                avcc.append(nalu)
            }
        }

        return AssembledH264Frame(
            frameId: header.frameId,
            ptsMs: header.ptsMs,
            width: latestWidth,
            height: latestHeight,
            isConfig: header.isConfig,
            isKeyFrame: header.isKeyFrame,
            sps: sps,
            pps: pps,
            avccData: avcc
        )
    }
}

public enum AnnexBParser {
    /// Extracts raw H.264 NAL units (without 00 00 01 / 00 00 00 01 start codes).
    public static func splitNALUnits(_ data: Data) -> [Data] {
        let bytes = [UInt8](data)
        let count = bytes.count
        guard count >= 4 else { return [] }

        var starts: [(startCodeIndex: Int, payloadStart: Int)] = []
        var i = 0
        while i + 2 < count {
            if bytes[i] == 0x00 && bytes[i + 1] == 0x00 {
                if bytes[i + 2] == 0x01 {
                    starts.append((i, i + 3))
                    i += 3
                    continue
                } else if i + 3 < count && bytes[i + 2] == 0x00 && bytes[i + 3] == 0x01 {
                    starts.append((i, i + 4))
                    i += 4
                    continue
                }
            }
            i += 1
        }

        guard !starts.isEmpty else { return [] }
        var result: [Data] = []
        result.reserveCapacity(starts.count)

        for idx in 0..<starts.count {
            let payloadStart = starts[idx].payloadStart
            let payloadEnd = (idx + 1 < starts.count) ? starts[idx + 1].startCodeIndex : count
            if payloadEnd > payloadStart {
                result.append(Data(bytes[payloadStart..<payloadEnd]))
            }
        }
        return result
    }
}

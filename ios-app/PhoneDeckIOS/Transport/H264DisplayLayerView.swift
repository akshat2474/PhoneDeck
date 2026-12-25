import AVFoundation
import CoreMedia
import Foundation
import SwiftUI
import UIKit

/// Pure Annex-B NAL unit parser & AVCC packet builder tested directly by unit tests.
public enum H264AnnexBConverter {
    public struct ParsedAccessUnit: Sendable, Equatable {
        public let sps: Data?
        public let pps: Data?
        public let vclNals: [Data]
        public let isKeyframe: Bool
    }

    public static func splitNALUnits(from annexB: Data) -> [Data] {
        let bytes = [UInt8](annexB)
        let count = bytes.count
        guard count > 3 else { return [] }

        var starts: [(offset: Int, codeLen: Int)] = []
        var i = 0
        while i + 2 < count {
            if bytes[i] == 0 && bytes[i + 1] == 0 {
                if i + 3 < count && bytes[i + 2] == 0 && bytes[i + 3] == 1 {
                    starts.append((i, 4))
                    i += 4
                    continue
                } else if bytes[i + 2] == 1 {
                    starts.append((i, 3))
                    i += 3
                    continue
                }
            }
            i += 1
        }
        guard !starts.isEmpty else { return [] }

        var nals: [Data] = []
        nals.reserveCapacity(starts.count)
        for idx in starts.indices {
            let bodyStart = starts[idx].offset + starts[idx].codeLen
            let bodyEnd = (idx + 1 < starts.count) ? starts[idx + 1].offset : count
            if bodyStart < bodyEnd {
                nals.append(Data(bytes[bodyStart..<bodyEnd]))
            }
        }
        return nals
    }

    public static func parseAccessUnit(from annexB: Data) -> ParsedAccessUnit {
        let nals = splitNALUnits(from: annexB)
        var sps: Data?
        var pps: Data?
        var vcls: [Data] = []
        var isKey = false
        for nal in nals {
            guard let first = nal.first else { continue }
            let nalType = first & 0x1F
            switch nalType {
            case 7:
                sps = nal
            case 8:
                pps = nal
            case 5:
                isKey = true
                vcls.append(nal)
            case 1:
                vcls.append(nal)
            default:
                break
            }
        }
        return ParsedAccessUnit(sps: sps, pps: pps, vclNals: vcls, isKeyframe: isKey)
    }

    public static func makeAVCCPayload(from vclNals: [Data]) -> Data {
        var total = 0
        for nal in vclNals { total += 4 + nal.count }
        var out = Data(capacity: total)
        for nal in vclNals {
            var beLen = UInt32(nal.count).bigEndian
            withUnsafeBytes(of: &beLen) { out.append(contentsOf: $0) }
            out.append(nal)
        }
        return out
    }
}

/// Hardware-accelerated 120Hz ProMotion H.264 decoder feeding `AVSampleBufferDisplayLayer`.
public final class H264VideoRenderer: @unchecked Sendable {
    private let queue = DispatchQueue(label: "com.phonedeck.ios.h264", qos: .userInteractive)
    private weak var videoRenderer: AVSampleBufferVideoRenderer?
    private var formatDesc: CMVideoFormatDescription?
    private var lastSPS: Data?
    private var lastPPS: Data?
    private var waitingForKeyframe = true
    private var frameCounter = 0
    private var windowStartNs = DispatchTime.now().uptimeNanoseconds

    public var onStatsUpdate: (@Sendable (_ fps: Int, _ width: Int, _ height: Int) -> Void)?

    public init() {}

    @MainActor
    public func attach(layer: AVSampleBufferDisplayLayer) {
        let renderer = layer.sampleBufferRenderer
        attach(renderer: renderer)
    }

    private func attach(renderer: AVSampleBufferVideoRenderer) {
        nonisolated(unsafe) let box = renderer
        queue.async { [weak self] in
            self?.videoRenderer = box
            self?.waitingForKeyframe = true
        }
    }

    public func detach() {
        queue.async { [weak self] in
            self?.videoRenderer?.flush(removingDisplayedImage: true)
            self?.videoRenderer = nil
            self?.formatDesc = nil
            self?.waitingForKeyframe = true
        }
    }

    public func reset() {
        queue.async { [weak self] in
            self?.videoRenderer?.flush(removingDisplayedImage: true)
            self?.formatDesc = nil
            self?.lastSPS = nil
            self?.lastPPS = nil
            self?.waitingForKeyframe = true
        }
    }

    public func enqueue(annexB: Data, width: Int, height: Int) {
        queue.async { [weak self] in
            self?.decodeOnQueue(annexB: annexB, width: width, height: height)
        }
    }

    private func decodeOnQueue(annexB: Data, width: Int, height: Int) {
        guard let renderer = videoRenderer else { return }
        let au = H264AnnexBConverter.parseAccessUnit(from: annexB)

        if let sps = au.sps, let pps = au.pps {
            if sps != lastSPS || pps != lastPPS || formatDesc == nil {
                if let created = buildFormatDescription(sps: sps, pps: pps) {
                    formatDesc = created
                    lastSPS = sps
                    lastPPS = pps
                }
            }
        }

        if waitingForKeyframe {
            guard au.isKeyframe, formatDesc != nil else { return }
            waitingForKeyframe = false
        }

        guard let desc = formatDesc, !au.vclNals.isEmpty else { return }
        let avcc = H264AnnexBConverter.makeAVCCPayload(from: au.vclNals)
        guard let sampleBuffer = makeSampleBuffer(avcc: avcc, formatDescription: desc) else { return }

        if renderer.status == .failed {
            renderer.flush()
            waitingForKeyframe = true
            return
        }
        renderer.enqueue(sampleBuffer)

        frameCounter += 1
        let nowNs = DispatchTime.now().uptimeNanoseconds
        let elapsedNs = nowNs - windowStartNs
        if elapsedNs >= 1_000_000_000 {
            let fps = Int((Double(frameCounter) / (Double(elapsedNs) / 1_000_000_000.0)).rounded())
            frameCounter = 0
            windowStartNs = nowNs
            onStatsUpdate?(fps, width, height)
        }
    }

    private func buildFormatDescription(sps: Data, pps: Data) -> CMVideoFormatDescription? {
        var desc: CMVideoFormatDescription?
        let status: OSStatus = sps.withUnsafeBytes { spsBuf in
            pps.withUnsafeBytes { ppsBuf in
                guard let spsBase = spsBuf.baseAddress?.assumingMemoryBound(to: UInt8.self),
                      let ppsBase = ppsBuf.baseAddress?.assumingMemoryBound(to: UInt8.self) else {
                    return -1
                }
                let pointers: [UnsafePointer<UInt8>] = [spsBase, ppsBase]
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

    private func makeSampleBuffer(avcc: Data, formatDescription: CMVideoFormatDescription) -> CMSampleBuffer? {
        let len = avcc.count
        var blockBuffer: CMBlockBuffer?
        let allocStatus = CMBlockBufferCreateWithMemoryBlock(
            allocator: kCFAllocatorDefault,
            memoryBlock: nil,
            blockLength: len,
            blockAllocator: kCFAllocatorDefault,
            customBlockSource: nil,
            offsetToData: 0,
            dataLength: len,
            flags: 0,
            blockBufferOut: &blockBuffer
        )
        guard allocStatus == kCMBlockBufferNoErr, let block = blockBuffer else { return nil }

        let copyStatus = avcc.withUnsafeBytes { raw in
            CMBlockBufferReplaceDataBytes(
                with: raw.baseAddress!,
                blockBuffer: block,
                offsetIntoDestination: 0,
                dataLength: len
            )
        }
        guard copyStatus == kCMBlockBufferNoErr else { return nil }

        var sampleBuffer: CMSampleBuffer?
        var sampleSize = len
        let createStatus = CMSampleBufferCreateReady(
            allocator: kCFAllocatorDefault,
            dataBuffer: block,
            formatDescription: formatDescription,
            sampleCount: 1,
            sampleTimingEntryCount: 0,
            sampleTimingArray: nil,
            sampleSizeEntryCount: 1,
            sampleSizeArray: &sampleSize,
            sampleBufferOut: &sampleBuffer
        )
        guard createStatus == noErr, let sb = sampleBuffer else { return nil }
        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: true) as? [NSMutableDictionary],
           let dict = attachments.first {
            dict[kCMSampleAttachmentKey_DisplayImmediately] = kCFBooleanTrue
        }
        return sb
    }
}

public final class DisplayLayerContainerView: UIView {
    public override class var layerClass: AnyClass { AVSampleBufferDisplayLayer.self }
    public var sampleDisplayLayer: AVSampleBufferDisplayLayer { layer as! AVSampleBufferDisplayLayer }

    public override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        sampleDisplayLayer.videoGravity = .resizeAspect
        sampleDisplayLayer.backgroundColor = UIColor.black.cgColor
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

public struct H264DisplayLayerView: UIViewRepresentable {
    public let renderer: H264VideoRenderer

    public init(renderer: H264VideoRenderer) {
        self.renderer = renderer
    }

    public func makeUIView(context: Context) -> DisplayLayerContainerView {
        let view = DisplayLayerContainerView()
        renderer.attach(layer: view.sampleDisplayLayer)
        return view
    }

    public func updateUIView(_ uiView: DisplayLayerContainerView, context: Context) {}

    public static func dismantleUIView(_ uiView: DisplayLayerContainerView, coordinator: ()) {
        // Detach handled by transport stop so view layout updates never flush active frames.
    }
}

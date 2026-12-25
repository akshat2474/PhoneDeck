import AppKit
import CoreGraphics
import CoreImage
import CoreMedia
import CoreVideo
import Foundation
import ScreenCaptureKit
import VideoToolbox

/// Binary WebSocket frame header (8 bytes):
/// 'P' 'D' frameType(1=JPEG, 2=H264 Annex-B) flags(bit0=keyframe) width(UInt16 BE) height(UInt16 BE) + payload.
public enum BinaryFrameCodec {
    public static let magic0: UInt8 = 0x50 // 'P'
    public static let magic1: UInt8 = 0x44 // 'D'
    public static let frameTypeJpeg: UInt8 = 0x01
    public static let frameTypeH264: UInt8 = 0x02
    public static let flagKeyframe: UInt8 = 0x01

    public static func encodeJpegFrame(width: Int, height: Int, jpegData: Data) -> Data {
        encodePacket(frameType: frameTypeJpeg, flags: flagKeyframe, width: width, height: height, payload: jpegData)
    }

    public static func encodeH264Frame(width: Int, height: Int, isKeyframe: Bool, annexBData: Data) -> Data {
        encodePacket(
            frameType: frameTypeH264,
            flags: isKeyframe ? flagKeyframe : 0x00,
            width: width,
            height: height,
            payload: annexBData
        )
    }

    public static func isH264Packet(_ data: Data) -> Bool {
        data.count > 8 && data[0] == magic0 && data[1] == magic1 && data[2] == frameTypeH264
    }

    public static func isKeyframePacket(_ data: Data) -> Bool {
        data.count > 8 && (data[3] & flagKeyframe) != 0
    }

    static func writeHeader(
        into packet: inout Data,
        frameType: UInt8,
        flags: UInt8,
        width: Int,
        height: Int
    ) {
        packet[0] = magic0
        packet[1] = magic1
        packet[2] = frameType
        packet[3] = flags
        let w = UInt16(clamping: width)
        let h = UInt16(clamping: height)
        packet[4] = UInt8(w >> 8)
        packet[5] = UInt8(w & 0xFF)
        packet[6] = UInt8(h >> 8)
        packet[7] = UInt8(h & 0xFF)
    }

    private static func encodePacket(
        frameType: UInt8,
        flags: UInt8,
        width: Int,
        height: Int,
        payload: Data
    ) -> Data {
        var packet = Data(capacity: 8 + payload.count)
        packet.append(magic0)
        packet.append(magic1)
        packet.append(frameType)
        packet.append(flags)
        let w = UInt16(clamping: width)
        let h = UInt16(clamping: height)
        packet.append(UInt8(w >> 8))
        packet.append(UInt8(w & 0xFF))
        packet.append(UInt8(h >> 8))
        packet.append(UInt8(h & 0xFF))
        packet.append(payload)
        return packet
    }
}

/// Builds a PhoneDeck H.264 WebSocket packet in one pre-sized `Data`:
/// 8-byte `BinaryFrameCodec` header + Annex-B payload (optional SPS/PPS + start-code NALs).
enum H264FramedPacketBuilder {
    private static let startCode: [UInt8] = [0x00, 0x00, 0x00, 0x01]
    private static let startCodeCount = 4

    static func makePacket(from sampleBuffer: CMSampleBuffer, width: Int, height: Int) -> Data? {
        guard let blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) else { return nil }
        let isKeyframe = isSampleKeyframe(sampleBuffer)
        let formatDesc = isKeyframe ? CMSampleBufferGetFormatDescription(sampleBuffer) : nil
        let sps = formatDesc.flatMap { parameterSetBytes($0, index: 0) }
        let pps = formatDesc.flatMap { parameterSetBytes($0, index: 1) }
        return withContiguousAVCC(blockBuffer) { avcc in
            framedPacket(
                avcc: avcc,
                sps: sps,
                pps: pps,
                width: width,
                height: height,
                isKeyframe: isKeyframe
            )
        }
    }

    static func makePacket(
        avcc: Data,
        sps: Data?,
        pps: Data?,
        width: Int,
        height: Int,
        isKeyframe: Bool
    ) -> Data? {
        func withOptionalBytes(_ data: Data?, _ body: (UnsafeRawBufferPointer?) -> Data?) -> Data? {
            guard let data, !data.isEmpty else { return body(nil) }
            return data.withUnsafeBytes { body($0) }
        }
        return avcc.withUnsafeBytes { avccBytes in
            withOptionalBytes(isKeyframe ? sps : nil) { spsBytes in
                withOptionalBytes(isKeyframe ? pps : nil) { ppsBytes in
                    framedPacket(
                        avcc: avccBytes,
                        sps: spsBytes,
                        pps: ppsBytes,
                        width: width,
                        height: height,
                        isKeyframe: isKeyframe
                    )
                }
            }
        }
    }

    static func makePacket(
        blockBuffer: CMBlockBuffer,
        sps: Data?,
        pps: Data?,
        width: Int,
        height: Int,
        isKeyframe: Bool
    ) -> Data? {
        withContiguousAVCC(blockBuffer) { avcc in
            func withOptionalBytes(_ data: Data?, _ body: (UnsafeRawBufferPointer?) -> Data?) -> Data? {
                guard let data, !data.isEmpty else { return body(nil) }
                return data.withUnsafeBytes { body($0) }
            }
            return withOptionalBytes(isKeyframe ? sps : nil) { spsBytes in
                withOptionalBytes(isKeyframe ? pps : nil) { ppsBytes in
                    framedPacket(
                        avcc: avcc,
                        sps: spsBytes,
                        pps: ppsBytes,
                        width: width,
                        height: height,
                        isKeyframe: isKeyframe
                    )
                }
            }
        }
    }

    static func isSampleKeyframe(_ sampleBuffer: CMSampleBuffer) -> Bool {
        guard let attachments = CMSampleBufferGetSampleAttachmentsArray(sampleBuffer, createIfNecessary: false) as? [[CFString: Any]],
              let first = attachments.first else {
            return true
        }
        let notSync = (first[kCMSampleAttachmentKey_NotSync] as? Bool) ?? false
        return !notSync
    }

    private static func framedPacket(
        avcc: UnsafeRawBufferPointer,
        sps: UnsafeRawBufferPointer?,
        pps: UnsafeRawBufferPointer?,
        width: Int,
        height: Int,
        isKeyframe: Bool
    ) -> Data? {
        guard avcc.count > 4, avcc.baseAddress != nil else { return nil }

        var annexBSize = 0
        if isKeyframe {
            if let sps, sps.count > 0 { annexBSize += startCodeCount + sps.count }
            if let pps, pps.count > 0 { annexBSize += startCodeCount + pps.count }
        }
        annexBSize += annexBPayloadSize(avcc)
        guard annexBSize > 0 else { return nil }

        var packet = Data(count: 8 + annexBSize)
        packet.withUnsafeMutableBytes { dest in
            guard let destBase = dest.baseAddress else { return }
            var offset = 8
            if isKeyframe {
                if let sps, sps.count > 0, let spsBase = sps.baseAddress {
                    writeStartCode(destBase, at: offset)
                    offset += startCodeCount
                    destBase.advanced(by: offset).copyMemory(from: spsBase, byteCount: sps.count)
                    offset += sps.count
                }
                if let pps, pps.count > 0, let ppsBase = pps.baseAddress {
                    writeStartCode(destBase, at: offset)
                    offset += startCodeCount
                    destBase.advanced(by: offset).copyMemory(from: ppsBase, byteCount: pps.count)
                    offset += pps.count
                }
            }
            writeAnnexBNALs(from: avcc, into: destBase, at: &offset)
        }
        BinaryFrameCodec.writeHeader(
            into: &packet,
            frameType: BinaryFrameCodec.frameTypeH264,
            flags: isKeyframe ? BinaryFrameCodec.flagKeyframe : 0x00,
            width: width,
            height: height
        )
        return packet
    }

    private static func annexBPayloadSize(_ avcc: UnsafeRawBufferPointer) -> Int {
        var size = 0
        var offset = 0
        let totalLength = avcc.count
        while offset + 4 <= totalLength {
            let nalLength = readBE32(avcc, offset)
            offset += 4
            guard nalLength > 0, offset + nalLength <= totalLength else { break }
            size += startCodeCount + nalLength
            offset += nalLength
        }
        return size
    }

    private static func writeAnnexBNALs(
        from avcc: UnsafeRawBufferPointer,
        into dest: UnsafeMutableRawPointer,
        at offset: inout Int
    ) {
        guard let srcBase = avcc.baseAddress else { return }
        var srcOffset = 0
        let totalLength = avcc.count
        while srcOffset + 4 <= totalLength {
            let nalLength = readBE32(avcc, srcOffset)
            srcOffset += 4
            guard nalLength > 0, srcOffset + nalLength <= totalLength else { break }
            writeStartCode(dest, at: offset)
            offset += startCodeCount
            dest.advanced(by: offset).copyMemory(from: srcBase.advanced(by: srcOffset), byteCount: nalLength)
            offset += nalLength
            srcOffset += nalLength
        }
    }

    private static func readBE32(_ bytes: UnsafeRawBufferPointer, _ offset: Int) -> Int {
        (Int(bytes[offset]) << 24)
            | (Int(bytes[offset + 1]) << 16)
            | (Int(bytes[offset + 2]) << 8)
            | Int(bytes[offset + 3])
    }

    private static func writeStartCode(_ dest: UnsafeMutableRawPointer, at offset: Int) {
        dest.storeBytes(of: startCode[0], toByteOffset: offset, as: UInt8.self)
        dest.storeBytes(of: startCode[1], toByteOffset: offset + 1, as: UInt8.self)
        dest.storeBytes(of: startCode[2], toByteOffset: offset + 2, as: UInt8.self)
        dest.storeBytes(of: startCode[3], toByteOffset: offset + 3, as: UInt8.self)
    }

    private static func parameterSetBytes(_ formatDesc: CMFormatDescription, index: Int) -> UnsafeRawBufferPointer? {
        var ptr: UnsafePointer<UInt8>?
        var size: Int = 0
        let status = CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
            formatDesc,
            parameterSetIndex: index,
            parameterSetPointerOut: &ptr,
            parameterSetSizeOut: &size,
            parameterSetCountOut: nil,
            nalUnitHeaderLengthOut: nil
        )
        guard status == noErr, let ptr, size > 0 else { return nil }
        return UnsafeRawBufferPointer(start: ptr, count: size)
    }

    /// Uses the contiguous prefix reported by `CMBlockBufferGetDataPointer`.
    /// Non-contiguous buffers are copied once into a temporary contiguous `Data`.
    private static func withContiguousAVCC<T>(
        _ blockBuffer: CMBlockBuffer,
        _ body: (UnsafeRawBufferPointer) -> T?
    ) -> T? {
        let totalLength = CMBlockBufferGetDataLength(blockBuffer)
        guard totalLength > 4 else { return nil }

        var lengthAtOffset = 0
        var dataPointer: UnsafeMutablePointer<Int8>?
        let status = CMBlockBufferGetDataPointer(
            blockBuffer,
            atOffset: 0,
            lengthAtOffsetOut: &lengthAtOffset,
            totalLengthOut: nil,
            dataPointerOut: &dataPointer
        )
        if status == kCMBlockBufferNoErr, let dataPointer, lengthAtOffset >= totalLength {
            return body(UnsafeRawBufferPointer(start: dataPointer, count: totalLength))
        }

        var contiguous = Data(count: totalLength)
        let copyStatus: OSStatus = contiguous.withUnsafeMutableBytes { dest in
            guard dest.count >= totalLength, let base = dest.baseAddress else {
                return OSStatus(kCMBlockBufferBadPointerParameterErr)
            }
            return CMBlockBufferCopyDataBytes(
                blockBuffer,
                atOffset: 0,
                dataLength: totalLength,
                destination: base
            )
        }
        guard copyStatus == kCMBlockBufferNoErr else { return nil }
        return contiguous.withUnsafeBytes { body($0) }
    }
}

/// AIMD (Additive Increase / Multiplicative Decrease) adaptive bitrate controller for live H.264 streaming.
/// Steps bitrate down immediately on socket backpressure / drops and recovers smoothly when the link clears.
public struct AdaptiveBitrateController: Sendable, Equatable {
    public static let defaultTiers: [Int] = [3_000_000, 6_000_000, 12_000_000, 24_000_000, 36_000_000, 48_000_000]

    public let maxBitrate: Int
    public let minBitrate: Int
    public private(set) var currentBitrate: Int
    private var cleanWindows: Int = 0
    private var lastAdjustmentNs: UInt64 = 0

    public init(fps: Int) {
        let ceiling = fps >= 90 ? 48_000_000 : (fps >= 50 ? 36_000_000 : 12_000_000)
        self.maxBitrate = ceiling
        self.minBitrate = 2_500_000
        self.currentBitrate = ceiling
    }

    /// Evaluates one congestion observation; returns the new bitrate only when a step change is warranted.
    public mutating func observe(dropped: Bool, inFlight: Int, maxInFlight: Int, nowNs: UInt64) -> Int? {
        let congested = dropped || inFlight >= max(3, maxInFlight - 2)
        if congested {
            cleanWindows = 0
            // Cooldown 450ms between step-downs so burst drops don't collapse straight to minimum in 1 frame.
            if lastAdjustmentNs > 0 && nowNs > lastAdjustmentNs && (nowNs - lastAdjustmentNs) < 450_000_000 {
                return nil
            }
            let next = max(minBitrate, Int(Double(currentBitrate) * 0.62))
            guard next < currentBitrate else { return nil }
            currentBitrate = next
            lastAdjustmentNs = nowNs
            return next
        }

        // Healthy link: require 4 clean ticks (~2s) before stepping up toward ceiling.
        if inFlight <= 2 && currentBitrate < maxBitrate {
            if lastAdjustmentNs > 0 && nowNs > lastAdjustmentNs && (nowNs - lastAdjustmentNs) < 500_000_000 {
                return nil
            }
            cleanWindows += 1
            if cleanWindows >= 4 {
                cleanWindows = 0
                let step = max(2_000_000, Int(Double(currentBitrate) * 0.25))
                let next = min(maxBitrate, currentBitrate + step)
                guard next > currentBitrate else { return nil }
                currentBitrate = next
                lastAdjustmentNs = nowNs
                return next
            }
        }
        return nil
    }
}

private final class H264VideoEncoder: @unchecked Sendable {
    private let width: Int
    private let height: Int
    private let onEncodedFrame: @Sendable (Data) -> Void
    private var session: VTCompressionSession?
    private let lock = NSLock()
    private var forceNextKeyframe = true
    private var frameIndex: Int64 = 0
    private let fps: Int
    private var abr: AdaptiveBitrateController

    init?(width: Int, height: Int, fps: Int, onEncodedFrame: @escaping @Sendable (Data) -> Void) {
        self.width = width
        self.height = height
        self.fps = fps
        self.abr = AdaptiveBitrateController(fps: fps)
        self.onEncodedFrame = onEncodedFrame

        let callback: VTCompressionOutputCallback = { refcon, _, status, _, sampleBuffer in
            guard status == noErr, let sampleBuffer, let refcon else { return }
            let encoder = Unmanaged<H264VideoEncoder>.fromOpaque(refcon).takeUnretainedValue()
            encoder.handleEncodedSample(sampleBuffer)
        }

        var sessionOpt: VTCompressionSession?
        let status = VTCompressionSessionCreate(
            allocator: kCFAllocatorDefault,
            width: Int32(width),
            height: Int32(height),
            codecType: kCMVideoCodecType_H264,
            encoderSpecification: nil,
            imageBufferAttributes: nil,
            compressedDataAllocator: nil,
            outputCallback: callback,
            refcon: Unmanaged.passUnretained(self).toOpaque(),
            compressionSessionOut: &sessionOpt
        )
        guard status == noErr, let created = sessionOpt else { return nil }

        let bitrate = self.abr.currentBitrate
        let peakBytesPerSec = Int(Double(bitrate) * 2.0 / 8.0)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_RealTime, value: kCFBooleanTrue)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_ProfileLevel, value: kVTProfileLevel_H264_High_AutoLevel)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_AllowFrameReordering, value: kCFBooleanFalse)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_MaxFrameDelayCount, value: 0 as CFNumber)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_PrioritizeEncodingSpeedOverQuality, value: kCFBooleanTrue)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_ExpectedFrameRate, value: fps as CFNumber)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_AverageBitRate, value: bitrate as CFNumber)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_DataRateLimits, value: [peakBytesPerSec, 1] as CFArray)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_MaxKeyFrameInterval, value: max(120, fps * 5) as CFNumber)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration, value: 5.0 as CFNumber)
        VTCompressionSessionPrepareToEncodeFrames(created)
        self.session = created
    }

    func observeCongestion(dropped: Bool, inFlight: Int, maxInFlight: Int) {
        let nowNs = DispatchTime.now().uptimeNanoseconds
        lock.lock()
        guard let session else {
            lock.unlock()
            return
        }
        let nextBitrate = abr.observe(dropped: dropped, inFlight: inFlight, maxInFlight: maxInFlight, nowNs: nowNs)
        if let nextBitrate {
            let peakBytesPerSec = Int(Double(nextBitrate) * 1.8 / 8.0)
            VTSessionSetProperty(session, key: kVTCompressionPropertyKey_AverageBitRate, value: nextBitrate as CFNumber)
            VTSessionSetProperty(session, key: kVTCompressionPropertyKey_DataRateLimits, value: [peakBytesPerSec, 1] as CFArray)
            if dropped {
                forceNextKeyframe = true
            }
        }
        lock.unlock()
    }

    func requestKeyframe() {
        lock.lock()
        forceNextKeyframe = true
        lock.unlock()
    }

    func encode(pixelBuffer: CVPixelBuffer, pts: CMTime) {
        lock.lock()
        guard let session else {
            lock.unlock()
            return
        }
        let shouldForceKey = forceNextKeyframe
        forceNextKeyframe = false
        let currentIdx = frameIndex
        frameIndex += 1
        lock.unlock()

        let effectivePts = pts.isValid ? pts : CMTime(value: currentIdx, timescale: CMTimeScale(max(1, fps)))
        let props: CFDictionary? = shouldForceKey
            ? [kVTEncodeFrameOptionKey_ForceKeyFrame: kCFBooleanTrue] as CFDictionary
            : nil

        VTCompressionSessionEncodeFrame(
            session,
            imageBuffer: pixelBuffer,
            presentationTimeStamp: effectivePts,
            duration: .invalid,
            frameProperties: props,
            sourceFrameRefcon: nil,
            infoFlagsOut: nil
        )
    }

    func invalidate() {
        lock.lock()
        let active = session
        session = nil
        lock.unlock()
        if let active {
            VTCompressionSessionCompleteFrames(active, untilPresentationTimeStamp: .invalid)
            VTCompressionSessionInvalidate(active)
        }
    }

    private func handleEncodedSample(_ sampleBuffer: CMSampleBuffer) {
        guard let packet = H264FramedPacketBuilder.makePacket(
            from: sampleBuffer,
            width: width,
            height: height
        ) else {
            return
        }
        onEncodedFrame(packet)
    }
}

private final class StreamOutputRelay: NSObject, SCStreamOutput, @unchecked Sendable {
    private let ciContext = CIContext(options: [.useSoftwareRenderer: false])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private let quality: CGFloat
    private let lock = NSLock()
    private var h264Encoder: H264VideoEncoder?
    private var isEncodingJpeg = false
    private let onEncodedFrame: @Sendable (Data) -> Void

    init(
        quality: Double,
        h264Encoder: H264VideoEncoder?,
        onEncodedFrame: @escaping @Sendable (Data) -> Void
    ) {
        self.quality = CGFloat(min(0.92, max(0.30, quality)))
        self.h264Encoder = h264Encoder
        self.onEncodedFrame = onEncodedFrame
    }

    func requestKeyframe() {
        lock.lock()
        let enc = h264Encoder
        lock.unlock()
        enc?.requestKeyframe()
    }

    func observeCongestion(dropped: Bool, inFlight: Int, maxInFlight: Int) {
        lock.lock()
        let enc = h264Encoder
        lock.unlock()
        enc?.observeCongestion(dropped: dropped, inFlight: inFlight, maxInFlight: maxInFlight)
    }

    func replaceEncoder(_ newEncoder: H264VideoEncoder?) {
        lock.lock()
        let old = h264Encoder
        h264Encoder = newEncoder
        lock.unlock()
        old?.invalidate()
    }

    func stopEncoder() {
        replaceEncoder(nil)
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .screen,
              CMSampleBufferIsValid(sampleBuffer),
              let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        lock.lock()
        let encoder = h264Encoder
        lock.unlock()

        if let encoder {
            let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
            encoder.encode(pixelBuffer: pixelBuffer, pts: pts)
            return
        }

        encodeJpeg(pixelBuffer: pixelBuffer)
    }

    private func encodeJpeg(pixelBuffer: CVPixelBuffer) {
        guard tryBeginJpegEncoding() else { return }
        defer { endJpegEncoding() }

        let width = CVPixelBufferGetWidth(pixelBuffer)
        let height = CVPixelBufferGetHeight(pixelBuffer)
        let ciImage = CIImage(cvPixelBuffer: pixelBuffer)
        let options: [CIImageRepresentationOption: Any] = [
            kCGImageDestinationLossyCompressionQuality as CIImageRepresentationOption: quality
        ]
        guard let jpeg = ciContext.jpegRepresentation(of: ciImage, colorSpace: colorSpace, options: options) else {
            return
        }
        let packet = BinaryFrameCodec.encodeJpegFrame(width: width, height: height, jpegData: jpeg)
        onEncodedFrame(packet)
    }

    private func tryBeginJpegEncoding() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if isEncodingJpeg { return false }
        isEncodingJpeg = true
        return true
    }

    private func endJpegEncoding() {
        lock.lock()
        isEncodingJpeg = false
        lock.unlock()
    }
}

/// Hardware-accelerated macOS screen capture streamer (60/120fps VideoToolbox H.264 with Metal JPEG fallback).
public actor ScreenStreamer {
    private var stream: SCStream?
    private var outputRelay: StreamOutputRelay?
    private let captureQueue = DispatchQueue(label: "com.phonedeck.screen.capture", qos: .userInteractive)
    private var activeState: (
        width: Int,
        height: Int,
        fps: Int,
        displayIndex: Int,
        displayCount: Int,
        windowId: UInt32?,
        windowTitle: String?,
        codec: String
    ) = (0, 0, 0, 0, 0, nil, nil, "h264")

    public init() {}

    public func requestKeyframe() {
        outputRelay?.requestKeyframe()
    }

    public func listShareableWindows() async -> [MacWindowItem] {
        guard let shareable = try? await SCShareableContent.excludingDesktopWindows(true, onScreenWindowsOnly: true) else {
            return []
        }
        let frontBundle = await MainActor.run {
            NSWorkspace.shared.frontmostApplication?.bundleIdentifier ?? ""
        }
        let ownBundle = Bundle.main.bundleIdentifier ?? "com.phonedeck.daemon"
        let visibleWindows = shareable.windows.filter { win in
            win.isOnScreen &&
            win.windowLayer == 0 &&
            win.frame.width >= 200 &&
            win.frame.height >= 150 &&
            win.owningApplication?.bundleIdentifier != ownBundle
        }
        let uniqueBundleIds = Set(visibleWindows.compactMap { $0.owningApplication?.bundleIdentifier })
        let iconByBundle: [String: String] = await MainActor.run {
            var map: [String: String] = [:]
            for bid in uniqueBundleIds {
                if let icon = AppLauncherBridge.iconBase64(forBundleId: bid) {
                    map[bid] = icon
                }
            }
            return map
        }

        let mapped: [MacWindowItem] = visibleWindows.compactMap { win in
            guard let owner = win.owningApplication else { return nil }
            let appName = owner.applicationName.isEmpty ? owner.bundleIdentifier : owner.applicationName
            let title = (win.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return MacWindowItem(
                windowId: win.windowID,
                appName: appName,
                bundleId: owner.bundleIdentifier,
                title: title.isEmpty ? appName : title,
                width: Int(win.frame.width.rounded()),
                height: Int(win.frame.height.rounded()),
                isFrontmost: owner.bundleIdentifier == frontBundle,
                iconBase64: iconByBundle[owner.bundleIdentifier]
            )
        }

        return mapped.sorted { lhs, rhs in
            if lhs.isFrontmost != rhs.isFrontmost { return lhs.isFrontmost }
            return lhs.appName.localizedCaseInsensitiveCompare(rhs.appName) == .orderedAscending
        }
    }

    public func start(
        config: ScreenStreamStartPayload,
        onFrame: @escaping @Sendable (Data) -> Void
    ) async -> ScreenStreamStatusPayload {
        do {
            let shareable = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true)
            let displays = shareable.displays
            guard !displays.isEmpty else {
                await stop()
                return ScreenStreamStatusPayload(streaming: false, width: 0, height: 0, fps: 0, error: "No Mac display found")
            }

            let targetWidth = max(640, min(2048, config.maxWidth)) & ~1
            let targetFps = max(5, min(120, config.fps))
            let wantH264 = (config.codec?.lowercased() ?? "h264") == "h264"

            let filter: SCContentFilter
            let sourceWidth: Double
            let sourceHeight: Double
            let safeDisplayIdx: Int
            let activeWindowId: UInt32?
            let activeWindowTitle: String?

            if let reqWinId = config.windowId,
               let targetWin = shareable.windows.first(where: { $0.windowID == reqWinId }) {
                let ownerBundle = targetWin.owningApplication?.bundleIdentifier
                let ownerPid = targetWin.owningApplication?.processID
                await MainActor.run {
                    AppLauncherBridge.activateApp(bundleId: ownerBundle, processId: ownerPid)
                }
                filter = SCContentFilter(desktopIndependentWindow: targetWin)
                sourceWidth = max(200.0, Double(targetWin.frame.width))
                sourceHeight = max(150.0, Double(targetWin.frame.height))
                safeDisplayIdx = 0
                activeWindowId = targetWin.windowID
                let title = (targetWin.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                activeWindowTitle = title.isEmpty ? (targetWin.owningApplication?.applicationName ?? "Window") : title
                RemoteInputInjector.setActiveWindow(id: targetWin.windowID, fallbackFrame: targetWin.frame)
            } else {
                let requestedIdx = config.displayIndex ?? 0
                safeDisplayIdx = max(0, min(displays.count - 1, requestedIdx))
                let display = displays[safeDisplayIdx]
                filter = SCContentFilter(display: display, excludingWindows: [])
                sourceWidth = Double(max(1, display.width))
                sourceHeight = Double(max(1, display.height))
                activeWindowId = nil
                activeWindowTitle = nil
                RemoteInputInjector.setActiveDisplay(display.displayID)
            }

            let aspect = sourceHeight / sourceWidth
            let targetHeight = max(360, Int((Double(targetWidth) * aspect).rounded()) & ~1)

            let streamConfig = SCStreamConfiguration()
            streamConfig.width = targetWidth
            streamConfig.height = targetHeight
            // Give a small VSync phase-jitter margin (e.g. 1/144s for 120Hz displays) so ProMotion frames
            // arriving 0.05ms early (< 8.333ms) aren't falsely skipped by SCStream's interval gate.
            let captureTimescale = targetFps >= 120 ? 144 : (targetFps >= 60 ? 64 : targetFps)
            streamConfig.minimumFrameInterval = CMTime(value: 1, timescale: CMTimeScale(captureTimescale))
            streamConfig.queueDepth = 6
            streamConfig.showsCursor = true
            streamConfig.pixelFormat = wantH264
                ? kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
                : kCVPixelFormatType_32BGRA

            // Fast in-place hot-swap on an already-running SCStream (avoids stopCapture/startCapture teardown!).
            if let existingStream = stream, let existingRelay = outputRelay,
               wantH264, activeState.codec == "h264" {
                let needsNewEncoder = activeState.width != targetWidth
                    || activeState.height != targetHeight
                    || activeState.fps != targetFps
                if needsNewEncoder {
                    let freshEncoder = H264VideoEncoder(width: targetWidth, height: targetHeight, fps: targetFps, onEncodedFrame: onFrame)
                    existingRelay.replaceEncoder(freshEncoder)
                    try await existingStream.updateConfiguration(streamConfig)
                }
                try await existingStream.updateContentFilter(filter)
                existingRelay.requestKeyframe()

                self.activeState = (targetWidth, targetHeight, targetFps, safeDisplayIdx, displays.count, activeWindowId, activeWindowTitle, "h264")
                return ScreenStreamStatusPayload(
                    streaming: true,
                    width: targetWidth,
                    height: targetHeight,
                    fps: targetFps,
                    displayIndex: safeDisplayIdx,
                    displayCount: displays.count,
                    windowId: activeWindowId,
                    windowTitle: activeWindowTitle,
                    codec: "h264"
                )
            }

            await stop()

            let encoder = wantH264
                ? H264VideoEncoder(width: targetWidth, height: targetHeight, fps: targetFps, onEncodedFrame: onFrame)
                : nil
            let effectiveCodec = encoder != nil ? "h264" : "jpeg"
            streamConfig.pixelFormat = encoder != nil
                ? kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
                : kCVPixelFormatType_32BGRA

            let relay = StreamOutputRelay(quality: config.quality, h264Encoder: encoder, onEncodedFrame: onFrame)
            let scStream = SCStream(filter: filter, configuration: streamConfig, delegate: nil)
            try scStream.addStreamOutput(relay, type: .screen, sampleHandlerQueue: captureQueue)
            try await scStream.startCapture()

            self.stream = scStream
            self.outputRelay = relay
            self.activeState = (targetWidth, targetHeight, targetFps, safeDisplayIdx, displays.count, activeWindowId, activeWindowTitle, effectiveCodec)
            return ScreenStreamStatusPayload(
                streaming: true,
                width: targetWidth,
                height: targetHeight,
                fps: targetFps,
                displayIndex: safeDisplayIdx,
                displayCount: displays.count,
                windowId: activeWindowId,
                windowTitle: activeWindowTitle,
                codec: effectiveCodec
            )
        } catch {
            await stop()
            RemoteInputInjector.setActiveDisplay(CGMainDisplayID())
            CGRequestScreenCaptureAccess()
            return ScreenStreamStatusPayload(
                streaming: false,
                width: 0,
                height: 0,
                fps: 0,
                error: "Screen Recording needed: in Mac System Settings, enable PhoneDeck, then click Restart in PhoneDeck Menu Bar."
            )
        }
    }

    public func stop() async {
        if let active = stream {
            try? await active.stopCapture()
        }
        outputRelay?.stopEncoder()
        stream = nil
        outputRelay = nil
        activeState = (0, 0, 0, 0, 0, nil, nil, "h264")
        RemoteInputInjector.setActiveDisplay(CGMainDisplayID())
    }

    public func reportCongestion(dropped: Bool, inFlight: Int, maxInFlight: Int) {
        outputRelay?.observeCongestion(dropped: dropped, inFlight: inFlight, maxInFlight: maxInFlight)
    }

    public func status() -> ScreenStreamStatusPayload {
        ScreenStreamStatusPayload(
            streaming: stream != nil,
            width: activeState.width,
            height: activeState.height,
            fps: activeState.fps,
            displayIndex: stream != nil ? activeState.displayIndex : nil,
            displayCount: stream != nil ? activeState.displayCount : nil,
            windowId: stream != nil ? activeState.windowId : nil,
            windowTitle: stream != nil ? activeState.windowTitle : nil,
            codec: stream != nil ? activeState.codec : nil
        )
    }

    /// Captures a crisp JPEG preview of the Mac's real desktop wallpaper (clean, no messy open-window clutter),
    /// falling back to a desktop-layer ScreenCaptureKit snapshot if the wallpaper is dynamic/unavailable.
    public func captureHostThumbnail(hostName: String, maxWidth: Int = 800) async -> HostThumbnailPayload? {
        if let wallpaperPayload = await MainActor.run(body: {
            Self.loadDesktopWallpaperThumbnail(hostName: hostName, maxWidth: maxWidth)
        }) {
            return wallpaperPayload
        }

        guard let content = try? await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true),
              let display = content.displays.first else {
            return nil
        }

        let aspect = Double(display.height) / max(1.0, Double(display.width))
        let targetW = max(320, min(maxWidth, display.width))
        let targetH = max(200, Int((Double(targetW) * aspect).rounded()))

        let cfg = SCStreamConfiguration()
        cfg.width = targetW
        cfg.height = targetH
        cfg.showsCursor = false
        cfg.scalesToFit = true
        cfg.colorSpaceName = CGColorSpace.sRGB

        // Exclude normal app windows (layer >= 0) so we capture the clean desktop wallpaper layer.
        let appWindows = content.windows.filter { $0.windowLayer >= 0 }
        let filter = SCContentFilter(display: display, excludingWindows: appWindows)
        guard let cgImage = try? await SCScreenshotManager.captureImage(contentFilter: filter, configuration: cfg) else {
            return nil
        }

        let rep = NSBitmapImageRep(cgImage: cgImage)
        guard let jpeg = rep.representation(using: .jpeg, properties: [.compressionFactor: 0.80]) else {
            return nil
        }
        return HostThumbnailPayload(
            hostName: hostName,
            jpegBase64: jpeg.base64EncodedString(),
            width: targetW,
            height: targetH,
            capturedAtMs: Int64(Date().timeIntervalSince1970 * 1000)
        )
    }

    @MainActor
    private static func loadDesktopWallpaperThumbnail(hostName: String, maxWidth: Int) -> HostThumbnailPayload? {
        guard let screen = NSScreen.main ?? NSScreen.screens.first,
              let url = NSWorkspace.shared.desktopImageURL(for: screen),
              let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let cgImage = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            return nil
        }

        let srcW = cgImage.width
        let srcH = cgImage.height
        guard srcW > 0, srcH > 0 else { return nil }

        // Render into a crisp 16:10 center-cropped preview matching MacBook display proportions.
        let targetW = max(480, min(maxWidth, srcW))
        let targetH = Int((Double(targetW) * 0.625).rounded())
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB)!
        guard let ctx = CGContext(
            data: nil,
            width: targetW,
            height: targetH,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return nil
        }
        ctx.interpolationQuality = .high

        let scale = max(Double(targetW) / Double(srcW), Double(targetH) / Double(srcH))
        let drawW = Double(srcW) * scale
        let drawH = Double(srcH) * scale
        let drawX = (Double(targetW) - drawW) / 2.0
        let drawY = (Double(targetH) - drawH) / 2.0
        ctx.draw(cgImage, in: CGRect(x: drawX, y: drawY, width: drawW, height: drawH))

        guard let outImg = ctx.makeImage() else { return nil }
        let rep = NSBitmapImageRep(cgImage: outImg)
        guard let jpeg = rep.representation(using: .jpeg, properties: [.compressionFactor: 0.82]) else {
            return nil
        }
        return HostThumbnailPayload(
            hostName: hostName,
            jpegBase64: jpeg.base64EncodedString(),
            width: targetW,
            height: targetH,
            capturedAtMs: Int64(Date().timeIntervalSince1970 * 1000)
        )
    }
}

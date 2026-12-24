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

private final class H264VideoEncoder: @unchecked Sendable {
    private let width: Int
    private let height: Int
    private let onEncodedFrame: @Sendable (Data) -> Void
    private var session: VTCompressionSession?
    private let lock = NSLock()
    private var forceNextKeyframe = true
    private var frameIndex: Int64 = 0
    private let fps: Int

    init?(width: Int, height: Int, fps: Int, onEncodedFrame: @escaping @Sendable (Data) -> Void) {
        self.width = width
        self.height = height
        self.fps = fps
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

        let bitrate = fps >= 90 ? 22_000_000 : (fps >= 50 ? 14_000_000 : 8_000_000)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_RealTime, value: kCFBooleanTrue)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_ProfileLevel, value: kVTProfileLevel_H264_Main_AutoLevel)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_AllowFrameReordering, value: kCFBooleanFalse)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_ExpectedFrameRate, value: fps as CFNumber)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_AverageBitRate, value: bitrate as CFNumber)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_MaxKeyFrameInterval, value: (fps * 2) as CFNumber)
        VTSessionSetProperty(created, key: kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration, value: 2.0 as CFNumber)
        VTCompressionSessionPrepareToEncodeFrames(created)
        self.session = created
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
        let isKeyframe = Self.isSampleKeyframe(sampleBuffer)
        guard let annexB = Self.extractAnnexBPayload(from: sampleBuffer, includeParameterSets: isKeyframe) else {
            return
        }
        let packet = BinaryFrameCodec.encodeH264Frame(
            width: width,
            height: height,
            isKeyframe: isKeyframe,
            annexBData: annexB
        )
        onEncodedFrame(packet)
    }

    private static func isSampleKeyframe(_ sampleBuffer: CMSampleBuffer) -> Bool {
        guard let attachments = CMSampleBufferGetSampleAttachmentsArray(sampleBuffer, createIfNecessary: false) as? [[CFString: Any]],
              let first = attachments.first else {
            return true
        }
        let notSync = (first[kCMSampleAttachmentKey_NotSync] as? Bool) ?? false
        return !notSync
    }

    private static func extractAnnexBPayload(from sampleBuffer: CMSampleBuffer, includeParameterSets: Bool) -> Data? {
        guard let blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) else { return nil }
        let startCode: [UInt8] = [0x00, 0x00, 0x00, 0x01]
        var output = Data()

        if includeParameterSets, let formatDesc = CMSampleBufferGetFormatDescription(sampleBuffer) {
            appendParameterSet(formatDesc, index: 0, startCode: startCode, into: &output)
            appendParameterSet(formatDesc, index: 1, startCode: startCode, into: &output)
        }

        var totalLength = 0
        var dataPointer: UnsafeMutablePointer<Int8>?
        let status = CMBlockBufferGetDataPointer(
            blockBuffer,
            atOffset: 0,
            lengthAtOffsetOut: nil,
            totalLengthOut: &totalLength,
            dataPointerOut: &dataPointer
        )
        guard status == kCMBlockBufferNoErr, let base = dataPointer, totalLength > 4 else { return nil }

        var offset = 0
        while offset + 4 <= totalLength {
            let b0 = UInt32(UInt8(bitPattern: base[offset]))
            let b1 = UInt32(UInt8(bitPattern: base[offset + 1]))
            let b2 = UInt32(UInt8(bitPattern: base[offset + 2]))
            let b3 = UInt32(UInt8(bitPattern: base[offset + 3]))
            let nalLength = Int((b0 << 24) | (b1 << 16) | (b2 << 8) | b3)
            offset += 4
            guard nalLength > 0, offset + nalLength <= totalLength else { break }
            output.append(contentsOf: startCode)
            output.append(UnsafeBufferPointer(start: UnsafeRawPointer(base + offset).assumingMemoryBound(to: UInt8.self), count: nalLength))
            offset += nalLength
        }

        return output.isEmpty ? nil : output
    }

    private static func appendParameterSet(
        _ formatDesc: CMFormatDescription,
        index: Int,
        startCode: [UInt8],
        into output: inout Data
    ) {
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
        if status == noErr, let ptr, size > 0 {
            output.append(contentsOf: startCode)
            output.append(ptr, count: size)
        }
    }
}

private final class StreamOutputRelay: NSObject, SCStreamOutput, @unchecked Sendable {
    private let ciContext = CIContext(options: [.useSoftwareRenderer: false])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private let quality: CGFloat
    private let h264Encoder: H264VideoEncoder?
    private let lock = NSLock()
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
        h264Encoder?.requestKeyframe()
    }

    func stopEncoder() {
        h264Encoder?.invalidate()
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .screen,
              CMSampleBufferIsValid(sampleBuffer),
              let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        if let encoder = h264Encoder {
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
    private var activeState: (width: Int, height: Int, fps: Int, displayIndex: Int, displayCount: Int, codec: String) = (0, 0, 0, 0, 0, "h264")

    public init() {}

    public func requestKeyframe() {
        outputRelay?.requestKeyframe()
    }

    public func start(
        config: ScreenStreamStartPayload,
        onFrame: @escaping @Sendable (Data) -> Void
    ) async -> ScreenStreamStatusPayload {
        await stop()

        do {
            let shareable = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true)
            let displays = shareable.displays
            guard !displays.isEmpty else {
                return ScreenStreamStatusPayload(streaming: false, width: 0, height: 0, fps: 0, error: "No Mac display found")
            }

            let requestedIdx = config.displayIndex ?? 0
            let safeIdx = max(0, min(displays.count - 1, requestedIdx))
            let display = displays[safeIdx]
            RemoteInputInjector.setActiveDisplay(display.displayID)

            let targetWidth = max(640, min(2048, config.maxWidth)) & ~1
            let aspect = Double(display.height) / Double(max(1, display.width))
            let targetHeight = max(360, Int((Double(targetWidth) * aspect).rounded()) & ~1)
            let targetFps = max(5, min(120, config.fps))
            let wantH264 = (config.codec?.lowercased() ?? "h264") == "h264"

            let encoder = wantH264
                ? H264VideoEncoder(width: targetWidth, height: targetHeight, fps: targetFps, onEncodedFrame: onFrame)
                : nil
            let effectiveCodec = encoder != nil ? "h264" : "jpeg"

            let filter = SCContentFilter(display: display, excludingWindows: [])
            let streamConfig = SCStreamConfiguration()
            streamConfig.width = targetWidth
            streamConfig.height = targetHeight
            streamConfig.minimumFrameInterval = CMTime(value: 1, timescale: CMTimeScale(targetFps))
            streamConfig.queueDepth = targetFps >= 60 ? 5 : 3
            streamConfig.showsCursor = true
            streamConfig.pixelFormat = encoder != nil
                ? kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
                : kCVPixelFormatType_32BGRA

            let relay = StreamOutputRelay(quality: config.quality, h264Encoder: encoder, onEncodedFrame: onFrame)
            let scStream = SCStream(filter: filter, configuration: streamConfig, delegate: nil)
            try scStream.addStreamOutput(relay, type: .screen, sampleHandlerQueue: captureQueue)
            try await scStream.startCapture()

            self.stream = scStream
            self.outputRelay = relay
            self.activeState = (targetWidth, targetHeight, targetFps, safeIdx, displays.count, effectiveCodec)
            return ScreenStreamStatusPayload(
                streaming: true,
                width: targetWidth,
                height: targetHeight,
                fps: targetFps,
                displayIndex: safeIdx,
                displayCount: displays.count,
                codec: effectiveCodec
            )
        } catch {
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
        activeState = (0, 0, 0, 0, 0, "h264")
        RemoteInputInjector.setActiveDisplay(CGMainDisplayID())
    }

    public func status() -> ScreenStreamStatusPayload {
        ScreenStreamStatusPayload(
            streaming: stream != nil,
            width: activeState.width,
            height: activeState.height,
            fps: activeState.fps,
            displayIndex: stream != nil ? activeState.displayIndex : nil,
            displayCount: stream != nil ? activeState.displayCount : nil,
            codec: stream != nil ? activeState.codec : nil
        )
    }
}

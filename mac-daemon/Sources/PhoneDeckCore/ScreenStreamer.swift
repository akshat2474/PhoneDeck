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

        let bitrate = fps >= 90 ? 16_000_000 : (fps >= 50 ? 12_000_000 : 6_000_000)
        let peakBytesPerSec = Int(Double(bitrate) * 1.5 / 8.0)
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

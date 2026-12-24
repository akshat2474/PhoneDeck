import CoreGraphics
import CoreImage
import CoreMedia
import CoreVideo
import Foundation
import ScreenCaptureKit

/// Binary WebSocket frame header: 'P' 'D' version(1) flags(0) width(UInt16 BE) height(UInt16 BE) + JPEG bytes.
public enum BinaryFrameCodec {
    public static let magic0: UInt8 = 0x50 // 'P'
    public static let magic1: UInt8 = 0x44 // 'D'
    public static let frameTypeJpeg: UInt8 = 0x01

    public static func encodeJpegFrame(width: Int, height: Int, jpegData: Data) -> Data {
        var packet = Data(capacity: 8 + jpegData.count)
        packet.append(magic0)
        packet.append(magic1)
        packet.append(frameTypeJpeg)
        packet.append(0x00)
        let w = UInt16(clamping: width)
        let h = UInt16(clamping: height)
        packet.append(UInt8(w >> 8))
        packet.append(UInt8(w & 0xFF))
        packet.append(UInt8(h >> 8))
        packet.append(UInt8(h & 0xFF))
        packet.append(jpegData)
        return packet
    }
}

private final class StreamOutputRelay: NSObject, SCStreamOutput, @unchecked Sendable {
    private let ciContext = CIContext(options: [.useSoftwareRenderer: false])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private let quality: CGFloat
    private let lock = NSLock()
    private var isEncoding = false
    private let onEncodedFrame: @Sendable (Data) -> Void

    init(quality: Double, onEncodedFrame: @escaping @Sendable (Data) -> Void) {
        self.quality = CGFloat(min(0.92, max(0.30, quality)))
        self.onEncodedFrame = onEncodedFrame
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .screen,
              CMSampleBufferIsValid(sampleBuffer),
              let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        guard tryBeginEncoding() else { return }
        defer { endEncoding() }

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

    private func tryBeginEncoding() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if isEncoding { return false }
        isEncoding = true
        return true
    }

    private func endEncoding() {
        lock.lock()
        isEncoding = false
        lock.unlock()
    }
}

/// Hardware-accelerated macOS screen capture streamer using ScreenCaptureKit + Metal CIContext JPEG.
public actor ScreenStreamer {
    private var stream: SCStream?
    private var outputRelay: StreamOutputRelay?
    private let captureQueue = DispatchQueue(label: "com.phonedeck.screen.capture", qos: .userInteractive)
    private var activeState: (width: Int, height: Int, fps: Int, displayIndex: Int, displayCount: Int) = (0, 0, 0, 0, 0)

    public init() {}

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

            let targetWidth = max(640, min(1920, config.maxWidth))
            let aspect = Double(display.height) / Double(max(1, display.width))
            let targetHeight = max(360, Int((Double(targetWidth) * aspect).rounded()) & ~1)
            let targetFps = max(5, min(30, config.fps))

            let filter = SCContentFilter(display: display, excludingWindows: [])
            let streamConfig = SCStreamConfiguration()
            streamConfig.width = targetWidth
            streamConfig.height = targetHeight
            streamConfig.minimumFrameInterval = CMTime(value: 1, timescale: CMTimeScale(targetFps))
            streamConfig.queueDepth = 2
            streamConfig.showsCursor = true
            streamConfig.pixelFormat = kCVPixelFormatType_32BGRA

            let relay = StreamOutputRelay(quality: config.quality, onEncodedFrame: onFrame)
            let scStream = SCStream(filter: filter, configuration: streamConfig, delegate: nil)
            try scStream.addStreamOutput(relay, type: .screen, sampleHandlerQueue: captureQueue)
            try await scStream.startCapture()

            self.stream = scStream
            self.outputRelay = relay
            self.activeState = (targetWidth, targetHeight, targetFps, safeIdx, displays.count)
            return ScreenStreamStatusPayload(
                streaming: true,
                width: targetWidth,
                height: targetHeight,
                fps: targetFps,
                displayIndex: safeIdx,
                displayCount: displays.count
            )
        } catch {
            RemoteInputInjector.setActiveDisplay(CGMainDisplayID())
            CGRequestScreenCaptureAccess()
            return ScreenStreamStatusPayload(
                streaming: false,
                width: 0,
                height: 0,
                fps: 0,
                error: "Screen Recording needed: in Mac System Settings, remove (-) & re-add PhoneDeck.app (or toggle OFF->ON), then click Restart in PhoneDeck Menu Bar."
            )
        }
    }

    public func stop() async {
        if let active = stream {
            try? await active.stopCapture()
        }
        stream = nil
        outputRelay = nil
        activeState = (0, 0, 0, 0, 0)
        RemoteInputInjector.setActiveDisplay(CGMainDisplayID())
    }

    public func status() -> ScreenStreamStatusPayload {
        ScreenStreamStatusPayload(
            streaming: stream != nil,
            width: activeState.width,
            height: activeState.height,
            fps: activeState.fps,
            displayIndex: stream != nil ? activeState.displayIndex : nil,
            displayCount: stream != nil ? activeState.displayCount : nil
        )
    }
}

import AppKit
import ApplicationServices
import AudioToolbox
import CoreAudio
import CoreGraphics
import Foundation

/// Native macOS hardware control bridge powering PhoneDeck's Control Deck:
/// - CoreAudio/AudioToolbox output volume, output mute, and global microphone mute (<0.2ms)
/// - CoreDisplay M-series brightness read/write (<0.2ms)
/// - Universal HID media transport (Play/Pause, Next, Previous)
/// - Native Accessibility (AXUIElement) window snapping (Left/Right/Center/Max) & Spaces
/// - 2-way NSPasteboard Mac <-> Phone clipboard sync
public enum MacSystemControlBridge {
    private typealias GetBrightnessFn = @convention(c) (UInt32) -> Double
    private typealias SetBrightnessFn = @convention(c) (UInt32, Double) -> Void

    private struct CoreDisplayAPI: @unchecked Sendable {
        let getBrightness: GetBrightnessFn?
        let setBrightness: SetBrightnessFn?

        init() {
            let handle = dlopen("/System/Library/Frameworks/CoreDisplay.framework/CoreDisplay", RTLD_LAZY)
            if let handle, let getSym = dlsym(handle, "CoreDisplay_Display_GetUserBrightness") {
                self.getBrightness = unsafeBitCast(getSym, to: GetBrightnessFn.self)
            } else {
                self.getBrightness = nil
            }
            if let handle, let setSym = dlsym(handle, "CoreDisplay_Display_SetUserBrightness") {
                self.setBrightness = unsafeBitCast(setSym, to: SetBrightnessFn.self)
            } else {
                self.setBrightness = nil
            }
        }
    }

    private static let coreDisplay = CoreDisplayAPI()

    @MainActor
    public static func currentState() -> SystemControlStatePayload {
        let vol = readOutputVolume()
        let muted = readOutputMuted()
        let micMuted = readInputMuted()
        let brightness = readBrightness()
        let pb = NSPasteboard.general
        let rawClip = pb.string(forType: .string) ?? ""
        let trimmedClip = rawClip.count > 2048 ? String(rawClip.prefix(2048)) : rawClip
        return SystemControlStatePayload(
            volume: vol,
            muted: muted,
            micMuted: micMuted,
            brightness: brightness,
            clipboardText: trimmedClip,
            clipboardChangeCount: pb.changeCount
        )
    }

    public static func execute(_ req: SystemControlPayload) async -> (ok: Bool, message: String, state: SystemControlStatePayload) {
        let outcome = await dispatchOp(req)
        let state = await MainActor.run { currentState() }
        return (outcome.ok, outcome.message, state)
    }

    private static func dispatchOp(_ req: SystemControlPayload) async -> (ok: Bool, message: String) {
        switch req.op {
        case "query":
            return (true, "Synced")
        case "set_volume":
            let v = max(0.0, min(1.0, req.value ?? 0.5))
            let ok = setOutputVolume(Float32(v))
            return (ok, ok ? "Volume \(Int((v * 100).rounded()))%" : "Could not set volume")
        case "toggle_mute":
            let nextMuted = !readOutputMuted()
            let ok = setOutputMuted(nextMuted)
            return (ok, nextMuted ? "Mac muted" : "Mac unmuted")
        case "toggle_mic_mute":
            let nextMuted = !readInputMuted()
            let ok = setInputMuted(nextMuted)
            return (ok, nextMuted ? "Mic muted" : "Mic live")
        case "set_brightness":
            let b = max(0.05, min(1.0, req.value ?? 0.7))
            let ok = setBrightness(b)
            return (ok, ok ? "Brightness \(Int((b * 100).rounded()))%" : "Brightness unavailable")
        case "media_play_pause":
            postMediaKey(16) // NX_KEYTYPE_PLAY
            return (true, "Play / Pause")
        case "media_next":
            postMediaKey(17) // NX_KEYTYPE_NEXT
            return (true, "Next track")
        case "media_prev":
            postMediaKey(18) // NX_KEYTYPE_PREVIOUS
            return (true, "Previous track")
        case "snap_window":
            return await MainActor.run { snapFrontWindow(preset: req.arg ?? "max") }
        case "switch_space":
            let key = (req.arg == "prev") ? "left" : "right"
            let res = await KeystrokeInjector.send(KeystrokeSpec(key: key, modifiers: ["ctrl"]))
            return (res.ok, req.arg == "prev" ? "Previous Space" : "Next Space")
        case "set_clipboard":
            let text = req.arg ?? ""
            await MainActor.run {
                let pb = NSPasteboard.general
                pb.clearContents()
                pb.setString(text, forType: .string)
            }
            return (true, "Copied to Mac clipboard")
        case "paste_clipboard":
            let text = req.arg ?? ""
            await MainActor.run {
                let pb = NSPasteboard.general
                pb.clearContents()
                pb.setString(text, forType: .string)
            }
            let res = await KeystrokeInjector.send(KeystrokeSpec(key: "v", modifiers: ["cmd"]))
            return (res.ok, res.ok ? "Pasted on Mac" : "Copied to Mac clipboard")
        case "spotlight_run", "spotlight_type":
            let query = (req.arg ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            _ = await KeystrokeInjector.send(KeystrokeSpec(key: "space", modifiers: ["cmd"]))
            if !query.isEmpty {
                try? await Task.sleep(for: .milliseconds(160))
                _ = await RemoteInputInjector.inject(RemoteInputPayload(kind: "text", text: query))
                if req.op == "spotlight_run" {
                    try? await Task.sleep(for: .milliseconds(180))
                    _ = await KeystrokeInjector.send(KeystrokeSpec(key: "return", modifiers: []))
                }
            }
            return (true, req.op == "spotlight_run" ? "Spotlight: \(query.prefix(24))" : "Typed in Spotlight")
        default:
            return (false, "Unknown system control: \(req.op)")
        }
    }

    // MARK: - CoreAudio / AudioToolbox

    private static func defaultAudioDevice(scopeSelector: AudioObjectPropertySelector) -> AudioDeviceID? {
        var deviceId = AudioDeviceID(0)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        var addr = AudioObjectPropertyAddress(
            mSelector: scopeSelector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &addr,
            0,
            nil,
            &size,
            &deviceId
        )
        return (status == noErr && deviceId != 0) ? deviceId : nil
    }

    private static func readOutputVolume() -> Double {
        guard let dev = defaultAudioDevice(scopeSelector: kAudioHardwarePropertyDefaultOutputDevice) else { return 0.5 }
        var vol: Float32 = 0
        var size = UInt32(MemoryLayout<Float32>.size)
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwareServiceDeviceProperty_VirtualMainVolume,
            mScope: kAudioDevicePropertyScopeOutput,
            mElement: kAudioObjectPropertyElementMain
        )
        if AudioObjectGetPropertyData(dev, &addr, 0, nil, &size, &vol) == noErr {
            return Double(max(0, min(1, vol)))
        }
        return 0.5
    }

    private static func setOutputVolume(_ value: Float32) -> Bool {
        guard let dev = defaultAudioDevice(scopeSelector: kAudioHardwarePropertyDefaultOutputDevice) else { return false }
        var vol = max(Float32(0), min(Float32(1), value))
        let size = UInt32(MemoryLayout<Float32>.size)
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwareServiceDeviceProperty_VirtualMainVolume,
            mScope: kAudioDevicePropertyScopeOutput,
            mElement: kAudioObjectPropertyElementMain
        )
        let st = AudioObjectSetPropertyData(dev, &addr, 0, nil, size, &vol)
        if st == noErr && vol > 0.01 {
            _ = setOutputMuted(false)
        }
        return st == noErr
    }

    private static func readOutputMuted() -> Bool {
        guard let dev = defaultAudioDevice(scopeSelector: kAudioHardwarePropertyDefaultOutputDevice) else { return false }
        return readDeviceMute(dev, scope: kAudioDevicePropertyScopeOutput)
    }

    private static func setOutputMuted(_ muted: Bool) -> Bool {
        guard let dev = defaultAudioDevice(scopeSelector: kAudioHardwarePropertyDefaultOutputDevice) else { return false }
        return setDeviceMute(dev, scope: kAudioDevicePropertyScopeOutput, muted: muted)
    }

    private static func readInputMuted() -> Bool {
        guard let dev = defaultAudioDevice(scopeSelector: kAudioHardwarePropertyDefaultInputDevice) else { return false }
        return readDeviceMute(dev, scope: kAudioDevicePropertyScopeInput)
    }

    private static func setInputMuted(_ muted: Bool) -> Bool {
        guard let dev = defaultAudioDevice(scopeSelector: kAudioHardwarePropertyDefaultInputDevice) else { return false }
        return setDeviceMute(dev, scope: kAudioDevicePropertyScopeInput, muted: muted)
    }

    private static func readDeviceMute(_ dev: AudioDeviceID, scope: AudioObjectPropertyScope) -> Bool {
        var val: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyMute,
            mScope: scope,
            mElement: kAudioObjectPropertyElementMain
        )
        if AudioObjectGetPropertyData(dev, &addr, 0, nil, &size, &val) == noErr {
            return val != 0
        }
        return false
    }

    private static func setDeviceMute(_ dev: AudioDeviceID, scope: AudioObjectPropertyScope, muted: Bool) -> Bool {
        var val: UInt32 = muted ? 1 : 0
        let size = UInt32(MemoryLayout<UInt32>.size)
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyMute,
            mScope: scope,
            mElement: kAudioObjectPropertyElementMain
        )
        return AudioObjectSetPropertyData(dev, &addr, 0, nil, size, &val) == noErr
    }

    // MARK: - CoreDisplay Brightness

    private static func readBrightness() -> Double {
        guard let fn = coreDisplay.getBrightness else { return 0.7 }
        let val = fn(CGMainDisplayID())
        return val.isFinite ? max(0.0, min(1.0, val)) : 0.7
    }

    private static func setBrightness(_ value: Double) -> Bool {
        guard let fn = coreDisplay.setBrightness else { return false }
        fn(CGMainDisplayID(), max(0.05, min(1.0, value)))
        return true
    }

    // MARK: - Universal HID Media Keys

    private static func postMediaKey(_ keyType: Int) {
        func send(down: Bool) {
            let flags = NSEvent.ModifierFlags(rawValue: down ? 0xA00 : 0xB00)
            let data1 = (keyType << 16) | ((down ? 0xA : 0xB) << 8)
            guard let ev = NSEvent.otherEvent(
                with: .systemDefined,
                location: .zero,
                modifierFlags: flags,
                timestamp: 0,
                windowNumber: 0,
                context: nil,
                subtype: 8,
                data1: data1,
                data2: -1
            ) else { return }
            ev.cgEvent?.post(tap: .cghidEventTap)
        }
        send(down: true)
        send(down: false)
    }

    // MARK: - Native AXUIElement Window Snapping

    @MainActor
    private static func snapFrontWindow(preset: String) -> (ok: Bool, message: String) {
        guard PermissionChecker.isAccessibilityTrusted() else {
            return (false, "Grant Accessibility to snap windows")
        }
        guard let frontApp = NSWorkspace.shared.frontmostApplication else {
            return (false, "No focused Mac window")
        }
        let appElement = AXUIElementCreateApplication(frontApp.processIdentifier)
        var winRef: CFTypeRef?
        guard AXUIElementCopyAttributeValue(appElement, kAXFocusedWindowAttribute as CFString, &winRef) == .success,
              let windowElement = winRef else {
            return (false, "No resizable window")
        }
        let axWin = windowElement as! AXUIElement

        guard let mainScreen = NSScreen.main ?? NSScreen.screens.first else {
            return (false, "No display found")
        }
        let fullHeight = NSScreen.screens.first?.frame.height ?? mainScreen.frame.height
        let vis = mainScreen.visibleFrame
        // Convert Cocoa bottom-left visibleFrame into Quartz top-left coordinates for AXUIElement
        let topY = fullHeight - (vis.origin.y + vis.height)
        let leftX = vis.origin.x

        let targetRect: CGRect
        let label: String
        switch preset {
        case "left":
            targetRect = CGRect(x: leftX, y: topY, width: floor(vis.width / 2.0), height: vis.height)
            label = "Snapped Left ½"
        case "right":
            let halfW = floor(vis.width / 2.0)
            targetRect = CGRect(x: leftX + halfW, y: topY, width: vis.width - halfW, height: vis.height)
            label = "Snapped Right ½"
        case "center":
            let w = floor(vis.width * 0.72)
            let h = floor(vis.height * 0.82)
            targetRect = CGRect(x: leftX + floor((vis.width - w) / 2.0), y: topY + floor((vis.height - h) / 2.0), width: w, height: h)
            label = "Centered Window"
        default:
            targetRect = CGRect(x: leftX, y: topY, width: vis.width, height: vis.height)
            label = "Maximized Window"
        }

        var origin = targetRect.origin
        var size = targetRect.size
        if let posVal = AXValueCreate(.cgPoint, &origin) {
            AXUIElementSetAttributeValue(axWin, kAXPositionAttribute as CFString, posVal)
        }
        if let sizeVal = AXValueCreate(.cgSize, &size) {
            AXUIElementSetAttributeValue(axWin, kAXSizeAttribute as CFString, sizeVal)
        }
        // Apply position a second time after size in case macOS clamped the window while resizing
        if let posVal = AXValueCreate(.cgPoint, &origin) {
            AXUIElementSetAttributeValue(axWin, kAXPositionAttribute as CFString, posVal)
        }
        return (true, label)
    }
}

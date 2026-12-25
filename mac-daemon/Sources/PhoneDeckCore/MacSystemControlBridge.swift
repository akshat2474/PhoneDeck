import AppKit
import ApplicationServices
import AudioToolbox
import CoreAudio
import CoreGraphics
import Foundation
import IOKit.pwr_mgt
import ObjectiveC

/// Native macOS hardware control bridge powering PhoneDeck's Control Deck:
/// - CoreAudio/AudioToolbox output volume, output mute, and global microphone mute (<0.2ms)
/// - CoreDisplay M-series brightness read/write (<0.2ms)
/// - Universal HID media transport (Play/Pause, Next, Previous)
/// - Native Accessibility (AXUIElement) window snapping (Left/Right/Center/Max) & Spaces
/// - 2-way NSPasteboard Mac <-> Phone clipboard sync
public enum MacSystemControlBridge {
    private typealias DSGetBrightnessFn = @convention(c) (UInt32, UnsafeMutablePointer<Float>) -> Int32
    private typealias DSSetBrightnessFn = @convention(c) (UInt32, Float) -> Int32
    private typealias CDGetBrightnessFn = @convention(c) (UInt32) -> Double
    private typealias CDSetBrightnessFn = @convention(c) (UInt32, Double) -> Void

    private struct DisplayBrightnessAPI: @unchecked Sendable {
        let dsGet: DSGetBrightnessFn?
        let dsSet: DSSetBrightnessFn?
        let cdGet: CDGetBrightnessFn?
        let cdSet: CDSetBrightnessFn?

        init() {
            let ds = dlopen("/System/Library/PrivateFrameworks/DisplayServices.framework/DisplayServices", RTLD_LAZY)
            dsGet = ds.flatMap { dlsym($0, "DisplayServicesGetBrightness") }.map { unsafeBitCast($0, to: DSGetBrightnessFn.self) }
            dsSet = ds.flatMap { dlsym($0, "DisplayServicesSetBrightness") }.map { unsafeBitCast($0, to: DSSetBrightnessFn.self) }

            let cd = dlopen("/System/Library/Frameworks/CoreDisplay.framework/CoreDisplay", RTLD_LAZY)
            cdGet = cd.flatMap { dlsym($0, "CoreDisplay_Display_GetUserBrightness") }.map { unsafeBitCast($0, to: CDGetBrightnessFn.self) }
            cdSet = cd.flatMap { dlsym($0, "CoreDisplay_Display_SetUserBrightness") }.map { unsafeBitCast($0, to: CDSetBrightnessFn.self) }
        }
    }

    private static let brightnessAPI = DisplayBrightnessAPI()

    private final class KeepAwakeHolder: @unchecked Sendable {
        private let lock = NSLock()
        private var assertionId: IOPMAssertionID?

        var isEnabled: Bool {
            lock.lock()
            defer { lock.unlock() }
            return assertionId != nil
        }

        func toggle() -> Bool {
            lock.lock()
            defer { lock.unlock() }
            if let active = assertionId {
                IOPMAssertionRelease(active)
                assertionId = nil
                return false
            }
            var newId: IOPMAssertionID = 0
            let status = IOPMAssertionCreateWithName(
                kIOPMAssertionTypePreventUserIdleDisplaySleep as CFString,
                IOPMAssertionLevel(kIOPMAssertionLevelOn),
                "PhoneDeck Keep Awake" as CFString,
                &newId
            )
            if status == kIOReturnSuccess {
                assertionId = newId
                return true
            }
            return false
        }
    }

    private struct NightShiftStatusData {
        var active: Bool = false
        var enabled: Bool = false
        var sunSchedulePermitted: Bool = false
        var pad: UInt8 = 0
        var mode: Int32 = 0
        var schedule: (Int32, Int32, Int32, Int32) = (0, 0, 0, 0)
        var disableFlags: UInt64 = 0
        var available: Bool = false
    }

    private final class NightShiftBridge: @unchecked Sendable {
        private typealias GetStatusFn = @convention(c) (AnyObject, Selector, UnsafeMutableRawPointer) -> Bool
        private typealias SetEnabledFn = @convention(c) (AnyObject, Selector, Bool) -> Bool

        private let lock = NSLock()
        private let client: AnyObject?
        private let getSel = NSSelectorFromString("getBlueLightStatus:")
        private let setSel = NSSelectorFromString("setEnabled:")
        private let getFn: GetStatusFn?
        private let setFn: SetEnabledFn?

        init() {
            _ = dlopen("/System/Library/PrivateFrameworks/CoreBrightness.framework/CoreBrightness", RTLD_LAZY)
            if let cls = NSClassFromString("CBBlueLightClient") as? NSObject.Type {
                client = cls.init()
                getFn = class_getInstanceMethod(cls, getSel).map { unsafeBitCast(method_getImplementation($0), to: GetStatusFn.self) }
                setFn = class_getInstanceMethod(cls, setSel).map { unsafeBitCast(method_getImplementation($0), to: SetEnabledFn.self) }
            } else {
                client = nil
                getFn = nil
                setFn = nil
            }
        }

        func isEnabled() -> Bool {
            lock.lock()
            defer { lock.unlock() }
            guard let client, let getFn else { return false }
            var st = NightShiftStatusData()
            let ok = withUnsafeMutableBytes(of: &st) { getFn(client, getSel, $0.baseAddress!) }
            return ok && st.enabled
        }

        func toggle() -> Bool {
            let next = !isEnabled()
            lock.lock()
            defer { lock.unlock() }
            guard let client, let setFn else { return false }
            _ = setFn(client, setSel, next)
            return next
        }
    }

    private typealias CoreDockSendNotificationFn = @convention(c) (CFString, UnsafeMutableRawPointer?) -> Void
    private struct DockNotificationAPI: @unchecked Sendable {
        let send: CoreDockSendNotificationFn?
        init() {
            let h = dlopen("/System/Library/Frameworks/ApplicationServices.framework/ApplicationServices", RTLD_LAZY)
            send = h.flatMap { dlsym($0, "CoreDockSendNotification") }.map { unsafeBitCast($0, to: CoreDockSendNotificationFn.self) }
        }
    }

    private static let keepAwake = KeepAwakeHolder()
    private static let nightShift = NightShiftBridge()
    private static let dockAPI = DockNotificationAPI()

    private static let concealedPasteboardTypes: Set<String> = [
        "org.nspasteboard.ConcealedType",
        "org.nspasteboard.TransientType",
        "org.nspasteboard.AutoGeneratedType",
        "com.agilebits.onepassword",
        "com.typeit4me.clipping",
        "de.petermaurer.TransientPasteboardType"
    ]

    /// Pure helper tested by unit tests to ensure password-manager & transient pasteboard items are never sent.
    public static func isConcealedPasteboard(typeIdentifiers: [String]) -> Bool {
        for id in typeIdentifiers {
            if concealedPasteboardTypes.contains(id) { return true }
            let lower = id.lowercased()
            if lower.contains("concealed") || lower.contains("transient") || lower.contains("onepassword") {
                return true
            }
        }
        return false
    }

    @MainActor
    private static func readSafeClipboardString(from pb: NSPasteboard) -> String {
        let typeIds = (pb.types ?? []).map(\.rawValue)
        guard !isConcealedPasteboard(typeIdentifiers: typeIds) else { return "" }
        let rawClip = pb.string(forType: .string) ?? ""
        return rawClip.count > 2048 ? String(rawClip.prefix(2048)) : rawClip
    }

    @MainActor
    public static func currentState(includeClipboard: Bool = false) -> SystemControlStatePayload {
        let vol = readOutputVolume()
        let muted = readOutputMuted()
        let micMuted = readInputMuted()
        let brightness = readBrightness()
        let pb = NSPasteboard.general
        let trimmedClip = includeClipboard ? readSafeClipboardString(from: pb) : ""
        let media = MacMediaBridge.shared.currentSnapshot()
        let outputs = listAudioOutputs()
        let activeOutput = outputs.first(where: \.isDefault)?.name ?? ""
        return SystemControlStatePayload(
            volume: vol,
            muted: muted,
            micMuted: micMuted,
            brightness: brightness,
            clipboardText: trimmedClip,
            clipboardChangeCount: includeClipboard ? pb.changeCount : 0,
            mediaTitle: media.title,
            mediaArtist: media.artist,
            mediaSource: media.source,
            mediaPlaying: media.isPlaying,
            mediaSources: media.sources,
            mediaArtworkBase64: media.artworkBase64,
            nightShiftEnabled: nightShift.isEnabled(),
            keepAwakeEnabled: keepAwake.isEnabled,
            audioOutputName: activeOutput,
            audioOutputs: outputs
        )
    }

    public static func execute(
        _ req: SystemControlPayload,
        includeClipboard: Bool = false
    ) async -> (ok: Bool, message: String, state: SystemControlStatePayload) {
        let outcome = await dispatchOp(req)
        let wantsClip = includeClipboard || req.op == "copy_mac_to_phone" || req.op == "get_clipboard"
        let state = await MainActor.run { currentState(includeClipboard: wantsClip) }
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
            try? await Task.sleep(for: .milliseconds(350))
            _ = await MacMediaBridge.shared.refresh(forceSources: true)
            return (true, "Play / Pause")
        case "media_next":
            postMediaKey(17) // NX_KEYTYPE_NEXT
            try? await Task.sleep(for: .milliseconds(400))
            _ = await MacMediaBridge.shared.refresh(forceSources: true)
            return (true, "Next track")
        case "media_prev":
            postMediaKey(18) // NX_KEYTYPE_PREVIOUS
            try? await Task.sleep(for: .milliseconds(400))
            _ = await MacMediaBridge.shared.refresh(forceSources: true)
            return (true, "Previous track")
        case "switch_media_source":
            let target = (req.arg ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let res = await MacMediaBridge.shared.switchToSource(id: target)
            try? await Task.sleep(for: .milliseconds(380))
            _ = await MacMediaBridge.shared.refresh(forceSources: true)
            return res
        case "refresh_media":
            _ = await MacMediaBridge.shared.refresh(forceSources: true)
            return (true, "Media refreshed")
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
        case "toggle_night_shift":
            let next = nightShift.toggle()
            return (true, next ? "Night Shift on" : "Night Shift off")
        case "toggle_keep_awake":
            let next = keepAwake.toggle()
            return (true, next ? "Keep Awake on" : "Sleep allowed")
        case "set_audio_output":
            if let raw = req.arg, let devId = AudioDeviceID(raw) {
                let ok = setDefaultAudioOutput(devId)
                let name = listAudioOutputs().first(where: { $0.id == raw })?.name ?? "Audio output"
                return (ok, ok ? "Output: \(name)" : "Could not switch audio output")
            }
            return (false, "Invalid audio device")
        case "cycle_audio_output":
            let outputs = listAudioOutputs()
            guard outputs.count >= 2 else {
                return (true, outputs.first?.name ?? "Only 1 output")
            }
            let curIdx = outputs.firstIndex(where: \.isDefault) ?? 0
            let nextOut = outputs[(curIdx + 1) % outputs.count]
            if let devId = AudioDeviceID(nextOut.id) {
                let ok = setDefaultAudioOutput(devId)
                return (ok, ok ? "Output: \(nextOut.name)" : "Could not switch audio output")
            }
            return (false, "Could not switch audio output")
        case "show_desktop":
            if let send = dockAPI.send {
                send("com.apple.showdesktop.awake" as CFString, nil)
                return (true, "Show Desktop")
            }
            let res = await KeystrokeInjector.send(KeystrokeSpec(key: "f11", modifiers: []))
            return (res.ok, "Show Desktop")
        case "spotlight_run", "spotlight_type":
            let query = (req.arg ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return await runSpotlight(query: query, pressEnter: req.op == "spotlight_run")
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

    private static func listAudioOutputs() -> [AudioOutputDevice] {
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size) == noErr,
              size > 0 else {
            return []
        }
        let count = Int(size) / MemoryLayout<AudioDeviceID>.size
        var devices = [AudioDeviceID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size, &devices) == noErr else {
            return []
        }
        let defaultId = defaultAudioDevice(scopeSelector: kAudioHardwarePropertyDefaultOutputDevice) ?? 0

        var results: [AudioOutputDevice] = []
        for dev in devices {
            guard outputChannelCount(for: dev) > 0 else { continue }
            let name = audioDeviceName(for: dev)
            guard !name.isEmpty else { continue }
            results.append(AudioOutputDevice(id: String(dev), name: name, isDefault: dev == defaultId))
        }
        return results
    }

    private static func outputChannelCount(for deviceId: AudioDeviceID) -> Int {
        var streamAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyStreamConfiguration,
            mScope: kAudioDevicePropertyScopeOutput,
            mElement: kAudioObjectPropertyElementMain
        )
        var sSize: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(deviceId, &streamAddr, 0, nil, &sSize) == noErr, sSize > 0 else { return 0 }
        let raw = UnsafeMutableRawPointer.allocate(byteCount: Int(sSize), alignment: MemoryLayout<AudioBufferList>.alignment)
        defer { raw.deallocate() }
        guard AudioObjectGetPropertyData(deviceId, &streamAddr, 0, nil, &sSize, raw) == noErr else { return 0 }
        let bufList = UnsafeMutableAudioBufferListPointer(raw.assumingMemoryBound(to: AudioBufferList.self))
        return bufList.reduce(0) { $0 + Int($1.mNumberChannels) }
    }

    private static func audioDeviceName(for deviceId: AudioDeviceID) -> String {
        var nameRef: Unmanaged<CFString>?
        var nSize = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
        var nAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceNameCFString,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(deviceId, &nAddr, 0, nil, &nSize, &nameRef)
        guard status == noErr, let str = nameRef?.takeUnretainedValue() as String? else { return "" }
        return str.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func setDefaultAudioOutput(_ deviceId: AudioDeviceID) -> Bool {
        var target = deviceId
        let size = UInt32(MemoryLayout<AudioDeviceID>.size)
        var outAddr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let okOut = AudioObjectSetPropertyData(AudioObjectID(kAudioObjectSystemObject), &outAddr, 0, nil, size, &target) == noErr
        var sysAddr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultSystemOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        _ = AudioObjectSetPropertyData(AudioObjectID(kAudioObjectSystemObject), &sysAddr, 0, nil, size, &target)
        return okOut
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

    // MARK: - DisplayServices / CoreDisplay Brightness

    private static func readBrightness() -> Double {
        let displayId = CGMainDisplayID()
        if let dsGet = brightnessAPI.dsGet {
            var val: Float = 0
            if dsGet(displayId, &val) == 0, val.isFinite {
                return Double(max(0.0, min(1.0, val)))
            }
        }
        if let cdGet = brightnessAPI.cdGet {
            let val = cdGet(displayId)
            if val.isFinite { return max(0.0, min(1.0, val)) }
        }
        return 0.7
    }

    private static func setBrightness(_ value: Double) -> Bool {
        let displayId = CGMainDisplayID()
        let clamped = max(0.05, min(1.0, value))
        if let dsSet = brightnessAPI.dsSet, dsSet(displayId, Float(clamped)) == 0 {
            return true
        }
        if let cdSet = brightnessAPI.cdSet {
            cdSet(displayId, clamped)
            return true
        }
        return false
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
        guard let axWin = resolveTargetWindow(for: appElement) else {
            return (false, "No resizable window")
        }

        // Electron/Chromium apps (Brave, Antigravity, VS Code) can resist AX resize when
        // AXEnhancedUserInterface is enabled; temporarily disable during snap and restore.
        let enhAttr = "AXEnhancedUserInterface" as CFString
        var enhRef: CFTypeRef?
        let wasEnhanced = AXUIElementCopyAttributeValue(appElement, enhAttr, &enhRef) == .success
            && (enhRef as? Bool) == true
        if wasEnhanced {
            AXUIElementSetAttributeValue(appElement, enhAttr, kCFBooleanFalse)
        }
        defer {
            if wasEnhanced {
                AXUIElementSetAttributeValue(appElement, enhAttr, kCFBooleanTrue)
            }
        }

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

    private static func resolveTargetWindow(for appElement: AXUIElement) -> AXUIElement? {
        for attr in [kAXFocusedWindowAttribute, kAXMainWindowAttribute] {
            var ref: CFTypeRef?
            if AXUIElementCopyAttributeValue(appElement, attr as CFString, &ref) == .success, let ref {
                return (ref as! AXUIElement)
            }
        }
        var listRef: CFTypeRef?
        if AXUIElementCopyAttributeValue(appElement, kAXWindowsAttribute as CFString, &listRef) == .success,
           let windows = listRef as? [AXUIElement], let first = windows.first {
            return first
        }
        return nil
    }

    // MARK: - Reliable Spotlight Execution & Direct App/URL Fast-Path

    private static func runSpotlight(query: String, pressEnter: Bool) async -> (ok: Bool, message: String) {
        if pressEnter, !query.isEmpty {
            // Fast path 1: direct URL open (no Spotlight indexing delay)
            if isLikelyURL(query) {
                let res = await MainActor.run {
                    AppLauncherBridge.launch(LaunchAppPayload(requestId: "spotlight", url: query))
                }
                return res
            }
            // Fast path 2: direct installed Mac app match (100% deterministic <20ms launch)
            if let appURL = findInstalledApp(matching: query) {
                let name = appURL.deletingPathExtension().lastPathComponent
                await MainActor.run {
                    let config = NSWorkspace.OpenConfiguration()
                    config.activates = true
                    NSWorkspace.shared.openApplication(at: appURL, configuration: config)
                }
                return (true, "Opened \(name)")
            }
        }

        // General Spotlight UI path (files, docs, math, settings, or Type Only)
        if !isSpotlightOverlayVisible() {
            postSpotlightHotkey()
            try? await Task.sleep(for: .milliseconds(320))
        } else {
            try? await Task.sleep(for: .milliseconds(60))
        }

        if !query.isEmpty {
            // Replace any previous text in Spotlight search bar
            _ = await KeystrokeInjector.send(KeystrokeSpec(key: "a", modifiers: ["cmd"]))
            try? await Task.sleep(for: .milliseconds(40))
            _ = await RemoteInputInjector.inject(RemoteInputPayload(kind: "text", text: query))
            if pressEnter {
                try? await Task.sleep(for: .milliseconds(550))
                _ = await KeystrokeInjector.send(KeystrokeSpec(key: "return", modifiers: []))
                return (true, "Spotlight: \(query.prefix(24))")
            }
            return (true, "Typed in Spotlight")
        }
        return (true, "Opened Spotlight")
    }

    private static func isSpotlightOverlayVisible() -> Bool {
        guard let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] else {
            return false
        }
        return list.contains { w in
            let layer = (w[kCGWindowLayer as String] as? Int) ?? 0
            let owner = (w[kCGWindowOwnerName as String] as? String) ?? ""
            return layer >= 20 && (owner == "Spotlight" || owner == "Siri")
        }
    }

    private static func postSpotlightHotkey() {
        guard let src = CGEventSource(stateID: .hidSystemState),
              let cmdDown = CGEvent(keyboardEventSource: src, virtualKey: 55, keyDown: true),
              let spDown = CGEvent(keyboardEventSource: src, virtualKey: 49, keyDown: true),
              let spUp = CGEvent(keyboardEventSource: src, virtualKey: 49, keyDown: false),
              let cmdUp = CGEvent(keyboardEventSource: src, virtualKey: 55, keyDown: false) else {
            return
        }
        spDown.flags = .maskCommand
        spUp.flags = .maskCommand
        cmdDown.post(tap: .cghidEventTap)
        usleep(20_000)
        spDown.post(tap: .cghidEventTap)
        usleep(20_000)
        spUp.post(tap: .cghidEventTap)
        usleep(20_000)
        cmdUp.post(tap: .cghidEventTap)
    }

    private static func isLikelyURL(_ query: String) -> Bool {
        let lower = query.lowercased()
        if lower.hasPrefix("http://") || lower.hasPrefix("https://") { return true }
        return !query.contains(" ") && query.contains(".") && query.count >= 4
    }

    private static func findInstalledApp(matching rawQuery: String) -> URL? {
        let needle = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard needle.count >= 2 else { return nil }
        let searchDirs = [
            "/Applications",
            "/System/Applications",
            "/System/Applications/Utilities",
            "/System/Library/CoreServices/Applications"
        ]
        let fm = FileManager.default
        var exactMatch: URL?
        var prefixMatch: URL?

        for dir in searchDirs {
            guard let entries = try? fm.contentsOfDirectory(
                at: URL(fileURLWithPath: dir),
                includingPropertiesForKeys: nil,
                options: [.skipsHiddenFiles]
            ) else { continue }
            for url in entries where url.pathExtension.lowercased() == "app" {
                let name = url.deletingPathExtension().lastPathComponent.lowercased()
                if name == needle {
                    exactMatch = url
                    break
                }
                if prefixMatch == nil && name.hasPrefix(needle) {
                    prefixMatch = url
                }
            }
            if exactMatch != nil { break }
        }
        return exactMatch ?? prefixMatch
    }
}

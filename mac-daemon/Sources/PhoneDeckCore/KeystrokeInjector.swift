import ApplicationServices
import Carbon.HIToolbox
import CoreGraphics
import Foundation

/// Checks macOS privacy permissions needed for action execution.
public enum PermissionChecker {
    public static func isAccessibilityTrusted() -> Bool {
        AXIsProcessTrusted()
    }

    public static func promptAccessibilityIfNeeded() -> Bool {
        let key = "AXTrustedCheckOptionPrompt" as CFString
        let options = [key: kCFBooleanTrue as Any] as CFDictionary
        return AXIsProcessTrustedWithOptions(options)
    }

    public static func currentStatus() -> PermissionStatus {
        PermissionStatus(
            accessibility: AXIsProcessTrusted(),
            automation: true,
            screenRecording: CGPreflightScreenCaptureAccess()
        )
    }
}

/// Injects synthesized keyboard shortcuts via CoreGraphics CGEvent.
public enum KeystrokeInjector {
    private static let keyCodeTable: [String: CGKeyCode] = [
        "a": CGKeyCode(kVK_ANSI_A), "b": CGKeyCode(kVK_ANSI_B), "c": CGKeyCode(kVK_ANSI_C),
        "d": CGKeyCode(kVK_ANSI_D), "e": CGKeyCode(kVK_ANSI_E), "f": CGKeyCode(kVK_ANSI_F),
        "g": CGKeyCode(kVK_ANSI_G), "h": CGKeyCode(kVK_ANSI_H), "i": CGKeyCode(kVK_ANSI_I),
        "j": CGKeyCode(kVK_ANSI_J), "k": CGKeyCode(kVK_ANSI_K), "l": CGKeyCode(kVK_ANSI_L),
        "m": CGKeyCode(kVK_ANSI_M), "n": CGKeyCode(kVK_ANSI_N), "o": CGKeyCode(kVK_ANSI_O),
        "p": CGKeyCode(kVK_ANSI_P), "q": CGKeyCode(kVK_ANSI_Q), "r": CGKeyCode(kVK_ANSI_R),
        "s": CGKeyCode(kVK_ANSI_S), "t": CGKeyCode(kVK_ANSI_T), "u": CGKeyCode(kVK_ANSI_U),
        "v": CGKeyCode(kVK_ANSI_V), "w": CGKeyCode(kVK_ANSI_W), "x": CGKeyCode(kVK_ANSI_X),
        "y": CGKeyCode(kVK_ANSI_Y), "z": CGKeyCode(kVK_ANSI_Z),
        "0": CGKeyCode(kVK_ANSI_0), "1": CGKeyCode(kVK_ANSI_1), "2": CGKeyCode(kVK_ANSI_2),
        "3": CGKeyCode(kVK_ANSI_3), "4": CGKeyCode(kVK_ANSI_4), "5": CGKeyCode(kVK_ANSI_5),
        "6": CGKeyCode(kVK_ANSI_6), "7": CGKeyCode(kVK_ANSI_7), "8": CGKeyCode(kVK_ANSI_8),
        "9": CGKeyCode(kVK_ANSI_9),
        ".": CGKeyCode(kVK_ANSI_Period), ",": CGKeyCode(kVK_ANSI_Comma),
        ";": CGKeyCode(kVK_ANSI_Semicolon), "`": CGKeyCode(kVK_ANSI_Grave),
        "/": CGKeyCode(kVK_ANSI_Slash), "-": CGKeyCode(kVK_ANSI_Minus), "=": CGKeyCode(kVK_ANSI_Equal),
        "space": CGKeyCode(kVK_Space), "return": CGKeyCode(kVK_Return),
        "enter": CGKeyCode(kVK_Return), "escape": CGKeyCode(kVK_Escape), "esc": CGKeyCode(kVK_Escape),
        "tab": CGKeyCode(kVK_Tab), "delete": CGKeyCode(kVK_Delete),
        "up": CGKeyCode(kVK_UpArrow), "down": CGKeyCode(kVK_DownArrow),
        "left": CGKeyCode(kVK_LeftArrow), "right": CGKeyCode(kVK_RightArrow),
        "f1": CGKeyCode(kVK_F1), "f2": CGKeyCode(kVK_F2), "f3": CGKeyCode(kVK_F3),
        "f4": CGKeyCode(kVK_F4), "f5": CGKeyCode(kVK_F5), "f6": CGKeyCode(kVK_F6),
        "f7": CGKeyCode(kVK_F7), "f8": CGKeyCode(kVK_F8), "f9": CGKeyCode(kVK_F9),
        "f10": CGKeyCode(kVK_F10), "f11": CGKeyCode(kVK_F11), "f12": CGKeyCode(kVK_F12)
    ]

    private static let modifierTable: [String: CGEventFlags] = [
        "cmd": .maskCommand,
        "command": .maskCommand,
        "shift": .maskShift,
        "opt": .maskAlternate,
        "option": .maskAlternate,
        "alt": .maskAlternate,
        "ctrl": .maskControl,
        "control": .maskControl
    ]

    public static func send(_ spec: KeystrokeSpec) async -> (ok: Bool, message: String) {
        guard PermissionChecker.isAccessibilityTrusted() else {
            return (false, "Grant Accessibility permission in System Settings")
        }
        guard postStep(key: spec.key, modifiers: spec.modifiers) else {
            return (false, "Unknown key: \(spec.key)")
        }
        if let chord = spec.chord {
            try? await Task.sleep(for: .milliseconds(55))
            guard postStep(key: chord.key, modifiers: chord.modifiers) else {
                return (false, "Unknown chord key: \(chord.key)")
            }
        }
        return (true, "Sent \(formatShortcut(spec))")
    }

    public static func keyCode(for key: String) -> CGKeyCode? {
        keyCodeTable[key.lowercased()]
    }

    public static func eventFlags(for modifiers: [String]) -> CGEventFlags {
        modifiers.reduce(into: CGEventFlags()) { acc, mod in
            if let flag = modifierTable[mod.lowercased()] {
                acc.insert(flag)
            }
        }
    }

    private static func postStep(key: String, modifiers: [String]) -> Bool {
        guard let code = keyCode(for: key),
              let source = CGEventSource(stateID: .hidSystemState),
              let down = CGEvent(keyboardEventSource: source, virtualKey: code, keyDown: true),
              let up = CGEvent(keyboardEventSource: source, virtualKey: code, keyDown: false) else {
            return false
        }
        let flags = eventFlags(for: modifiers)
        down.flags = flags
        up.flags = flags
        down.post(tap: .cghidEventTap)
        up.post(tap: .cghidEventTap)
        return true
    }

    private static func formatShortcut(_ spec: KeystrokeSpec) -> String {
        let mods = spec.modifiers.joined(separator: "+")
        let head = mods.isEmpty ? spec.key.uppercased() : "\(mods)+\(spec.key.uppercased())"
        guard let chord = spec.chord else { return head }
        return "\(head), \(chord.key.uppercased())"
    }
}

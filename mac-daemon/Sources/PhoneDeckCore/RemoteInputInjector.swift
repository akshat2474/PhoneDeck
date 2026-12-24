import AppKit
import ApplicationServices
import CoreGraphics
import Foundation
import os

/// Translates normalized phone touch/trackpad/keyboard gestures into native macOS CGEvents
/// and inspects macOS Accessibility focus after clicks to detect editable text fields.
public enum RemoteInputInjector {
    private enum TargetSurface: Sendable {
        case display(CGDirectDisplayID)
        case window(id: CGWindowID, fallbackFrame: CGRect)
    }

    private typealias InputHandler = @Sendable (RemoteInputPayload) async -> Bool
    private static let targetSurfaceLock = OSAllocatedUnfairLock<TargetSurface>(initialState: .display(CGMainDisplayID()))
    private static let manualAxPidsLock = OSAllocatedUnfairLock<Set<pid_t>>(initialState: [])

    private static let editableRoles: Set<String> = [
        "AXTextField",
        "AXTextArea",
        "AXSearchField",
        "AXComboBox"
    ]

    private static let editableSubroles: Set<String> = [
        "AXSearchField",
        "AXSecureTextField"
    ]

    private static let nonTextRoles: Set<String> = [
        "AXButton",
        "AXCheckBox",
        "AXRadioButton",
        "AXSlider",
        "AXPopUpButton",
        "AXMenuButton",
        "AXScrollBar",
        "AXTabGroup",
        "AXToolbar",
        "AXWindow",
        "AXApplication",
        "AXImage",
        "AXLink"
    ]

    private static let handlers: [String: InputHandler] = [
        "move": { handlePointerMove($0) },
        "click": { handleLeftClick($0, clickCount: 1) },
        "double_click": { handleLeftClick($0, clickCount: 2) },
        "right_click": { handleRightClick($0) },
        "mouse_down": { handleMouseButton($0, type: .leftMouseDown, button: .left) },
        "mouse_drag": { handleMouseButton($0, type: .leftMouseDragged, button: .left) },
        "mouse_up": { handleMouseButton($0, type: .leftMouseUp, button: .left) },
        "scroll": { handleScroll($0) },
        "text": { handleUnicodeText($0) },
        "key": handleKey
    ]

    public static func setActiveDisplay(_ displayId: CGDirectDisplayID) {
        targetSurfaceLock.withLock { $0 = .display(displayId) }
    }

    public static func setActiveWindow(id: CGWindowID, fallbackFrame: CGRect) {
        targetSurfaceLock.withLock { $0 = .window(id: id, fallbackFrame: fallbackFrame) }
    }

    public static func activeTargetBounds() -> CGRect {
        let target = targetSurfaceLock.withLock { $0 }
        switch target {
        case .display(let displayId):
            return CGDisplayBounds(displayId)
        case .window(let windowId, let fallbackFrame):
            return lookupLiveWindowFrame(windowId: windowId) ?? fallbackFrame
        }
    }

    private static func lookupLiveWindowFrame(windowId: CGWindowID) -> CGRect? {
        guard let list = CGWindowListCopyWindowInfo([.optionIncludingWindow], windowId) as? [[String: Any]],
              let first = list.first,
              let boundsDict = first[kCGWindowBounds as String] as? NSDictionary else {
            return nil
        }
        var rect = CGRect.zero
        guard CGRectMakeWithDictionaryRepresentation(boundsDict, &rect),
              rect.width >= 50, rect.height >= 50 else {
            return nil
        }
        return rect
    }

    public static func inject(_ payload: RemoteInputPayload) async -> Bool {
        guard PermissionChecker.isAccessibilityTrusted() else { return false }
        guard let handler = handlers[payload.kind] else { return false }
        return await handler(payload)
    }

    /// Inspects macOS Accessibility focus (and cursor hit-test fallback) shortly after a click
    /// to determine whether the user tapped an editable text box / search bar / code editor.
    public static func inspectTextInputAfterClick(_ payload: RemoteInputPayload) async -> TextInputFocusPayload? {
        guard payload.kind == "click" || payload.kind == "double_click" else { return nil }
        guard PermissionChecker.isAccessibilityTrusted() else { return nil }

        // Allow target app (native, Chromium, or Electron) to process the click and update focus.
        try? await Task.sleep(for: .milliseconds(75))

        let pt = displayPoint(xNorm: payload.xNorm, yNorm: payload.yNorm)
        return await MainActor.run {
            detectFocusedOrHitTextInput(at: pt)
        }
    }

    /// Pure classification helper tested by unit tests.
    public static func isEditableElement(
        role: String?,
        subrole: String?,
        editableAttr: Bool?,
        valueSettable: Bool,
        selectedTextSettable: Bool
    ) -> Bool {
        if let role, editableRoles.contains(role) { return true }
        if let subrole, editableSubroles.contains(subrole) { return true }
        if editableAttr == true { return true }
        if let role, nonTextRoles.contains(role) { return false }
        return selectedTextSettable || (valueSettable && role == "AXWebArea")
    }

    public static func displayPoint(
        xNorm: Double?,
        yNorm: Double?,
        bounds: CGRect? = nil
    ) -> CGPoint {
        let targetBounds = bounds ?? activeTargetBounds()
        let nx = min(1.0, max(0.0, xNorm ?? 0.5))
        let ny = min(1.0, max(0.0, yNorm ?? 0.5))
        return CGPoint(
            x: targetBounds.origin.x + nx * targetBounds.size.width,
            y: targetBounds.origin.y + ny * targetBounds.size.height
        )
    }

    /// Splits Unicode text into per-character UTF-16 code-unit arrays so surrogate pairs (emoji, CJK ext) stay intact.
    public static func utf16Chunks(for text: String) -> [[UniChar]] {
        text.map { Array($0.utf16) }.filter { !$0.isEmpty }
    }

    // MARK: - Accessibility Text-Input Detection

    @MainActor
    private static func detectFocusedOrHitTextInput(at point: CGPoint) -> TextInputFocusPayload {
        var candidates: [AXUIElement] = []

        if let frontPid = NSWorkspace.shared.frontmostApplication?.processIdentifier {
            let appEl = AXUIElementCreateApplication(frontPid)
            enableManualAccessibilityIfNeeded(appEl, pid: frontPid)
            if let appFocused = copyElementAttribute(appEl, kAXFocusedUIElementAttribute as CFString) {
                candidates.append(appFocused)
            }
            var hit: AXUIElement?
            if AXUIElementCopyElementAtPosition(appEl, Float(point.x), Float(point.y), &hit) == .success,
               let hitEl = hit {
                candidates.append(hitEl)
            }
        }

        let systemWide = AXUIElementCreateSystemWide()
        if let sysFocused = copyElementAttribute(systemWide, kAXFocusedUIElementAttribute as CFString) {
            candidates.append(sysFocused)
        }

        var lastSeenRole: String?
        for candidate in candidates {
            if let match = inspectElementAndAncestors(candidate, maxHops: 3) {
                if match.isTextInput {
                    return match
                }
                if lastSeenRole == nil {
                    lastSeenRole = match.role
                }
            }
        }
        return TextInputFocusPayload(isTextInput: false, role: lastSeenRole, hint: nil)
    }

    private static func enableManualAccessibilityIfNeeded(_ appEl: AXUIElement, pid: pid_t) {
        let shouldSet = manualAxPidsLock.withLock { pids -> Bool in
            if pids.contains(pid) { return false }
            pids.insert(pid)
            return true
        }
        if shouldSet {
            AXUIElementSetAttributeValue(appEl, "AXManualAccessibility" as CFString, kCFBooleanTrue)
        }
    }

    private static func inspectElementAndAncestors(_ start: AXUIElement, maxHops: Int) -> TextInputFocusPayload? {
        var current: AXUIElement? = start
        var firstRole: String?

        for _ in 0...maxHops {
            guard let el = current else { break }
            let role = copyStringAttribute(el, kAXRoleAttribute as CFString)
            let subrole = copyStringAttribute(el, kAXSubroleAttribute as CFString)
            let editableAttr = copyBoolAttribute(el, "AXEditable" as CFString)
            let valueSettable = isAttributeSettable(el, kAXValueAttribute as CFString)
            let selectedTextSettable = isAttributeSettable(el, kAXSelectedTextAttribute as CFString)

            if firstRole == nil { firstRole = role }

            if isEditableElement(
                role: role,
                subrole: subrole,
                editableAttr: editableAttr,
                valueSettable: valueSettable,
                selectedTextSettable: selectedTextSettable
            ) {
                let hint = extractInputHint(el)
                return TextInputFocusPayload(isTextInput: true, role: role, hint: hint)
            }
            current = copyElementAttribute(el, kAXParentAttribute as CFString)
        }
        return TextInputFocusPayload(isTextInput: false, role: firstRole, hint: nil)
    }

    private static func extractInputHint(_ el: AXUIElement) -> String? {
        let attrs: [CFString] = [
            kAXPlaceholderValueAttribute as CFString,
            kAXDescriptionAttribute as CFString,
            kAXTitleAttribute as CFString
        ]
        for attr in attrs {
            if let raw = copyStringAttribute(el, attr)?.trimmingCharacters(in: .whitespacesAndNewlines),
               !raw.isEmpty {
                return String(raw.prefix(40))
            }
        }
        return nil
    }

    private static func copyElementAttribute(_ el: AXUIElement, _ attr: CFString) -> AXUIElement? {
        var value: CFTypeRef?
        guard AXUIElementCopyAttributeValue(el, attr, &value) == .success, let value else { return nil }
        guard CFGetTypeID(value) == AXUIElementGetTypeID() else { return nil }
        return unsafeDowncast(value, to: AXUIElement.self)
    }

    private static func copyStringAttribute(_ el: AXUIElement, _ attr: CFString) -> String? {
        var value: CFTypeRef?
        guard AXUIElementCopyAttributeValue(el, attr, &value) == .success else { return nil }
        return value as? String
    }

    private static func copyBoolAttribute(_ el: AXUIElement, _ attr: CFString) -> Bool? {
        var value: CFTypeRef?
        guard AXUIElementCopyAttributeValue(el, attr, &value) == .success else { return nil }
        return (value as? NSNumber)?.boolValue
    }

    private static func isAttributeSettable(_ el: AXUIElement, _ attr: CFString) -> Bool {
        var settable = DarwinBoolean(false)
        guard AXUIElementIsAttributeSettable(el, attr, &settable) == .success else { return false }
        return settable.boolValue
    }

    // MARK: - Pointer & Keyboard CGEvent Injection

    private static func handlePointerMove(_ p: RemoteInputPayload) -> Bool {
        let pt = displayPoint(xNorm: p.xNorm, yNorm: p.yNorm)
        guard let event = CGEvent(mouseEventSource: nil, mouseType: .mouseMoved, mouseCursorPosition: pt, mouseButton: .left) else {
            return false
        }
        event.post(tap: .cghidEventTap)
        return true
    }

    private static func handleLeftClick(_ p: RemoteInputPayload, clickCount: Int64) -> Bool {
        let pt = displayPoint(xNorm: p.xNorm, yNorm: p.yNorm)
        guard let down = CGEvent(mouseEventSource: nil, mouseType: .leftMouseDown, mouseCursorPosition: pt, mouseButton: .left),
              let up = CGEvent(mouseEventSource: nil, mouseType: .leftMouseUp, mouseCursorPosition: pt, mouseButton: .left) else {
            return false
        }
        down.setIntegerValueField(.mouseEventClickState, value: clickCount)
        up.setIntegerValueField(.mouseEventClickState, value: clickCount)
        down.post(tap: .cghidEventTap)
        up.post(tap: .cghidEventTap)
        return true
    }

    private static func handleRightClick(_ p: RemoteInputPayload) -> Bool {
        let pt = displayPoint(xNorm: p.xNorm, yNorm: p.yNorm)
        guard let down = CGEvent(mouseEventSource: nil, mouseType: .rightMouseDown, mouseCursorPosition: pt, mouseButton: .right),
              let up = CGEvent(mouseEventSource: nil, mouseType: .rightMouseUp, mouseCursorPosition: pt, mouseButton: .right) else {
            return false
        }
        down.post(tap: .cghidEventTap)
        up.post(tap: .cghidEventTap)
        return true
    }

    private static func handleMouseButton(_ p: RemoteInputPayload, type: CGEventType, button: CGMouseButton) -> Bool {
        let pt = displayPoint(xNorm: p.xNorm, yNorm: p.yNorm)
        guard let event = CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: pt, mouseButton: button) else {
            return false
        }
        event.post(tap: .cghidEventTap)
        return true
    }

    private static func handleScroll(_ p: RemoteInputPayload) -> Bool {
        let dy = Int32((p.dy ?? 0).rounded())
        let dx = Int32((p.dx ?? 0).rounded())
        guard let event = CGEvent(
            scrollWheelEvent2Source: nil,
            units: .pixel,
            wheelCount: 2,
            wheel1: dy,
            wheel2: dx,
            wheel3: 0
        ) else { return false }
        event.post(tap: .cghidEventTap)
        return true
    }

    private static func handleUnicodeText(_ p: RemoteInputPayload) -> Bool {
        guard let text = p.text, !text.isEmpty,
              let source = CGEventSource(stateID: .hidSystemState) else { return false }
        for var units in utf16Chunks(for: text) {
            guard let down = CGEvent(keyboardEventSource: source, virtualKey: 0, keyDown: true),
                  let up = CGEvent(keyboardEventSource: source, virtualKey: 0, keyDown: false) else { continue }
            let len = units.count
            units.withUnsafeMutableBufferPointer { buf in
                guard let base = buf.baseAddress else { return }
                down.keyboardSetUnicodeString(stringLength: len, unicodeString: base)
                up.keyboardSetUnicodeString(stringLength: len, unicodeString: base)
            }
            down.post(tap: .cghidEventTap)
            up.post(tap: .cghidEventTap)
        }
        return true
    }

    private static func handleKey(_ p: RemoteInputPayload) async -> Bool {
        guard let key = p.key else { return false }
        let res = await KeystrokeInjector.send(KeystrokeSpec(key: key, modifiers: p.modifiers ?? []))
        return res.ok
    }
}

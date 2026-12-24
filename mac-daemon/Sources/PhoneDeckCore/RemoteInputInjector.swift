import CoreGraphics
import Foundation
import os

/// Translates normalized phone touch/trackpad/keyboard gestures into native macOS CGEvents.
public enum RemoteInputInjector {
    private typealias InputHandler = @Sendable (RemoteInputPayload) async -> Bool
    private static let activeDisplayLock = OSAllocatedUnfairLock<CGDirectDisplayID>(initialState: CGMainDisplayID())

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
        activeDisplayLock.withLock { $0 = displayId }
    }

    public static func activeDisplayId() -> CGDirectDisplayID {
        activeDisplayLock.withLock { $0 }
    }

    public static func inject(_ payload: RemoteInputPayload) async -> Bool {
        guard PermissionChecker.isAccessibilityTrusted() else { return false }
        guard let handler = handlers[payload.kind] else { return false }
        return await handler(payload)
    }

    public static func displayPoint(
        xNorm: Double?,
        yNorm: Double?,
        bounds: CGRect? = nil
    ) -> CGPoint {
        let targetBounds = bounds ?? CGDisplayBounds(activeDisplayId())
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

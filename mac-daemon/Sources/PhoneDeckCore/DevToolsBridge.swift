import AppKit
import Darwin
import Foundation

/// Safe async subprocess helper without blocking Swift concurrency cooperative threads.
public enum ProcessRunner {
    public static func run(executable: String, arguments: [String]) async -> (ok: Bool, output: String, error: String) {
        await withCheckedContinuation { continuation in
            let process = Process()
            process.executableURL = URL(fileURLWithPath: executable)
            process.arguments = arguments

            let outPipe = Pipe()
            let errPipe = Pipe()
            process.standardOutput = outPipe
            process.standardError = errPipe

            process.terminationHandler = { proc in
                let outData = outPipe.fileHandleForReading.readDataToEndOfFile()
                let errData = errPipe.fileHandleForReading.readDataToEndOfFile()
                let outStr = String(data: outData, encoding: .utf8) ?? ""
                let errStr = String(data: errData, encoding: .utf8) ?? ""
                continuation.resume(returning: (proc.terminationStatus == 0, outStr, errStr))
            }

            do {
                try process.run()
            } catch {
                continuation.resume(returning: (false, "", error.localizedDescription))
            }
        }
    }
}

/// Developer workflow utilities: live port discovery/kill, iOS Simulator toggle, screenshots, shell commands.
public enum DevToolsBridge {
    private static let excludedPorts: Set<Int> = [7742]

    public static func listListeningPorts() async -> [ListeningPort] {
        let result = await ProcessRunner.run(
            executable: "/usr/sbin/lsof",
            arguments: ["-nP", "-iTCP", "-sTCP:LISTEN", "-Fpcn"]
        )
        guard result.ok || !result.output.isEmpty else { return [] }
        return parseLsofOutput(result.output)
    }

    /// Parses machine-readable `lsof -Fpcn` records cleanly and deduplicates by (pid, port).
    public static func parseLsofOutput(_ raw: String) -> [ListeningPort] {
        var currentPid: Int32?
        var currentCmd = "unknown"
        var seen = Set<String>()
        var ports: [ListeningPort] = []

        for line in raw.split(separator: "\n") {
            guard let prefix = line.first else { continue }
            let value = String(line.dropFirst())
            switch prefix {
            case "p":
                currentPid = Int32(value)
            case "c":
                currentCmd = value
            case "n":
                guard let pid = currentPid,
                      let parsed = parseEndpoint(value),
                      !excludedPorts.contains(parsed.port) else { continue }
                let dedupeKey = "\(pid):\(parsed.port)"
                if seen.insert(dedupeKey).inserted {
                    ports.append(ListeningPort(pid: pid, process: currentCmd, port: parsed.port, address: parsed.address))
                }
            default:
                continue
            }
        }

        return ports.sorted { lhs, rhs in
            if lhs.port != rhs.port { return lhs.port < rhs.port }
            return lhs.pid < rhs.pid
        }
    }

    public static func killPort(pid: Int32, port: Int, force: Bool) -> (ok: Bool, message: String) {
        guard pid > 1, pid != getpid() else {
            return (false, "Refused to kill protected PID \(pid)")
        }
        let sig: Int32 = force ? SIGKILL : SIGTERM
        let status = kill(pid, sig)
        if status == 0 {
            return (true, "Killed :\(port) (PID \(pid))")
        }
        let err = String(cString: strerror(errno))
        return (false, "Failed to kill PID \(pid): \(err)")
    }

    @MainActor
    public static func toggleSimulator() -> (ok: Bool, message: String, isActive: Bool) {
        let bundleId = "com.apple.iphonesimulator"
        if let app = NSRunningApplication.runningApplications(withBundleIdentifier: bundleId).first {
            if app.isActive {
                app.hide()
                return (true, "Simulator hidden", false)
            }
            app.activate()
            return (true, "Simulator focused", true)
        }
        let simURL = URL(fileURLWithPath: "/Applications/Xcode.app/Contents/Developer/Applications/Simulator.app")
        guard FileManager.default.fileExists(atPath: simURL.path) else {
            return (false, "Simulator.app not found", false)
        }
        NSWorkspace.shared.openApplication(at: simURL, configuration: NSWorkspace.OpenConfiguration())
        return (true, "Launching Simulator", true)
    }

    public static func takeScreenshot() async -> (ok: Bool, message: String) {
        let desktop = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Desktop")
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        let fileName = "PhoneDeck-\(formatter.string(from: Date())).png"
        let fileURL = desktop.appendingPathComponent(fileName)

        let fileRes = await ProcessRunner.run(executable: "/usr/sbin/screencapture", arguments: ["-x", fileURL.path])
        guard fileRes.ok else {
            return (false, "Grant Screen Recording permission for screenshots")
        }
        if let img = NSImage(contentsOf: fileURL) {
            await MainActor.run {
                let pb = NSPasteboard.general
                pb.clearContents()
                pb.writeObjects([img])
            }
        }
        return (true, "Saved \(fileName) + clipboard")
    }

    public static func runShellCommand(_ command: String) async -> (ok: Bool, message: String) {
        let res = await ProcessRunner.run(executable: "/bin/zsh", arguments: ["-lc", command])
        if res.ok {
            let trimmed = res.output.trimmingCharacters(in: .whitespacesAndNewlines)
            return (true, trimmed.isEmpty ? "Command completed" : String(trimmed.prefix(48)))
        }
        let err = res.error.trimmingCharacters(in: .whitespacesAndNewlines)
        return (false, err.isEmpty ? "Command failed" : String(err.prefix(48)))
    }

    public static func runInteractiveShell(
        requestId: String,
        command: String,
        openInTerminal: Bool
    ) async -> ShellOutputPayload {
        let start = ContinuousClock.now
        let trimmed = command.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return ShellOutputPayload(requestId: requestId, command: trimmed, exitCode: 1, output: "Empty command", durationMs: 0)
        }

        if openInTerminal {
            let escaped = trimmed
                .replacingOccurrences(of: "\\", with: "\\\\")
                .replacingOccurrences(of: "\"", with: "\\\"")
            let script = """
            tell application "Terminal"
                activate
                do script "\(escaped)"
            end tell
            """
            let res = await BrowserBridge.runRawAppleScript(script)
            let elapsed = elapsedMs(since: start)
            return ShellOutputPayload(
                requestId: requestId,
                command: trimmed,
                exitCode: res.ok ? 0 : 1,
                output: res.ok ? "Launched in Mac Terminal.app:\n$ \(trimmed)" : res.message,
                durationMs: elapsed
            )
        }

        let res = await ProcessRunner.run(executable: "/bin/zsh", arguments: ["-lc", trimmed])
        let elapsed = elapsedMs(since: start)
        let combined: String
        if res.error.isEmpty {
            combined = res.output
        } else if res.output.isEmpty {
            combined = res.error
        } else {
            combined = res.output + "\n" + res.error
        }
        let clipped = combined.count > 12_000 ? String(combined.prefix(12_000)) + "\n… [truncated]" : combined
        let finalOut = clipped.trimmingCharacters(in: .whitespacesAndNewlines)
        return ShellOutputPayload(
            requestId: requestId,
            command: trimmed,
            exitCode: res.ok ? 0 : 1,
            output: finalOut.isEmpty ? "(no output)" : finalOut,
            durationMs: elapsed
        )
    }

    private static func elapsedMs(since start: ContinuousClock.Instant) -> Int {
        let d = ContinuousClock.now - start
        return max(0, Int((Double(d.components.seconds) * 1000.0 + Double(d.components.attoseconds) / 1e15).rounded()))
    }

    private static func parseEndpoint(_ endpoint: String) -> (address: String, port: Int)? {
        guard let lastColon = endpoint.lastIndex(of: ":") else { return nil }
        let portStr = String(endpoint[endpoint.index(after: lastColon)...])
        guard let port = Int(portStr), port > 0 else { return nil }
        let address = String(endpoint[..<lastColon])
            .replacingOccurrences(of: "[", with: "")
            .replacingOccurrences(of: "]", with: "")
        return (address, port)
    }
}

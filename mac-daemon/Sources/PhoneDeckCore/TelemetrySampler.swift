import Darwin
import Foundation
import IOKit
import IOKit.ps

/// Static Apple Silicon hardware description discovered once at startup.
public struct HostHardwareInfo: Sendable, Equatable {
    public let hostName: String
    public let chipName: String
    public let pCoreCount: Int
    public let eCoreCount: Int
    public let totalRamBytes: UInt64

    public static func current() -> HostHardwareInfo {
        let host = Host.current().localizedName ?? ProcessInfo.processInfo.hostName
        let chip = sysctlString("machdep.cpu.brand_string") ?? "Apple Silicon"
        let pCores = Int(sysctlUInt64("hw.perflevel0.physicalcpu") ?? 0)
        let eCores = Int(sysctlUInt64("hw.perflevel1.physicalcpu") ?? 0)
        let totalMem = sysctlUInt64("hw.memsize") ?? ProcessInfo.processInfo.physicalMemory
        return HostHardwareInfo(
            hostName: host,
            chipName: chip,
            pCoreCount: pCores,
            eCoreCount: eCores,
            totalRamBytes: totalMem
        )
    }

    /// Detects the active non-loopback LAN IPv4 address (preferring Wi-Fi `en0`).
    public static func detectLocalIPv4() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var fallback: String?
        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            defer { ptr = current.pointee.ifa_next }
            guard let addr = current.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) else { continue }
            let name = String(cString: current.pointee.ifa_name)
            var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            let ok = getnameinfo(addr, socklen_t(addr.pointee.sa_len), &hostname, socklen_t(hostname.count), nil, 0, NI_NUMERICHOST)
            guard ok == 0 else { continue }
            let ip = String(decoding: hostname.prefix { $0 != 0 }.map { UInt8(bitPattern: $0) }, as: UTF8.self)
            guard !ip.hasPrefix("127."), !ip.hasPrefix("169.254.") else { continue }
            if name == "en0" { return ip }
            if fallback == nil { fallback = ip }
        }
        return fallback
    }
}

private struct CoreTicks: Sendable {
    let active: UInt64
    let total: UInt64
}

/// Rootless Apple Silicon telemetry sampler using Mach kernel & IOKit APIs.
public actor TelemetrySampler {
    public nonisolated let hardware: HostHardwareInfo
    private var previousTicks: [CoreTicks] = []
    private var cachedBattery: (percent: Int, charging: Bool, watts: Double, minutesLeft: Int) = (100, true, 0, -1)
    private var lastBatterySampleTime: ContinuousClock.Instant?

    public init(hardware: HostHardwareInfo = .current()) {
        self.hardware = hardware
        self.previousTicks = Self.readCoreTicks()
    }

    public func sample() -> TelemetryPayload {
        let (totalCpu, pLoads, eLoads) = sampleCPU()
        let (ramUsed, ramPressure) = sampleMemory()
        let gpuPct = sampleGPUUtilization()
        let battery = sampleBattery()
        let thermal = mapThermalState(ProcessInfo.processInfo.thermalState)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        return TelemetryPayload(
            cpuTotalPct: round1(totalCpu),
            pCoreLoads: pLoads.map(round1),
            eCoreLoads: eLoads.map(round1),
            ramUsedBytes: ramUsed,
            ramTotalBytes: hardware.totalRamBytes,
            ramPressure: ramPressure,
            gpuUtilPct: round1(gpuPct),
            batteryPct: battery.percent,
            batteryCharging: battery.charging,
            batteryWatts: round1(battery.watts),
            batteryMinutesLeft: battery.minutesLeft,
            thermalState: thermal,
            tsMs: nowMs
        )
    }

    private func sampleCPU() -> (Double, [Double], [Double]) {
        let current = Self.readCoreTicks()
        defer { previousTicks = current }

        guard !current.isEmpty, current.count == previousTicks.count else {
            return (0, Array(repeating: 0, count: hardware.pCoreCount), Array(repeating: 0, count: hardware.eCoreCount))
        }

        let perCore: [Double] = zip(previousTicks, current).map { prev, cur in
            let deltaTotal = cur.total &- prev.total
            guard deltaTotal > 0 else { return 0 }
            let deltaActive = cur.active &- prev.active
            return min(100.0, max(0.0, (Double(deltaActive) / Double(deltaTotal)) * 100.0))
        }

        let total = perCore.reduce(0, +) / Double(perCore.count)
        let (pLoads, eLoads) = splitCoreLoads(perCore)
        return (total, pLoads, eLoads)
    }

    private func splitCoreLoads(_ perCore: [Double]) -> ([Double], [Double]) {
        let eCount = hardware.eCoreCount
        let pCount = hardware.pCoreCount
        guard eCount > 0, pCount > 0, perCore.count >= eCount + pCount else {
            return (perCore, [])
        }
        // On Apple Silicon macOS, Mach core indices list Efficiency cores first, then Performance cores.
        let eLoads = Array(perCore[0..<eCount])
        let pLoads = Array(perCore[eCount..<(eCount + pCount)])
        return (pLoads, eLoads)
    }

    private static func readCoreTicks() -> [CoreTicks] {
        var cpuCount: natural_t = 0
        var cpuInfoPtr: processor_info_array_t?
        var numCpuInfo: mach_msg_type_number_t = 0

        let result = host_processor_info(
            mach_host_self(),
            PROCESSOR_CPU_LOAD_INFO,
            &cpuCount,
            &cpuInfoPtr,
            &numCpuInfo
        )
        guard result == KERN_SUCCESS, let info = cpuInfoPtr else { return [] }
        defer {
            let byteCount = vm_size_t(numCpuInfo) * vm_size_t(MemoryLayout<integer_t>.stride)
            vm_deallocate(mach_task_self_, vm_address_t(bitPattern: info), byteCount)
        }

        let stride = Int(CPU_STATE_MAX)
        var ticks: [CoreTicks] = []
        ticks.reserveCapacity(Int(cpuCount))
        for core in 0..<Int(cpuCount) {
            let base = core * stride
            let user = UInt64(info[base + Int(CPU_STATE_USER)])
            let system = UInt64(info[base + Int(CPU_STATE_SYSTEM)])
            let nice = UInt64(info[base + Int(CPU_STATE_NICE)])
            let idle = UInt64(info[base + Int(CPU_STATE_IDLE)])
            let active = user &+ system &+ nice
            ticks.append(CoreTicks(active: active, total: active &+ idle))
        }
        return ticks
    }

    private func sampleMemory() -> (UInt64, RamPressure) {
        var vmStats = vm_statistics64()
        var count = mach_msg_type_number_t(MemoryLayout<vm_statistics64_data_t>.size / MemoryLayout<integer_t>.size)
        let hostPort = mach_host_self()
        let status = withUnsafeMutablePointer(to: &vmStats) { ptr in
            ptr.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                host_statistics64(hostPort, HOST_VM_INFO64, $0, &count)
            }
        }
        guard status == KERN_SUCCESS else { return (0, .normal) }

        var pageSize: vm_size_t = 0
        host_page_size(hostPort, &pageSize)
        let page = UInt64(pageSize)

        // Activity Monitor-aligned used memory: internal (app) + wired + compressed - purgeable
        let internalPages = UInt64(vmStats.internal_page_count)
        let purgeable = UInt64(vmStats.purgeable_count)
        let appPages = internalPages > purgeable ? (internalPages - purgeable) : 0
        let wiredPages = UInt64(vmStats.wire_count)
        let compressedPages = UInt64(vmStats.compressor_page_count)
        let used = min(hardware.totalRamBytes, (appPages + wiredPages + compressedPages) * page)

        let pressure = readRamPressure()
        return (used, pressure)
    }

    private func readRamPressure() -> RamPressure {
        guard let level = sysctlUInt64("kern.memorystatus_vm_pressure_level") else { return .normal }
        switch level {
        case 4...: return .critical
        case 2...3: return .warn
        default: return .normal
        }
    }

    private func sampleGPUUtilization() -> Double {
        var iterator: io_iterator_t = 0
        guard IOServiceGetMatchingServices(kIOMainPortDefault, IOServiceMatching("IOAccelerator"), &iterator) == KERN_SUCCESS else {
            return 0
        }
        defer { IOObjectRelease(iterator) }

        var service = IOIteratorNext(iterator)
        while service != 0 {
            defer { IOObjectRelease(service) }
            if let prop = IORegistryEntryCreateCFProperty(service, "PerformanceStatistics" as CFString, kCFAllocatorDefault, 0)?.takeRetainedValue(),
               let perf = prop as? [String: Any] {
                if let util = perf["Device Utilization %"] as? NSNumber {
                    return min(100.0, max(0.0, util.doubleValue))
                }
                if let util = perf["Renderer Utilization %"] as? NSNumber {
                    return min(100.0, max(0.0, util.doubleValue))
                }
            }
            service = IOIteratorNext(iterator)
        }
        return 0
    }

    private func sampleBattery() -> (percent: Int, charging: Bool, watts: Double, minutesLeft: Int) {
        let now = ContinuousClock.now
        if let last = lastBatterySampleTime, now - last < .seconds(2) {
            return cachedBattery
        }
        let powerSource = readPowerSourceInfo()
        let watts = readSmartBatteryWatts()
        cachedBattery = (powerSource.percent, powerSource.charging, watts, powerSource.minutesLeft)
        lastBatterySampleTime = now
        return cachedBattery
    }

    private func readPowerSourceInfo() -> (percent: Int, charging: Bool, minutesLeft: Int) {
        guard let snapshot = IOPSCopyPowerSourcesInfo()?.takeRetainedValue(),
              let list = IOPSCopyPowerSourcesList(snapshot)?.takeRetainedValue() as? [CFTypeRef],
              let first = list.first,
              let desc = IOPSGetPowerSourceDescription(snapshot, first)?.takeUnretainedValue() as? [String: Any] else {
            return (100, true, -1)
        }

        let capacity = desc[kIOPSCurrentCapacityKey] as? Int ?? 100
        let maxCap = max(1, desc[kIOPSMaxCapacityKey] as? Int ?? 100)
        let percent = min(100, max(0, Int((Double(capacity) / Double(maxCap)) * 100.0)))
        let isCharging = (desc[kIOPSIsChargingKey] as? Bool) ?? false
        let timeEmpty = desc[kIOPSTimeToEmptyKey] as? Int ?? -1
        let timeFull = desc[kIOPSTimeToFullChargeKey] as? Int ?? -1
        let minutes = isCharging ? timeFull : timeEmpty
        return (percent, isCharging, minutes)
    }

    private func readSmartBatteryWatts() -> Double {
        let service = IOServiceGetMatchingService(kIOMainPortDefault, IOServiceMatching("AppleSmartBattery"))
        guard service != 0 else { return 0 }
        defer { IOObjectRelease(service) }

        guard let props = readIORegistryProperties(service) else { return 0 }
        let voltageMv = (props["Voltage"] as? NSNumber)?.doubleValue ?? 0
        let ampMa = (props["InstantAmperage"] as? NSNumber)?.doubleValue
            ?? (props["Amperage"] as? NSNumber)?.doubleValue
            ?? 0
        return abs(voltageMv * ampMa) / 1_000_000.0
    }

    private func readIORegistryProperties(_ service: io_registry_entry_t) -> [String: Any]? {
        var unmanaged: Unmanaged<CFMutableDictionary>?
        guard IORegistryEntryCreateCFProperties(service, &unmanaged, kCFAllocatorDefault, 0) == KERN_SUCCESS,
              let dict = unmanaged?.takeRetainedValue() as? [String: Any] else {
            return nil
        }
        return dict
    }
}

private func mapThermalState(_ state: ProcessInfo.ThermalState) -> ThermalLevel {
    switch state {
    case .nominal: return .nominal
    case .fair: return .fair
    case .serious: return .serious
    case .critical: return .critical
    @unknown default: return .nominal
    }
}

private func round1(_ value: Double) -> Double {
    (value * 10.0).rounded() / 10.0
}

private func sysctlString(_ name: String) -> String? {
    var size: Int = 0
    guard sysctlbyname(name, nil, &size, nil, 0) == 0, size > 0 else { return nil }
    var buffer = [CChar](repeating: 0, count: size)
    guard sysctlbyname(name, &buffer, &size, nil, 0) == 0 else { return nil }
    return String(decoding: buffer.prefix { $0 != 0 }.map { UInt8(bitPattern: $0) }, as: UTF8.self)
}

private func sysctlUInt64(_ name: String) -> UInt64? {
    var value: UInt64 = 0
    var size = MemoryLayout<UInt64>.size
    if sysctlbyname(name, &value, &size, nil, 0) == 0 {
        return value
    }
    var int32Value: UInt32 = 0
    var size32 = MemoryLayout<UInt32>.size
    if sysctlbyname(name, &int32Value, &size32, nil, 0) == 0 {
        return UInt64(int32Value)
    }
    return nil
}

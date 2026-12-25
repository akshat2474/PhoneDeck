import Foundation
import Network
import Observation

public struct DiscoveredMacEndpoint: Identifiable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let endpoint: NWEndpoint
    public let resolvedHost: String?
    public let resolvedPort: UInt16?

    public init(
        id: String,
        name: String,
        endpoint: NWEndpoint,
        resolvedHost: String? = nil,
        resolvedPort: UInt16? = nil
    ) {
        self.id = id
        self.name = name
        self.endpoint = endpoint
        self.resolvedHost = resolvedHost
        self.resolvedPort = resolvedPort
    }

    public static func == (lhs: DiscoveredMacEndpoint, rhs: DiscoveredMacEndpoint) -> Bool {
        lhs.id == rhs.id
            && lhs.name == rhs.name
            && lhs.resolvedHost == rhs.resolvedHost
            && lhs.resolvedPort == rhs.resolvedPort
    }
}

/// Discovers PhoneDeck Macs advertised via Bonjour (`_phonedeck._tcp`) over local Wi-Fi or USB Ethernet
/// and resolves each service to its host & port for `wss://` URL endpoint creation.
@Observable
@MainActor
public final class BonjourDiscovery {
    public private(set) var discovered: [DiscoveredMacEndpoint] = []
    private var browser: NWBrowser?
    private var resolvers: [String: BonjourServiceResolver] = [:]
    private let queue = DispatchQueue(label: "com.phonedeck.ios.bonjour")

    public init() {}

    public func start() {
        stop()
        let browser = Self.makeAndStartBrowser(queue: queue) { [weak self] rawServices in
            Task { @MainActor [weak self] in
                self?.applyDiscoveredServices(rawServices)
            }
        }
        self.browser = browser
    }

    public func stop() {
        browser?.cancel()
        browser = nil
        for resolver in resolvers.values { resolver.stop() }
        resolvers.removeAll()
    }

    private func applyDiscoveredServices(_ services: [(name: String, type: String, domain: String, endpoint: NWEndpoint)]) {
        let existingById = Dictionary(uniqueKeysWithValues: discovered.map { ($0.id, $0) })
        let activeIds = Set(services.map { $0.name.lowercased() })
        for (id, resolver) in resolvers where !activeIds.contains(id) {
            resolver.stop()
            resolvers.removeValue(forKey: id)
        }

        discovered = services.map { svc in
            let id = svc.name.lowercased()
            let prev = existingById[id]
            if resolvers[id] == nil {
                let resolver = BonjourServiceResolver(name: svc.name, type: svc.type, domain: svc.domain) { [weak self] host, port in
                    Task { @MainActor [weak self] in
                        self?.updateResolved(id: id, host: host, port: port)
                    }
                }
                resolvers[id] = resolver
                resolver.start()
            }
            return DiscoveredMacEndpoint(
                id: id,
                name: svc.name,
                endpoint: svc.endpoint,
                resolvedHost: prev?.resolvedHost,
                resolvedPort: prev?.resolvedPort
            )
        }
    }

    private func updateResolved(id: String, host: String, port: UInt16) {
        guard let idx = discovered.firstIndex(where: { $0.id == id }) else { return }
        let cur = discovered[idx]
        discovered[idx] = DiscoveredMacEndpoint(
            id: cur.id,
            name: cur.name,
            endpoint: cur.endpoint,
            resolvedHost: host,
            resolvedPort: port
        )
    }

    private nonisolated static func makeAndStartBrowser(
        queue: DispatchQueue,
        onUpdate: @escaping @Sendable ([(name: String, type: String, domain: String, endpoint: NWEndpoint)]) -> Void
    ) -> NWBrowser {
        let descriptor = NWBrowser.Descriptor.bonjour(type: "_phonedeck._tcp", domain: nil)
        let params = NWParameters.tcp
        params.includePeerToPeer = true
        let browser = NWBrowser(for: descriptor, using: params)
        browser.browseResultsChangedHandler = { results, _ in
            let list: [(name: String, type: String, domain: String, endpoint: NWEndpoint)] = results.compactMap { result in
                if case .service(let name, let type, let domain, _) = result.endpoint {
                    return (name: name, type: type, domain: domain, endpoint: result.endpoint)
                }
                return nil
            }.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
            onUpdate(list)
        }
        browser.start(queue: queue)
        return browser
    }
}

/// Resolves a Bonjour `_phonedeck._tcp` service to its `.local` hostname and TCP port.
@MainActor
private final class BonjourServiceResolver: NSObject, NetServiceDelegate {
    private let service: NetService
    private let onResolved: @Sendable (String, UInt16) -> Void

    init(name: String, type: String, domain: String, onResolved: @escaping @Sendable (String, UInt16) -> Void) {
        self.service = NetService(domain: domain, type: type, name: name)
        self.onResolved = onResolved
        super.init()
        self.service.delegate = self
    }

    func start() {
        service.resolve(withTimeout: 6.0)
    }

    func stop() {
        service.stop()
        service.delegate = nil
    }

    nonisolated func netServiceDidResolveAddress(_ sender: NetService) {
        let rawHost = sender.hostName?.trimmingCharacters(in: CharacterSet(charactersIn: ".")) ?? ""
        let port = sender.port
        guard !rawHost.isEmpty, port > 0, port <= Int(UInt16.max) else { return }
        onResolved(rawHost, UInt16(port))
    }
}

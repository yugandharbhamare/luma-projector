import Foundation

/// Finds the AirPlay receiver that runs on the projector itself, by its address. Another screen with a similar name is
/// never chosen.
final class Receivers: NSObject, NetServiceBrowserDelegate, NetServiceDelegate {
    private var services: [NetService] = []

    /// Its name, as Screen Mirroring shows it. Call it from a background thread.
    static func name(at address: String, seconds: TimeInterval = 5) -> String? {
        guard !address.isEmpty else { return nil }
        let finder = Receivers(), browser = NetServiceBrowser()
        browser.delegate = finder
        browser.schedule(in: .current, forMode: .default)
        browser.searchForServices(ofType: "_airplay._tcp.", inDomain: "local.")
        defer {
            browser.stop()
            finder.services.forEach { $0.stop() }
        }
        let end = Date().addingTimeInterval(seconds)
        while Date() < end {
            RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.1))
            if let found = finder.services.first(where: { $0.addresses?.contains { Self.text($0) == address } ?? false }) { return found.name }
        }
        return nil
    }

    func netServiceBrowser(_ browser: NetServiceBrowser, didFind service: NetService, moreComing: Bool) {
        services.append(service)
        service.delegate = self
        service.schedule(in: .current, forMode: .default)
        service.resolve(withTimeout: 5)
    }

    private static func text(_ address: Data) -> String {
        var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
        let result = address.withUnsafeBytes {
            getnameinfo($0.bindMemory(to: sockaddr.self).baseAddress, socklen_t(address.count), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST)
        }
        return result == 0 ? String(cString: host) : ""
    }
}

import AppKit

/// What macOS itself says about AirPlay screens. Needs no permission.
struct AirPlayDisplay: Equatable {
    enum Mode: String { case mirror, extend }
    let name: String
    let id: CGDirectDisplayID?
    let mode: Mode
    let resolution: String?
}

enum Displays {
    /// system_profiler names AirPlay screens also while they mirror, which NSScreen does not.
    static func airPlay() -> [AirPlayDisplay] {
        let task = Process(), output = Pipe()
        task.executableURL = URL(fileURLWithPath: "/usr/sbin/system_profiler")
        task.arguments = ["SPDisplaysDataType", "-json"]
        task.standardOutput = output
        task.standardError = FileHandle.nullDevice
        guard (try? task.run()) != nil else { return [] }
        let data = output.fileHandleForReading.readDataToEndOfFile()
        task.waitUntilExit()
        return parse(data)
    }

    static func parse(_ data: Data) -> [AirPlayDisplay] {
        let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        let cards = root?["SPDisplaysDataType"] as? [[String: Any]] ?? []
        return cards.flatMap { $0["spdisplays_ndrvs"] as? [[String: Any]] ?? [] }.compactMap { screen in
            guard screen["spdisplays_connection_type"] as? String == "spdisplays_airplay",
                  let name = screen["_name"] as? String else { return nil }
            return AirPlayDisplay(
                name: name,
                id: (screen["_spdisplays_displayID"] as? String).flatMap { UInt32($0, radix: 16) },
                mode: screen["spdisplays_mirror"] as? String == "spdisplays_on" ? .mirror : .extend,
                resolution: screen["_spdisplays_resolution"] as? String)
        }
    }

    static func online() -> [CGDirectDisplayID] {
        var count: UInt32 = 0
        CGGetOnlineDisplayList(0, nil, &count)
        var ids = [CGDirectDisplayID](repeating: 0, count: Int(count))
        CGGetOnlineDisplayList(count, &ids, &count)
        return Array(ids.prefix(Int(count)))
    }

    /// Changes only how the given AirPlay screen relates to the Mac's own one.
    static func set(_ mode: AirPlayDisplay.Mode, for display: AirPlayDisplay) -> Bool {
        guard let id = display.id, online().contains(id),
              let own = online().first(where: { CGDisplayIsBuiltin($0) != 0 }) ?? online().first(where: { $0 != id })
        else { return false }
        var config: CGDisplayConfigRef?
        guard CGBeginDisplayConfiguration(&config) == .success else { return false }
        switch mode {
        case .mirror:
            CGConfigureDisplayMirrorOfDisplay(config, id, own)
        case .extend:
            // Either of the two can be the copy.
            if CGDisplayMirrorsDisplay(id) != kCGNullDirectDisplay { CGConfigureDisplayMirrorOfDisplay(config, id, kCGNullDirectDisplay) }
            if CGDisplayMirrorsDisplay(own) == id { CGConfigureDisplayMirrorOfDisplay(config, own, kCGNullDirectDisplay) }
        }
        return CGCompleteDisplayConfiguration(config, .forSession) == .success
    }

    static func locked() -> Bool {
        (CGSessionCopyCurrentDictionary() as? [String: Any])?["CGSSessionScreenIsLocked"] as? Bool ?? false
    }
}

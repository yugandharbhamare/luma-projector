import AppKit

/// Starts and stops showing this Mac on one receiver, the projector's own. Every call says what macOS reports afterwards.
/// The tick beside the receiver in System Settings decides what a press does, because a press on a running cast ends it.
/// The list of displays alone is not enough: macOS can stream to a receiver that it does not list. Use it from one queue.
final class Caster {
    /// Luma waits 18 seconds for an answer. The rest is for closing Settings and for the way back.
    static let answerSeconds: TimeInterval = 14
    /// macOS goes on connecting by itself after the press. Up to a minute was seen when the projector answered slowly.
    private static let connectSeconds: TimeInterval = 90
    /// The projector can be missing from macOS's list for 45 seconds. A stop is tried again for this long.
    private static let stopSeconds: TimeInterval = 120

    /// The projector's address, to see the connection itself. macOS lists no display while it asks the user what to show.
    var address = ""

    /// What macOS was told to connect to, until it appears or `until` has passed.
    private struct Pending {
        let receiver: String
        let mode: AirPlayDisplay.Mode
        let until: Date
        /// A stop came first, so the connection has to be ended once it appears.
        var unwanted = false
        /// The stop has also taken the press back, so a new start has to press again.
        var takenBack = false
        /// When the stop may be tried again.
        var next = Date()
    }
    private var pending: Pending?

    func current(_ receiver: String) -> AirPlayDisplay? {
        Displays.airPlay().first { $0.name == receiver }
    }

    /// Without a mode, a cast that is already running stays as it is, and a new one mirrors.
    func start(_ receiver: String, _ wanted: AirPlayDisplay.Mode?, by deadline: Date = Date() + answerSeconds) throws -> AirPlayDisplay {
        try checkUsable()
        let all = Displays.airPlay()
        if let shown = all.first(where: { $0.name == receiver }) {
            pending = nil
            return try change(shown, to: wanted ?? shown.mode)
        }
        if let other = all.first { throw CastError(code: "busy", message: "This Mac is already showing on \(other.name).") }
        let mode = wanted ?? .mirror
        try connect(receiver, mode, deadline)
        var shown: AirPlayDisplay?
        wait(deadline.timeIntervalSinceNow, every: 0.4) {
            shown = self.current(receiver)
            return shown != nil
        }
        guard let shown else {
            throw CastError(code: "still_connecting", message: "The Mac is still connecting to the projector, which can take up to a minute. Check casting in the status before you ask again. If nothing comes, look at the Mac: macOS may be asking what to show. Choose to mirror, and Set as Default.")
        }
        pending = nil
        return try change(shown, to: mode)
    }

    private func connect(_ receiver: String, _ mode: AirPlayDisplay.Mode, _ deadline: Date) throws {
        // The tick can come 30 seconds after the press, so until then only this knows that a second press would end it.
        if let old = pending, isPending(receiver), !old.takenBack {
            pending = Pending(receiver: receiver, mode: mode, until: old.until)
            return
        }
        if try !SettingsPane.set(receiver, on: true, by: deadline) {
            // Connected by hand a moment ago, or stuck without a picture. Only the second is begun again.
            if wait(3, every: 0.4, until: { self.current(receiver) != nil }) { return }
            try SettingsPane.set(receiver, on: false, by: deadline)
            Thread.sleep(forTimeInterval: 1.5)
            try SettingsPane.set(receiver, on: true, by: deadline)
        }
        pending = Pending(receiver: receiver, mode: mode, until: Date() + Self.connectSeconds)
    }

    private func change(_ shown: AirPlayDisplay, to mode: AirPlayDisplay.Mode) throws -> AirPlayDisplay {
        if shown.mode == mode { return shown }
        // The Displays page crashed once when the displays changed under it.
        SettingsPane.quitIfOpenedHere()
        guard Displays.set(mode, for: shown) else {
            throw CastError(code: "mode_refused", message: "The Mac is on the projector, but macOS refused to change between mirroring and a second display.")
        }
        var display = shown
        wait(4, every: 0.4) {
            display = self.current(shown.name) ?? display
            return display.mode == mode
        }
        if display.mode != mode {
            throw CastError(code: "mode_refused", message: "The Mac is on the projector, but still as a \(display.mode == .mirror ? "mirror" : "second display").")
        }
        return display
    }

    /// Also ends a connection that is still coming up. `follow` has to be called afterwards until it is done.
    func stop(_ receiver: String) throws {
        let connecting = isPending(receiver) && pending?.takenBack != true
        let shown = current(receiver) != nil
        // Stays in force until the cast is seen to be gone, whatever fails below.
        let until = max(pending?.until ?? Date(), shown || linked() ? Date() + Self.stopSeconds : Date())
        pending = Pending(receiver: receiver, mode: .mirror, until: until, unwanted: true, next: Date() + 8)
        try checkUsable()
        let pressed: Bool
        do {
            pressed = try SettingsPane.set(receiver, on: false, by: Date() + 10)
        } catch let error as CastError {
            if !shown && !connecting && !linked() {
                pending = nil
                return
            }
            throw CastError(code: "still_stopping", message: error.message + " Luma Mac keeps trying to end it for two minutes.")
        }
        if !wait(8, every: 0.4, until: { self.current(receiver) == nil }) {
            throw CastError(code: "still_stopping", message: "The Mac is still showing on the projector. Luma Mac keeps trying to end it for two minutes.")
        }
        if shown {
            pending = nil
        } else if pressed {
            pending?.takenBack = true
        } else if connecting {
            throw CastError(code: "still_stopping", message: "The Mac was still connecting to the projector. Luma Mac ends that connection as soon as it appears.")
        }
    }

    /// Looks after a connection that comes up late: ends it after a stop, or gives it the mode that was asked for.
    /// Returns whether to call again in a moment.
    func follow() -> Bool {
        guard let late = pending else { return false }
        let shown = current(late.receiver)
        if !late.unwanted {
            if let shown {
                pending = nil
                _ = try? change(shown, to: late.mode)
            }
        } else if (shown != nil || linked()) && Date() >= late.next {
            let pressed = try? SettingsPane.set(late.receiver, on: false, by: Date() + 10)
            pending?.next = Date() + 8
            if pressed == true && shown != nil && wait(5, every: 0.4, until: { self.current(late.receiver) == nil }) { pending = nil }
        }
        if !isPending(late.receiver) { pending = nil }
        return pending != nil
    }

    /// Whether this Mac holds a cast connection to the projector. EShare uses these ports only while something is cast.
    func linked() -> Bool {
        guard !address.isEmpty else { return false }
        let task = Process(), output = Pipe()
        task.executableURL = URL(fileURLWithPath: "/usr/sbin/netstat")
        task.arguments = ["-anp", "tcp"]
        task.standardOutput = output
        task.standardError = FileHandle.nullDevice
        guard (try? task.run()) != nil else { return false }
        let text = String(decoding: output.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
        task.waitUntilExit()
        let ends = [51020, 51030, 51040].map { "\(address).\($0)" }
        return text.split(separator: "\n").contains { line in
            let fields = line.split(separator: " ")
            return fields.last == "ESTABLISHED" && fields.count > 4 && ends.contains(String(fields[4]))
        }
    }

    private func isPending(_ receiver: String) -> Bool {
        pending.map { $0.receiver == receiver && $0.until > Date() } ?? false
    }

    private func checkUsable() throws {
        if Displays.locked() { throw CastError(code: "mac_locked", message: "The Mac is locked. Unlock it and try again.") }
        if !AXIsProcessTrusted() {
            throw CastError(code: "permission_missing", message: "Luma Mac needs Accessibility: System Settings, Privacy & Security, Accessibility.")
        }
    }
}

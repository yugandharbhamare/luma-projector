import AppKit
import ServiceManagement

/// A small menu in the menu bar. It shows what is going on, and the user can stop or forbid casting there at any time.
@MainActor
final class App: NSObject, NSApplicationDelegate, NSMenuDelegate {
    private let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
    private let link = Link()
    private let work = Work()

    func applicationDidFinishLaunching(_ notification: Notification) {
        let menu = NSMenu()
        menu.delegate = self
        menu.autoenablesItems = false
        item.menu = menu
        link.state = { [work] in work.state() }
        link.run = { [work] in work.run($0, at: $1) }
        link.changed = { _ in Task { @MainActor in self.showIcon() } }
        work.changed = { Task { @MainActor in self.showIcon() } }
        showIcon()
        link.start()
        // The Mac's network is new after sleep, so an old question would wait for nothing.
        NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { self.link.stop(); self.link.start() }
        }
        work.look()
        if link.saved == nil { add() }
    }

    private func showIcon() {
        let casting = work.casting != nil
        item.button?.image = NSImage(systemSymbolName: casting ? "videoprojector.fill" : "videoprojector", accessibilityDescription: "Luma Mac")
        item.button?.appearsDisabled = !link.connected
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        func line(_ title: String, _ action: Selector? = nil, on: Bool = false) {
            let entry = NSMenuItem(title: title, action: action, keyEquivalent: "")
            entry.target = self
            entry.isEnabled = action != nil
            entry.state = on ? .on : .off
            menu.addItem(entry)
        }
        line(link.saved == nil ? "Not added to a projector" : link.connected ? "Connected to the projector" : "The projector does not answer")
        if let mode = work.casting { line(mode == .mirror ? "Mirroring this Mac" : "Second display") }
        if !AXIsProcessTrusted() { line("Allow Accessibility…", #selector(allow)) }
        menu.addItem(.separator())
        if work.casting != nil { line("Stop casting", #selector(stopCasting)) }
        line("Let Claude and ChatGPT cast this Mac", #selector(toggleAllowed), on: work.allowed)
        line("Open at login", #selector(toggleLogin), on: SMAppService.mainApp.status == .enabled)
        menu.addItem(.separator())
        line(link.saved == nil ? "Add to projector…" : "Add again…", #selector(add))
        if link.saved != nil { line("Forget the projector", #selector(forget)) }
        line("Quit", #selector(quit))
    }

    @objc private func add() {
        let question = NSAlert()
        question.messageText = "Add this Mac to your projector"
        question.informativeText = "On the projector, open Connections in Luma. Type the six digits it shows."
        let field = NSTextField(frame: NSRect(x: 0, y: 0, width: 160, height: 26))
        field.placeholderString = "123 456"
        question.accessoryView = field
        question.addButton(withTitle: "Add")
        question.addButton(withTitle: "Not now")
        question.window.initialFirstResponder = field
        NSApp.activate(ignoringOtherApps: true)
        guard question.runModal() == .alertFirstButtonReturn else { return }
        let code = field.stringValue.filter(\.isNumber)
        guard code.count == 6 else { return tell("That code does not have six digits.") }
        Task {
            do {
                try await link.add(code: code, name: Host.current().localizedName ?? "MacBook")
                try? SMAppService.mainApp.register()
                tell("This Mac is added.", "Next, on the projector: open Connections, then Added connections, choose Claude or ChatGPT, and switch on Casting your Mac. Luma Mac now also opens at login. You can change that in its menu.")
            } catch {
                tell("This Mac was not added.", (error as? LinkError)?.message ?? "Could not reach the projector. Check that both are on the same Wi-Fi, and that Luma Mac is allowed under System Settings, Privacy & Security, Local Network.")
            }
        }
    }

    private func tell(_ title: String, _ more: String = "") {
        let message = NSAlert()
        message.messageText = title
        message.informativeText = more
        NSApp.activate(ignoringOtherApps: true)
        message.runModal()
    }

    @objc private func allow() {
        let key = kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String
        _ = AXIsProcessTrustedWithOptions([key: true] as CFDictionary)
    }

    @objc private func toggleAllowed() { work.allowed.toggle() }

    @objc private func toggleLogin() {
        do {
            if SMAppService.mainApp.status == .enabled { try SMAppService.mainApp.unregister() } else { try SMAppService.mainApp.register() }
        } catch {
            tell("macOS did not change this.", error.localizedDescription)
        }
    }

    @objc private func stopCasting() { work.stopFromMenu() }
    @objc private func forget() { link.forget(); showIcon() }
    @objc private func quit() { NSApp.terminate(nil) }
}

/// Does the casting, one thing at a time, away from the menu.
final class Work: @unchecked Sendable {
    private let queue = DispatchQueue(label: "dev.luma.mac.cast")
    private let lock = NSLock()
    private let caster = Caster()
    private var receiver = UserDefaults.standard.string(forKey: "receiver") ?? ""
    private var lastMode = AirPlayDisplay.Mode.mirror
    private var shown: AirPlayDisplay.Mode?
    var changed: () -> Void = {}

    var allowed: Bool {
        get { UserDefaults.standard.object(forKey: "allowed") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "allowed") }
    }

    var casting: AirPlayDisplay.Mode? { lock.withLock { shown } }

    /// Reads macOS's own list, so a cast that was started or lost by hand counts too.
    func look() {
        let name = lock.withLock { receiver }
        // Asking macOS for names takes a while, and one screen alone needs no name.
        let now = name.isEmpty || Displays.online().count < 2 ? nil : caster.current(name)?.mode
        lock.withLock { shown = now }
        changed()
    }

    func state() -> [String: Any] {
        look()
        return ["allowed": allowed, "trusted": AXIsProcessTrusted(), "locked": Displays.locked(), "casting": casting?.rawValue ?? ""]
    }

    func run(_ command: Link.Command, at projector: String) -> [String: Any] {
        queue.sync {
            var said: [String: Any] = [:]
            do {
                if !allowed { throw CastError(code: "refused_on_mac", message: "Casting by chat is switched off in the Luma Mac menu on the Mac.") }
                try carryOut(command, projector)
            } catch let error as CastError {
                said = ["error": error.code, "message": error.message]
            } catch {
                said = ["error": "failed", "message": "Something went wrong on the Mac."]
            }
            look()
            said["casting"] = casting?.rawValue ?? ""
            return said
        }
    }

    private func carryOut(_ command: Link.Command, _ projector: String) throws {
        let deadline = Date() + Caster.answerSeconds
        defer { follow() }
        // The receiver is sometimes not announced for some seconds, such as after a stop. The one last found at this very
        // address is still the projector's own, because the address changes when the projector restarts.
        caster.address = projector
        let known = !receiver.isEmpty && UserDefaults.standard.string(forKey: "receiverAddress") == projector
        if let found = Receivers.name(at: projector, seconds: known ? 2 : 5) {
            lock.withLock { receiver = found }
            UserDefaults.standard.set(found, forKey: "receiver")
            UserDefaults.standard.set(projector, forKey: "receiverAddress")
        } else if !known && (command.action != "stop" || receiver.isEmpty) {
            throw CastError(code: "receiver_not_found", message: "The Mac does not find the projector's AirPlay receiver on this Wi-Fi.")
        }
        switch command.action {
        case "start":
            lastMode = try caster.start(receiver, command.mode, by: deadline).mode
        case "stop":
            try caster.stop(receiver)
        case "reconnect":
            let mode = command.mode ?? caster.current(receiver)?.mode ?? lastMode
            // One that is still coming up is what the user wants.
            if caster.current(receiver) != nil || caster.linked() { try caster.stop(receiver) }
            lastMode = try caster.start(receiver, mode, by: deadline).mode
        default:
            throw CastError(code: "unsupported", message: "This version of Luma Mac does not know that command.")
        }
    }

    func stopFromMenu() {
        queue.async {
            try? self.caster.stop(self.receiver)
            self.look()
            self.follow()
        }
    }

    /// Runs on `queue`, between commands. A new start calls it off.
    private func follow() {
        queue.asyncAfter(deadline: .now() + 2) {
            if self.caster.follow() { self.follow() } else { self.look() }
        }
    }
}

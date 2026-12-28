// Drives System Settings > Displays > Add (+), because macOS has no function for starting AirPlay mirroring and does not
// let other apps press Control Center. The method comes from airplay-screen, https://github.com/drumandbytes/airplay-screen,
// Copyright (c) 2026 Drumandbytes OÜ, MIT License. See mac/LICENSE-airplay-screen.
import AppKit
import ApplicationServices

struct CastError: Error {
    let code: String
    let message: String
}

/// One visit to the Displays page. It parks the window at the screen's edge and puts everything back in `close`.
/// Use it from one background thread.
final class SettingsPane {
    private static let bundle = "com.apple.systempreferences"
    /// How long macOS may take to see the receiver. Its announcement on the network can come several seconds late.
    private static let searchSeconds: TimeInterval = 14
    private let previous = NSWorkspace.shared.frontmostApplication
    private var parked: [(window: AXUIElement, from: CGPoint)] = []
    private var app: AXUIElement!

    private static var process: NSRunningApplication? {
        NSRunningApplication.runningApplications(withBundleIdentifier: bundle).first
    }

    /// Connects or disconnects the receiver with exactly this name. Returns false when it already was as asked, by its tick.
    @discardableResult
    static func set(_ receiver: String, on: Bool, by deadline: Date = .distantFuture) throws -> Bool {
        guard AXIsProcessTrusted() else {
            throw CastError(code: "permission_missing", message: "Luma Mac is not allowed under Accessibility on the Mac.")
        }
        var pane = SettingsPane()
        defer { pane.close() }
        do {
            try pane.open()
        } catch let error as CastError where error.code == "mac_settings_changed" && deadline > Date() {
            // After a crash of the Displays page only a new start of Settings brings it back.
            pane.close()
            quit()
            pane = SettingsPane()
            try pane.open()
        }
        // Luma has stopped waiting, and a cast must not start long after it was asked for.
        if deadline < Date() { throw CastError(code: "too_slow", message: "System Settings on the Mac took too long to open. Try again.") }
        return try pane.choose(receiver, on: on, for: min(searchSeconds, deadline.timeIntervalSinceNow))
    }

    private static var openedHere = false

    /// Closes System Settings, unless the user had it open or is using it now.
    static func quitIfOpenedHere() {
        if openedHere && process?.isActive == false { quit() }
    }

    private static func quit() {
        guard let running = process else { return }
        running.terminate()
        wait(3) { running.isTerminated }
        openedHere = false
    }

    private func open() throws {
        if Self.process == nil { Self.openedHere = true }
        if let running = Self.process, !running.isHidden {
            running.hide()
            wait(1) { running.isHidden }
        }
        let opened = DispatchSemaphore(value: 0)
        let how = NSWorkspace.OpenConfiguration()
        how.activates = false
        how.hides = true
        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.Displays-Settings.extension")!, configuration: how) { _, _ in
            opened.signal()
        }
        _ = opened.wait(timeout: .now() + 10)
        // A cold start of System Settings can take 10 seconds.
        let ready = wait(10) {
            guard let process = Self.process else { return false }
            if !process.isHidden { process.hide() }
            self.app = AXUIElementCreateApplication(process.processIdentifier)
            self.park()
            return !self.parked.isEmpty && self.isParked()
        }
        // It looks for receivers only while it is the active app.
        Self.process?.activate()
        let shown = ready && wait(6) {
            self.park() // Showing the app can put its window back.
            return self.isDisplaysPage()
        }
        if !shown { throw CastError(code: "mac_settings_changed", message: "The Displays page did not open on the Mac.") }
    }

    private func choose(_ receiver: String, on: Bool, for seconds: TimeInterval) throws -> Bool {
        var matches = 0, pressed = false, already = false
        lookInMenu(for: seconds) { menu in
            var items = entries(of: menu).filter { $0.title == receiver && $0.enabled }
            if items.count > 1 { items = items.filter(\.isScreen) }
            matches = items.count
            if matches == 1 && items[0].mark.isEmpty != on {
                already = true
                closeMenu()
            } else if matches == 1 {
                let result = AXUIElementPerformAction(items[0].element, kAXPressAction as CFString)
                pressed = result == .success || result == .cannotComplete
            }
            if matches > 1 { closeMenu() }
            return pressed || already || matches > 1
        }
        if pressed || already { return pressed }
        if matches > 1 { throw CastError(code: "ambiguous", message: "The Mac sees more than one screen called \(receiver).") }
        throw CastError(code: "receiver_not_found", message: on ? "The Mac does not find the projector as an AirPlay screen."
            : "The Mac does not list the projector right now, so Luma Mac could not check that nothing is showing.")
    }

    /// The menu's contents are fixed when it opens, so it is opened again until `done` has seen what it needs.
    /// Then the menu is left to `done`, because a cancel right after pressing an entry could undo the press.
    /// The Add button itself is on the page only while macOS sees at least one screen, which can take several seconds.
    private func lookInMenu(for seconds: TimeInterval, until done: (AXUIElement) -> Bool) {
        let end = Date().addingTimeInterval(seconds)
        repeat {
            park()
            if let add = addButton(), let menu = openMenu(add) {
                if done(menu) { return }
                closeMenu()
                Self.process?.activate()
                Thread.sleep(forTimeInterval: 0.3)
            }
            Thread.sleep(forTimeInterval: 0.2)
        } while Date() < end
    }

    private func openMenu(_ add: AXUIElement) -> AXUIElement? {
        // Pressing a menu button returns only when its menu closes, so the wait is cut short.
        AXUIElementSetMessagingTimeout(add, 0.3)
        AXUIElementPerformAction(add, kAXPressAction as CFString)
        AXUIElementSetMessagingTimeout(add, 3)
        var menu: AXUIElement?
        wait(1) {
            menu = find(add) { role($0) == kAXMenuRole }
            return menu != nil
        }
        return menu
    }

    @discardableResult
    private func closeMenu() -> Bool {
        wait(1) {
            // Asked from the button, because a closed menu still answers for itself.
            guard let add = addButton(), let menu = find(add, { role($0) == kAXMenuRole }) else { return true }
            AXUIElementPerformAction(menu, kAXCancelAction as CFString)
            return false
        }
    }

    private struct Entry {
        let element: AXUIElement
        let title: String
        let section: String
        let enabled: Bool
        let mark: String
        let id: String
        /// Other sections, such as "Link keyboard and mouse to", can hold the same name for another Mac or iPad.
        var isScreen: Bool { id == "airplayvideo" }
    }

    /// Without the headings, which look like entries but only name the section below them.
    private func entries(of menu: AXUIElement) -> [Entry] {
        var section = "", found: [Entry] = []
        for item in children(menu) where role(item) == kAXMenuItemRole && !title(item).isEmpty {
            let id = attribute(item, kAXIdentifierAttribute) as? String ?? ""
            if id == "_popUpItemAction:" {
                section = title(item)
            } else {
                found.append(Entry(element: item, title: title(item), section: section, enabled: isEnabled(item),
                                   mark: attribute(item, kAXMenuItemMarkCharAttribute) as? String ?? "", id: id))
            }
        }
        return found
    }

    /// Settings stays open and hidden. Without its window it would later ignore a click in the Dock.
    private func close() {
        if let process = Self.process {
            process.hide()
            Thread.sleep(forTimeInterval: 0.1)
            for (window, from) in parked { move(window, to: from) }
        }
        previous?.activate()
    }

    private func addButton() -> AXUIElement? {
        // macOS 26 gives it no title, only the description of the settings beside it. It is the one menu button on the page
        // itself. Back and Forward are menu buttons too, but in the toolbar.
        for window in attribute(app, kAXWindowsAttribute) as? [AXUIElement] ?? [] {
            for part in children(window) where role(part) != kAXToolbarRole {
                if let add = find(part, { role($0) == kAXMenuButtonRole }) { return add }
            }
        }
        return nil
    }

    private func isDisplaysPage() -> Bool {
        find(app) { ["resolutionSection", "sidecarSection"].contains(attribute($0, kAXIdentifierAttribute) as? String) } != nil
    }

    // MARK: Parking the window

    private func corner() -> CGPoint {
        // Accessibility counts from the top left of the main screen, like CGDisplayBounds.
        let all = Displays.online().map(CGDisplayBounds).reduce(CGRect.null) { $0.union($1) }
        return CGPoint(x: all.maxX - 1, y: all.maxY - 1)
    }

    private func park() {
        let corner = corner()
        for window in attribute(app, kAXWindowsAttribute) as? [AXUIElement] ?? [] {
            if !parked.contains(where: { CFEqual($0.window, window) }), var from = position(window) {
                let main = CGDisplayBounds(CGMainDisplayID())
                // Left in the corner by an earlier visit that was cut short.
                if from.x > corner.x - 100 || from.y > corner.y - 100 { from = CGPoint(x: main.midX - 370, y: max(40, main.midY - 310)) }
                parked.append((window, from))
            }
            move(window, to: corner)
        }
    }

    private func isParked() -> Bool {
        let limit = corner().x - 60
        return (attribute(app, kAXWindowsAttribute) as? [AXUIElement] ?? []).allSatisfy { (position($0)?.x ?? 0) >= limit }
    }

    private func move(_ window: AXUIElement, to point: CGPoint) {
        var point = point
        if let value = AXValueCreate(.cgPoint, &point) { AXUIElementSetAttributeValue(window, kAXPositionAttribute as CFString, value) }
    }

    private func position(_ window: AXUIElement) -> CGPoint? {
        guard let value = attribute(window, kAXPositionAttribute) else { return nil }
        var point = CGPoint.zero
        return AXValueGetValue(value as! AXValue, .cgPoint, &point) ? point : nil
    }

    // MARK: Reading the page

    private func attribute(_ element: AXUIElement, _ name: String) -> AnyObject? {
        var value: CFTypeRef?
        return AXUIElementCopyAttributeValue(element, name as CFString, &value) == .success ? value as AnyObject? : nil
    }

    private func children(_ element: AXUIElement) -> [AXUIElement] { attribute(element, kAXChildrenAttribute) as? [AXUIElement] ?? [] }
    private func role(_ element: AXUIElement) -> String { attribute(element, kAXRoleAttribute) as? String ?? "" }
    private func title(_ element: AXUIElement) -> String { attribute(element, kAXTitleAttribute) as? String ?? "" }
    private func isEnabled(_ element: AXUIElement) -> Bool { attribute(element, kAXEnabledAttribute) as? Bool ?? false }

    private func find(_ element: AXUIElement, depth: Int = 0, _ matches: (AXUIElement) -> Bool) -> AXUIElement? {
        if depth > 18 { return nil }
        if matches(element) { return element }
        for child in children(element) {
            if let found = find(child, depth: depth + 1, matches) { return found }
        }
        return nil
    }

    #if TESTING
    /// The page as text, to see what a new macOS version calls things.
    static func describe() throws -> String {
        let pane = SettingsPane()
        defer { pane.close() }
        var lines: [String] = []
        // The page is most interesting when something on it was not found.
        do { try pane.open() } catch let error as CastError { lines.append("\(error.code): \(error.message)") }
        guard pane.app != nil else { return lines.joined(separator: "\n") }
        lines.append(pane.text(pane.app))
        return lines.joined(separator: "\n")
    }

    /// Opens the list of screens as `press` does, reads it and closes it again. Nothing in it is ever pressed.
    static func menu(_ receiver: String, _ say: (String) -> Void) throws {
        let pane = SettingsPane()
        defer {
            pane.close()
            say("closed")
        }
        try pane.open()
        say("page open, button \(pane.addButton() == nil ? "not there yet" : "there")")
        var opened = 0, found = false, closed = true
        pane.lookInMenu(for: searchSeconds) { menu in
            opened += 1
            let entries = pane.entries(of: menu)
            found = entries.contains { $0.title == receiver && $0.enabled && $0.isScreen }
            say("menu \(opened), \(receiver) found=\(found)")
            for entry in entries {
                say("  [\(entry.section)] \"\(entry.title)\" enabled=\(entry.enabled) mark=\"\(entry.mark)\" id=\(entry.id)")
            }
            if found { closed = pane.closeMenu() }
            return found
        }
        say("menus opened=\(opened) found=\(found) closed=\(closed)")
    }

    private func text(_ element: AXUIElement, depth: Int = 0) -> String {
        // The menu bar says nothing about the page.
        if depth > 18 || role(element) == kAXMenuBarRole { return "" }
        var line = String(repeating: "  ", count: depth) + "\(role(element)) \"\(title(element))\""
        for (label, name) in [("subrole", kAXSubroleAttribute), ("description", kAXDescriptionAttribute), ("id", kAXIdentifierAttribute),
                              ("value", kAXValueAttribute), ("help", kAXHelpAttribute), ("mark", kAXMenuItemMarkCharAttribute),
                              ("enabled", kAXEnabledAttribute)] {
            if let value = attribute(element, name), !"\(value)".isEmpty { line += " \(label)=\("\(value)".prefix(80))" }
        }
        return ([line] + children(element).map { text($0, depth: depth + 1) }.filter { !$0.isEmpty }).joined(separator: "\n")
    }
    #endif
}

@discardableResult
func wait(_ seconds: TimeInterval, every step: TimeInterval = 0.1, until done: () -> Bool) -> Bool {
    let end = Date().addingTimeInterval(seconds)
    while !done() {
        if Date() >= end { return false }
        Thread.sleep(forTimeInterval: step)
    }
    return true
}

#if TESTING
import AppKit

/// Runs one step and prints what happened. Only in test builds:
/// open -W -n --stdout out.txt build/Luma\ Mac.app --args test start EShare-1234
enum Testing {
    static func runIfAsked() {
        let arguments = Array(CommandLine.arguments.dropFirst())
        guard arguments.first == "test", arguments.count >= 2 else { return }
        let receiver = arguments.count > 2 ? arguments[2] : ""
        let app = NSApplication.shared
        app.setActivationPolicy(.accessory)
        DispatchQueue.global().async {
            let begin = Date(), caster = Caster()
            caster.address = arguments.count > 3 ? arguments[3] : ""
            func say(_ text: String) { print(String(format: "%.1f s: ", Date().timeIntervalSince(begin)) + text); fflush(stdout) }
            do {
                switch arguments[1] {
                case "ask":
                    let key = kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String
                    say("trusted=\(AXIsProcessTrustedWithOptions([key: true] as CFDictionary))")
                case "status": say("trusted=\(AXIsProcessTrusted()) locked=\(Displays.locked()) \(Displays.airPlay()) online=\(Displays.online()) linked=\(caster.linked())")
                case "find": say("receiver at \(receiver): \(Receivers.name(at: receiver) ?? "none")")
                case "describe": say(try SettingsPane.describe())
                case "menu": try SettingsPane.menu(receiver, say)
                case "start": say("\(try caster.start(receiver, .mirror))")
                case "extend": say("\(try caster.start(receiver, .extend))")
                case "stop": try caster.stop(receiver); say("stopped, now \(Displays.airPlay())")
                case "hurry":
                    // A stop that comes while macOS is still connecting.
                    do { say("\(try caster.start(receiver, .mirror, by: Date() + 1.5))") } catch let error as CastError { say(error.code) }
                    do { try caster.stop(receiver); say("stopped") } catch let error as CastError { say(error.code) }
                    while caster.follow() { Thread.sleep(forTimeInterval: 1) }
                    say("finished")
                    for _ in 0..<8 {
                        Thread.sleep(forTimeInterval: 4)
                        say("now \(Displays.airPlay())")
                    }
                case "long":
                    // Everything in one process, as the real app does it, so that it remembers what is still coming up.
                    func step(_ name: String, _ work: () throws -> Void) {
                        say(name)
                        do { try work() } catch let error as CastError { say("  \(error.code): \(error.message)") } catch { say("  \(error)") }
                        say("  \(Displays.airPlay()) linked=\(caster.linked())")
                    }
                    step("start") { _ = try caster.start(receiver, .mirror) }
                    step("start again") { _ = try caster.start(receiver, .mirror) }
                    Thread.sleep(forTimeInterval: 30)
                    step("extend") { _ = try caster.start(receiver, .extend) }
                    Thread.sleep(forTimeInterval: 90)
                    step("mirror") { _ = try caster.start(receiver, .mirror) }
                    step("stop") { try caster.stop(receiver) }
                    while caster.follow() { Thread.sleep(forTimeInterval: 2) }
                    step("start, 1 second") { _ = try caster.start(receiver, .mirror, by: Date() + 3) }
                    step("stop") { try caster.stop(receiver) }
                    step("start at once") { _ = try caster.start(receiver, .mirror) }
                    step("stop") { try caster.stop(receiver) }
                    while caster.follow() { Thread.sleep(forTimeInterval: 2) }
                    step("end") {}
                case "ticks":
                    // Does the tick already show while macOS is still connecting, and does it match the list of displays?
                    do { say("\(try caster.start(receiver, .mirror, by: Date() + 3))") } catch let error as CastError { say(error.code) }
                    for _ in 0..<6 {
                        try SettingsPane.menu(receiver, say)
                        say("displays \(Displays.airPlay())")
                    }
                default: say("unknown step")
                }
            } catch let error as CastError {
                say("\(error.code): \(error.message)")
            } catch {
                say("\(error)")
            }
            exit(0)
        }
        app.run()
    }
}
#endif

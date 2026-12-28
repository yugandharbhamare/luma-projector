import CryptoKit
import Foundation

struct LinkError: Error {
    let message: String
}

/// The one connection of this app: it asks Luma on the projector "anything to do?" and carries out cast commands.
/// Both sides sign every message with a key that never crossed the network. home/src/dev/luma/home/MacLink.java is the
/// other side, and says what adding does not protect against. Nothing can connect to this Mac.
@MainActor
final class Link {
    struct Saved: Codable, Sendable {
        let id: String
        let key: Data
    }

    struct Command {
        let id, action: String
        let mode: AirPlayDisplay.Mode?
    }

    /// Given on every question. Luma shows it in the projector's status.
    var state: @Sendable () -> [String: Any] = { [:] }
    /// Runs one command and returns what macOS says afterwards.
    var run: @Sendable (Command, _ projector: String) -> [String: Any] = { _, _ in [:] }
    var changed: (Bool) -> Void = { _ in }

    private nonisolated static let address = URL(string: "http://luma.local:8765")!
    private static let file = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appending(path: "Luma Mac/projector.json")

    private(set) var saved: Saved?
    private(set) var connected = false {
        didSet { if connected != oldValue { changed(connected) } }
    }
    private var task: Task<Void, Never>?
    /// Changes with every start, so a loop that is still ending cannot speak for the new one.
    private var turn = 0

    init() {
        saved = (try? Data(contentsOf: Self.file)).flatMap { try? JSONDecoder().decode(Saved.self, from: $0) }
    }

    // MARK: Adding this Mac

    /// Proves that the user reads the code on the projector, without sending it.
    func add(code: String, name: String) async throws {
        let own = P256.KeyAgreement.PrivateKey()
        let ours = own.publicKey.derRepresentation
        let hello = try await Self.send("mac/hello", ["public": ours.base64EncodedString()], seconds: 15).body
        guard let id = hello["id"] as? String, let theirs = (hello["public"] as? String).flatMap({ Data(base64Encoded: $0) }),
              let luma = try? P256.KeyAgreement.PublicKey(derRepresentation: theirs),
              let secret = try? own.sharedSecretFromKeyAgreement(with: luma) else { throw LinkError(message: "Luma gave an answer that this app does not understand.") }
        let key = secret.hkdfDerivedSymmetricKey(using: SHA256.self, salt: Data("luma-mac-1".utf8), sharedInfo: ours + theirs, outputByteCount: 32)
        let answer = try await Self.send("mac/pair", ["id": id, "name": name, "proof": Self.sign(key, "mac:" + code)], seconds: 15).body
        guard Self.check(answer["proof"], key, "luma:" + code) else { throw LinkError(message: "That was not your projector. Nothing was added.") }
        let new = Saved(id: id, key: key.withUnsafeBytes { Data($0) })
        let folder = Self.file.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        try JSONEncoder().encode(new).write(to: Self.file, options: .atomic)
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: Self.file.path)
        stop()
        saved = new
        start()
    }

    func forget() {
        stop()
        saved = nil
        try? FileManager.default.removeItem(at: Self.file)
    }

    // MARK: The open question

    func start() {
        guard task == nil, let saved else { return }
        turn += 1
        let now = turn, state = state, run = run
        task = Task.detached { [weak self] in
            var question = Question(id: saved.id, key: SymmetricKey(data: saved.key))
            var result: [String: Any]?
            var pause: UInt64 = 1
            while !Task.isCancelled {
                do {
                    let (answer, projector) = try await question.ask(state(), result)
                    result = nil
                    pause = 1
                    await self?.set(true, now)
                    if let command = answer["command"] as? [String: Any], let id = command["id"] as? String, let action = command["action"] as? String {
                        let mode = (command["mode"] as? String).flatMap(AirPlayDisplay.Mode.init)
                        var done = run(Command(id: id, action: action, mode: mode), projector)
                        done["id"] = id
                        result = done
                    }
                } catch {
                    // A result is not kept for later. Luma has stopped waiting for it by then.
                    result = nil
                    await self?.set(false, now)
                    try? await Task.sleep(nanoseconds: pause * 1_000_000_000)
                    pause = min(pause * 2, 30)
                }
            }
        }
    }

    private func set(_ connected: Bool, _ from: Int) {
        if from == turn && task != nil { self.connected = connected }
    }

    func stop() {
        task?.cancel()
        task = nil
        connected = false
    }

    /// One loop's side of the conversation.
    private struct Question {
        let id: String
        let key: SymmetricKey
        private var session = ""
        private var seq: Int64 = 0

        init(id: String, key: SymmetricKey) {
            self.id = id
            self.key = key
        }

        mutating func ask(_ state: [String: Any], _ result: [String: Any]?) async throws -> (answer: [String: Any], projector: String) {
            seq = max(seq + 1, Int64(Date().timeIntervalSince1970 * 1000))
            var message: [String: Any] = ["seq": seq, "session": session, "state": state]
            message["result"] = result
            let text = String(decoding: try JSONSerialization.data(withJSONObject: message), as: UTF8.self)
            // Luma answers within 12 seconds, and the projector's Wi-Fi can add a few.
            let (sealed, projector) = try await Link.send("mac/link", ["mac": id, "p": text, "s": Link.sign(key, "mac>" + text)], seconds: 25)
            guard let said = sealed["p"] as? String, Link.check(sealed["s"], key, "luma>" + said),
                  let answer = try JSONSerialization.jsonObject(with: Data(said.utf8)) as? [String: Any],
                  (answer["seq"] as? NSNumber)?.int64Value == seq else { throw LinkError(message: "This answer is not from your projector.") }
            let old = session
            session = answer["session"] as? String ?? ""
            // Luma ignored the result, because it has just started.
            return (old == session ? answer : [:], projector)
        }
    }

    private nonisolated static let http: URLSession = {
        let settings = URLSessionConfiguration.ephemeral
        settings.waitsForConnectivity = false
        settings.connectionProxyDictionary = [:]
        settings.timeoutIntervalForResource = 60
        return URLSession(configuration: settings, delegate: NoRedirects(), delegateQueue: nil)
    }()

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }

    /// Remembers the address that answered, to find the same machine among the AirPlay receivers.
    private final class Watcher: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
        private let lock = NSLock()
        private var found = ""
        var address: String { lock.withLock { found } }
        func urlSession(_ session: URLSession, task: URLSessionTask, didFinishCollecting metrics: URLSessionTaskMetrics) {
            guard let address = metrics.transactionMetrics.last?.remoteAddress else { return }
            lock.withLock { found = address }
        }
    }

    fileprivate nonisolated static func send(_ path: String, _ body: [String: Any], seconds: TimeInterval) async throws -> (body: [String: Any], projector: String) {
        var request = URLRequest(url: address.appending(path: path), timeoutInterval: seconds)
        request.httpMethod = "POST"
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let watcher = Watcher()
        let (data, response) = try await http.data(for: request, delegate: watcher)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard status == 200, let answer = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw LinkError(message: status == 404 ? "Luma on the projector needs version 0.26 or later." : String(decoding: data.prefix(200), as: UTF8.self))
        }
        return (answer, watcher.address)
    }

    nonisolated static func sign(_ key: SymmetricKey, _ text: String) -> String {
        Data(HMAC<SHA256>.authenticationCode(for: Data(text.utf8), using: key)).base64EncodedString()
    }

    fileprivate nonisolated static func check(_ signature: Any?, _ key: SymmetricKey, _ text: String) -> Bool {
        guard let given = (signature as? String).flatMap({ Data(base64Encoded: $0) }) else { return false }
        return HMAC<SHA256>.isValidAuthenticationCode(given, authenticating: Data(text.utf8), using: key)
    }
}

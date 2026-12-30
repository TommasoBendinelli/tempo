import Foundation

/// Tempo on the phone, through the agent API it shares with the Tempo chat (AgentCommands.kt), over the paired ADB
/// connection. The phone holds the calendar; nothing is kept here but copies to look at while it is away.
final class Phone {
    enum Failure: Error { case away, said(String) }

    private let serial = ProcessInfo.processInfo.environment["TEMPO_PHONE"] ?? "phone.example:5555"
    /// Side by side: most of an answer's second or two is the phone starting up for it. The page keeps the order of changes.
    private let queue = DispatchQueue(label: "phone", attributes: .concurrent)
    private let connecting = NSLock()
    private let lock = NSLock()
    private var _awaySince: Date?
    private var awaySince: Date? {
        get { lock.withLock { _awaySince } }
        set { lock.withLock { _awaySince = newValue } }
    }

    private let adbPath: String? = {
        let home = NSHomeDirectory()
        return [ProcessInfo.processInfo.environment["TEMPO_ADB"], home + "/Library/Android/sdk/platform-tools/adb",
                "/opt/homebrew/bin/adb", "/usr/local/bin/adb"]
            .compactMap { $0 }.first { FileManager.default.isExecutableFile(atPath: $0) }
    }()

    /// `patient`: the user asked for it, so the phone is tried even if it was away a moment ago.
    func call(_ method: String, _ arg: String, patient: Bool, done: @escaping (Result<String, Failure>) -> Void) {
        queue.async {
            if !patient, let since = self.awaySince, Date().timeIntervalSince(since) < 20 { return done(.failure(.away)) }
            let result = self.run(method, arg)
            if case .failure(.away) = result { self.awaySince = Date() } else { self.awaySince = nil }
            done(result)
        }
    }

    private func run(_ method: String, _ arg: String) -> Result<String, Failure> {
        let command = "content call --uri content://org.tbend.tempo.agent --method \(Phone.quote(method)) --arg \(Phone.quote(arg))\n"
        // Sent once only: a change whose answer got lost may have happened.
        guard connected() else { return .failure(.away) }
        guard let out = adb(["-s", serial, "shell", "-T", "sh"], input: command, limit: 25) else { return .failure(.away) }
        return Phone.parse(out)
    }

    /// One at a time, so that two questions do not cut each other's connection.
    private func connected() -> Bool {
        connecting.withLock {
            let ready = { self.adb(["-s", self.serial, "get-state"], limit: 6)?.trimmingCharacters(in: .whitespacesAndNewlines) == "device" }
            if ready() { return true }
            guard serial.contains(":") else { return false }
            // A connection left over from another network says "offline" until it is dropped.
            _ = adb(["disconnect", serial], limit: 4)
            _ = adb(["connect", serial], limit: 8)
            return ready()
        }
    }

    static func quote(_ text: String) -> String { "'" + text.replacingOccurrences(of: "'", with: "'\\''") + "'" }

    /// Android prints Result: Bundle[{ok=true, result={…}}], its keys in any order.
    static func parse(_ out: String) -> Result<String, Failure> {
        let text = out.trimmingCharacters(in: .whitespacesAndNewlines)
        guard text.hasPrefix("Result: Bundle[{"), text.hasSuffix("}]") else {
            return .failure(.said("Tempo on the phone gave no answer. Is it installed and up to date?"))
        }
        var body = String(text.dropFirst("Result: Bundle[{".count).dropLast(2))
        for ok in ["ok=true", "ok=false"] {
            if body.hasPrefix(ok + ", ") { body.removeFirst(ok.count + 2) } else if body.hasSuffix(", " + ok) { body.removeLast(ok.count + 2) } else { continue }
            if ok == "ok=true", body.hasPrefix("result=") { return .success(String(body.dropFirst(7))) }
            return .failure(.said(body.hasPrefix("error=") ? String(body.dropFirst(6)) : "It did not work"))
        }
        return .failure(.said("Tempo on the phone gave an answer this app does not know"))
    }

    /// nil: it could not run, failed or took longer than `limit` seconds.
    private func adb(_ arguments: [String], input: String? = nil, limit: Double) -> String? {
        guard let adbPath else { return nil }
        let process = Process(), out = Pipe(), stdin = Pipe()
        process.executableURL = URL(fileURLWithPath: adbPath)
        process.arguments = arguments
        process.standardOutput = out
        process.standardError = FileHandle.nullDevice
        process.standardInput = stdin
        guard (try? process.run()) != nil else { return nil }
        let timer = DispatchWorkItem { if process.isRunning { process.terminate() } }
        DispatchQueue.global().asyncAfter(deadline: .now() + limit, execute: timer)
        if let input { try? stdin.fileHandleForWriting.write(contentsOf: Data(input.utf8)) }
        try? stdin.fileHandleForWriting.close()
        let data = out.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        timer.cancel()
        return process.terminationStatus == 0 ? String(decoding: data, as: UTF8.self) : nil
    }
}

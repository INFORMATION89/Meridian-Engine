import Darwin
import Foundation

struct CommandRunner: Sendable {
    private static let readSize = 8192
    private static let pollInterval: TimeInterval = 0.025
    private static let terminationGrace: Duration = .milliseconds(250)

    let executable: URL
    // Keep the parent deadline longer than the CLI's default per-call timeout of 15 seconds.
    var timeout: Duration = .seconds(35)
    // A full forecast is much smaller. Overflow is an error, never truncated JSON.
    var limit = 256 * 1024

    func run(_ arguments: [String]) async throws -> (Data, Int32) {
        let cancelled = CancellationFlag()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                DispatchQueue.global(qos: .userInitiated).async {
                    continuation.resume(with: Result { try execute(arguments, cancelled: cancelled) })
                }
            }
        } onCancel: {
            cancelled.cancel()
        }
    }

    private func execute(_ arguments: [String], cancelled: CancellationFlag) throws -> (Data, Int32) {
        if cancelled.value { throw CancellationError() }
        let process = Process()
        let pipe = Pipe()
        process.executableURL = executable
        process.arguments = arguments
        process.standardOutput = pipe
        // The public JSON contract carries errors. Never retain raw diagnostics or query strings.
        process.standardError = FileHandle.nullDevice
        process.standardInput = FileHandle.nullDevice

        let reader = pipe.fileHandleForReading
        let descriptor = reader.fileDescriptor
        guard fcntl(descriptor, F_SETFL, O_NONBLOCK) != -1 else { throw PreviewError.unavailable }
        let deadline = ContinuousClock.now + timeout
        do { try process.run() } catch { throw PreviewError.unavailable }
        try? pipe.fileHandleForWriting.close()
        defer {
            if process.isRunning {
                process.terminate()
                // Give the bundled JVM a brief grace period before enforcing cancellation.
                let grace = ContinuousClock.now + Self.terminationGrace
                while process.isRunning && ContinuousClock.now < grace { Thread.sleep(forTimeInterval: 0.01) }
                if process.isRunning { kill(process.processIdentifier, SIGKILL) }
            }
            process.waitUntilExit()
            try? reader.close()
        }

        var output = Data()
        var bytes = [UInt8](repeating: 0, count: Self.readSize)
        while true {
            if cancelled.value { throw CancellationError() }
            if ContinuousClock.now >= deadline { throw PreviewError.timedOut }
            let count = bytes.withUnsafeMutableBytes { read(descriptor, $0.baseAddress, $0.count) }
            if count > 0 {
                guard output.count + count <= limit else { throw PreviewError.outputLimit }
                output.append(contentsOf: bytes.prefix(count))
            } else if count == 0 && !process.isRunning {
                return (output, process.terminationStatus)
            } else if count < 0 && errno != EAGAIN && errno != EINTR {
                throw PreviewError.invalidOutput
            } else {
                Thread.sleep(forTimeInterval: Self.pollInterval)
            }
        }
    }
}

private final class CancellationFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var cancelled = false
    var value: Bool { lock.withLock { cancelled } }

    func cancel() {
        lock.withLock { cancelled = true }
    }
}

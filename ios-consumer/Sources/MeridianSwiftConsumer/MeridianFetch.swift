import Foundation
@preconcurrency import MeridianShared

/// Errors the facade reports to Swift callers. Messages are never copied through.
public enum MeridianFetchError: Error, Equatable {
    /// The engine was closed before or during the request.
    case engineClosed
    /// Any other request-level failure.
    case failed
}

/// Holds the Kotlin handle so the Swift cancellation handler, which runs concurrently with the
/// operation, can reach it. If cancellation arrives before the handle is stored, the handle is
/// cancelled the moment it is stored.
private final class HandleBox: @unchecked Sendable {
    private let lock = NSLock()
    private var handle: FetchHandle?
    private var cancelRequested = false

    func store(_ newHandle: FetchHandle) {
        lock.lock()
        handle = newHandle
        let shouldCancel = cancelRequested
        lock.unlock()
        if shouldCancel { newHandle.cancel() }
    }

    func cancel() {
        lock.lock()
        cancelRequested = true
        let current = handle
        lock.unlock()
        current?.cancel()
    }
}

/// `async throws` fetch for Swift. Cancelling the surrounding `Task` cancels the Kotlin request
/// and the source call behind it, and this function throws `CancellationError`.
public func fetchWeather(
    engine: WeatherContractEngine,
    request: WeatherRequest
) async throws -> WeatherResult {
    let box = HandleBox()
    return try await withTaskCancellationHandler {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<WeatherResult, Error>) in
            let handle = MeridianSwift.shared.fetch(
                engine: engine,
                request: request,
                onResult: { result in
                    continuation.resume(returning: result)
                },
                onError: { throwable in
                    if throwable is EngineClosedException {
                        continuation.resume(throwing: MeridianFetchError.engineClosed)
                    } else {
                        continuation.resume(throwing: MeridianFetchError.failed)
                    }
                },
                onCancelled: {
                    continuation.resume(throwing: CancellationError())
                }
            )
            box.store(handle)
        }
    } onCancel: {
        box.cancel()
    }
}

import Foundation
@preconcurrency import MeridianShared

/// Errors the facade reports to Swift callers. Messages are never copied through.
public enum MeridianFetchError: Error, Equatable {
    /// The engine was closed before or during the call.
    case engineClosed
    /// Any other call-level failure (source and storage problems are `OutcomeFailed`, not errors).
    case failed
}

/// Holds the Kotlin handle so the Swift cancellation handler, which runs concurrently with the
/// operation, can reach it. If cancellation arrives before the handle is stored, the handle is
/// cancelled the moment it is stored.
private final class HandleBox: @unchecked Sendable {
    private let lock = NSLock()
    private var handle: CallHandle?
    private var cancelRequested = false

    func store(_ newHandle: CallHandle) {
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

/// `async throws` forecast for Swift. Cancelling the surrounding `Task` cancels the Kotlin call
/// and the source call behind it, and this function throws `CancellationError`.
public func fetchForecast(
    engine: Meridian,
    location: LatLon,
    cache: Cache,
    model: ForecastModel = .bestMatch
) async throws -> any Outcome {
    let box = HandleBox()
    return try await withTaskCancellationHandler {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<any Outcome, Error>) in
            let handle = MeridianSwift.shared.forecast(
                engine: engine,
                location: location,
                cache: cache,
                model: model,
                onResult: { outcome in
                    continuation.resume(returning: outcome)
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

/// `async throws` blend of GFS Global and ECMWF IFS for Swift; cancellation works as in `fetchForecast`.
public func fetchBlend(
    engine: Meridian,
    location: LatLon,
    cache: Cache
) async throws -> any Outcome {
    let box = HandleBox()
    return try await withTaskCancellationHandler {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<any Outcome, Error>) in
            let handle = MeridianSwift.shared.blend(
                engine: engine,
                location: location,
                cache: cache,
                onResult: { outcome in
                    continuation.resume(returning: outcome)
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

/// `async throws` air quality for Swift; cancellation works as in `fetchForecast`.
public func fetchAirQuality(
    engine: Meridian,
    location: LatLon,
    cache: Cache
) async throws -> any Outcome {
    let box = HandleBox()
    return try await withTaskCancellationHandler {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<any Outcome, Error>) in
            let handle = MeridianSwift.shared.airQuality(
                engine: engine,
                location: location,
                cache: cache,
                onResult: { outcome in
                    continuation.resume(returning: outcome)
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

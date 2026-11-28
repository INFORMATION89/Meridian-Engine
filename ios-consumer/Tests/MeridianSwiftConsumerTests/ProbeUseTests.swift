import XCTest
import MeridianShared
@testable import MeridianSwiftConsumer

final class ProbeUseTests: XCTestCase {

    // XCTest runs this class's tests one at a time, so this flag is never accessed
    // concurrently. Swift 6 needs that stated explicitly.
    nonisolated(unsafe) private static var fixtureWarmedUp = false

    /// CI evidence: the first Darwin request in a fresh simulator test process takes
    /// seconds, and in some runs stalled past its timeout, while later requests take
    /// milliseconds. Wait once, with a bound, for a known-good fixture request so that
    /// the assertions measure engine behaviour. Timings are printed so a red run explains
    /// itself. This does not change or relax any assertion.
    override func setUp() async throws {
        guard !Self.fixtureWarmedUp else { return }
        let start = Date()
        let deadline = start.addingTimeInterval(60)
        var attempt = 0
        while Date() < deadline {
            attempt += 1
            let attemptStart = Date()
            do {
                let timing = try await IosKtorProbe.shared.timedFetchFixture(
                    url: "http://127.0.0.1:8765/probe.json",
                    timeoutMillis: 3_000
                )
                print("warm-up attempt \(attempt) ok after \(elapsedMillis(since: attemptStart))ms (\(timing)); total \(elapsedMillis(since: start))ms")
                break
            } catch {
                print("warm-up attempt \(attempt) failed after \(elapsedMillis(since: attemptStart))ms: \(error)")
            }
        }
        Self.fixtureWarmedUp = true
    }

    private func elapsedMillis(since start: Date) -> Int {
        Int(Date().timeIntervalSince(start) * 1000)
    }

    /// Same strictness as the Kotlin `verifyXFailure` helpers (same URL, same timeout, same
    /// expected code), but a failure reports the actual mapped code and the elapsed time.
    private func assertFailureCode(
        _ expected: String,
        url: String,
        timeoutMillis: Int64 = 5_000,
        _ message: String,
        file: StaticString = #filePath,
        line: UInt = #line
    ) async throws {
        let start = Date()
        let actual = try await IosKtorProbe.shared.fixtureFailureCode(url: url, timeoutMillis: timeoutMillis)
        print("probe \(url) -> \(actual) in \(elapsedMillis(since: start))ms")
        XCTAssertEqual(actual, expected, message, file: file, line: line)
    }

    func testSwiftConsumesM02WeatherContractWithoutSolstice() async throws {
        let finished = expectation(description: "M0.2 Kotlin suspend contract returns to Swift")
        let operation = Task {
            do {
                let summary = try await WeatherContractDemo.shared.verifySampleRequest()
                XCTAssertEqual(
                    summary,
                    "current=available;hourly=unavailable;air=18.0C;apparent=21.0C"
                )
                finished.fulfill()
            } catch {
                XCTFail("M0.2 suspend contract failed: \(error)")
                finished.fulfill()
            }
        }

        await fulfillment(of: [finished], timeout: 5)
        operation.cancel()
    }

    func testSwiftCanCallSharedKotlinFramework() {
        XCTAssertEqual(ProbeUse.run(), "meridian:13")
        XCTAssertEqual(MeridianProbe().version, "0.1.0")
    }

    func testTypedFailureMapsToSwiftError() {
        XCTAssertThrowsError(try MeridianProbe().requireNonEmpty(input: "  "))
    }

    func testSuspendOperationCompletesForSwiftConsumer() {
        let finished = expectation(description: "Kotlin suspend operation completes")
        MeridianProbe().transformAsync(input: "Swift", seed: 4) { value, error in
            XCTAssertNil(error)
            XCTAssertEqual(value, "swift:4")
            finished.fulfill()
        }
        wait(for: [finished], timeout: 5)
    }

    func testDarwinKtorEngineCanBeCreatedAndClosed() {
        XCTAssertTrue(IosKtorProbe.shared.verifyClientLifecycle())
    }

    func testDarwinEngineRequestsLocalFixture() async throws {
        let body = try await IosKtorProbe.shared.fetchFixture(
            url: "http://127.0.0.1:8765/probe.json",
            timeoutMillis: 5_000
        )
        XCTAssertEqual(body, #"{"status":"ok","source":"local-fixture"}"#)
    }

    func testDarwinEngineMapsHttpAndMalformedResponses() async throws {
        try await assertFailureCode(
            "HTTP_STATUS",
            url: "http://127.0.0.1:8765/status/503",
            "Unexpected mapping for an HTTP 503 response"
        )
        try await assertFailureCode(
            "MALFORMED_RESPONSE",
            url: "http://127.0.0.1:8765/malformed.json",
            "Unexpected mapping for a malformed body"
        )
    }

    func testDarwinEngineMapsTimeoutAndTransportFailures() async throws {
        try await assertFailureCode(
            "TIMEOUT",
            url: "http://127.0.0.1:8765/slow",
            timeoutMillis: 50,
            "Unexpected mapping for a slow response"
        )
        try await assertFailureCode(
            "TRANSPORT",
            url: "http://127.0.0.1:8766/offline",
            "Unexpected mapping for an unreachable port"
        )
    }

    func testDarwinEngineMapsEmptyAndPartialResponses() async throws {
        // Use IPv4 loopback for both requests, matching the fixture server's bind address.
        // macOS may resolve localhost to ::1 first, while this CI server is IPv4-only.
        let emptyCode = try await IosKtorProbe.shared.fixtureFailureCode(
            url: "http://127.0.0.1:8765/empty.json",
            timeoutMillis: 5_000
        )
        XCTAssertEqual(emptyCode, "EMPTY_RESPONSE", "Unexpected mapping for an empty HTTP body")

        let partialCode = try await IosKtorProbe.shared.fixtureFailureCode(
            url: "http://127.0.0.1:8765/partial.json",
            timeoutMillis: 5_000
        )
        XCTAssertEqual(partialCode, "PARTIAL_RESPONSE", "Unexpected mapping for a partial fixture body")
    }

    func testDarwinEnginePropagatesRequestCancellation() async throws {
        let cancelled = try await IosKtorProbe.shared.verifyFixtureCancellation(
            url: "http://127.0.0.1:8765/cancel"
        )
        XCTAssertTrue(cancelled.boolValue)
    }

    func testSqliteDriverCanReopenDatabase() {
        XCTAssertTrue(IosStorageProbe.shared.verifyReopen())
    }
}

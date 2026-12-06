import XCTest
@preconcurrency import MeridianShared
@testable import MeridianSwiftConsumer

final class ProbeUseTests: XCTestCase {

    // XCTest runs this class's tests one at a time, so this flag is never accessed
    // concurrently. Swift 6 needs that stated explicitly.
    nonisolated(unsafe) private static var fixtureWarmedUp = false

    /// CI evidence (run 46088942543): the first Darwin requests in a fresh simulator
    /// test process intermittently stalled until their timeouts even though the fixture
    /// server had answered. Wait once, with a bound, for a known-good fixture request so
    /// that real assertions measure engine behaviour rather than network start-up.
    /// This does not change or relax any assertion.
    override func setUp() async throws {
        guard !Self.fixtureWarmedUp else { return }
        let start = Date()
        let deadline = start.addingTimeInterval(60)
        var attempt = 0
        var timings: [String] = []
        var succeeded = false
        while Date() < deadline {
            attempt += 1
            let attemptStart = Date()
            do {
                // Timing evidence for the first-request stall: client construction vs request.
                let timing = try await IosKtorProbe.shared.timedFetchFixture(
                    url: "http://127.0.0.1:8765/probe.json",
                    timeoutMillis: 3_000
                )
                print("warm-up attempt \(attempt) ok after \(Int(Date().timeIntervalSince(attemptStart) * 1000))ms (\(timing)); total \(Int(Date().timeIntervalSince(start) * 1000))ms")
                succeeded = true
                break
            } catch {
                let line = "attempt \(attempt) failed after \(Int(Date().timeIntervalSince(attemptStart) * 1000))ms"
                timings.append(line)
                print("warm-up \(line): \(error)")
            }
        }
        Self.fixtureWarmedUp = true
        if !succeeded {
            // Fail loudly with the evidence instead of letting later tests fail confusingly.
            XCTFail("Darwin warm-up got no good fixture response within 60 s. \(timings.joined(separator: "; "))")
        }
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

    func testSwiftServesStaleCachedDataOfflineThroughPublicApi() async throws {
        let summary = try await WeatherContractDemo.shared.verifyOfflineCache()
        XCTAssertEqual(
            summary,
            "online=available;offline=stale;fetchedAt=1000;problems=SOURCE_UNAVAILABLE,STALE_CACHE_USED"
        )
    }

    func testSwiftGetsAnOpenMeteoForecastFromFixturesThroughTheFactoryPath() async throws {
        // Task 27: the real Open-Meteo source, reading a fixed response instead of the network.
        let engine = MeridianFixtures.shared.openMeteoEngine(
            clock: FixtureClock(startEpochMillis: 1_700_000_000_000),
            storage: StorageOption.companion.none()
        )
        let request = WeatherContractDemo.shared.sampleRequest(
            cachePolicy: .networkOnly,
            maxStaleAgeMillis: 0
        )
        let result = try await fetchWeather(engine: engine, request: request)
        engine.close()
        guard let current = result.outcomes[WeatherFeature.currentConditions] as? FeatureOutcomeAvailable else {
            XCTFail("Expected current conditions to be available")
            return
        }
        XCTAssertEqual(current.data.series[0].samples[0].provenance.source?.providerId, "open-meteo")
        XCTAssertTrue(result.outcomes[WeatherFeature.hourlyForecast] is FeatureOutcomeAvailable)
    }

    func testSwiftReadsOneSampleThroughThePublicApi() async throws {
        // Test 9: valid time, value and provider id read from Swift through the public API.
        let engine = WeatherContractDemo.shared.createEngine()
        let request = WeatherContractDemo.shared.sampleRequest(
            cachePolicy: .networkOnly,
            maxStaleAgeMillis: 0
        )
        let result = try await fetchWeather(engine: engine, request: request)
        engine.close()

        guard let available = result.outcomes[WeatherFeature.currentConditions] as? FeatureOutcomeAvailable else {
            XCTFail("Expected current conditions to be available")
            return
        }
        let sample = available.data.series[0].samples[0]
        XCTAssertEqual((sample.validTime as? ValidTimeAt)?.epochMillis, 950)
        XCTAssertEqual((sample.value as? SampleValuePresent)?.value, 18.0)
        XCTAssertEqual(sample.provenance.source?.providerId, "fixture-local")
    }

    func testSwiftTaskCancellationReachesTheKotlinSourceCall() async throws {
        // L17: modelled on PR #24's cancellation test, against the Meridian-owned facade.
        let observer = FixtureObserver()
        let engine = MeridianFixtures.shared.engine(
            scenario: .sourceWaitsUntilCancelled,
            clock: FixtureClock(startEpochMillis: 1_000),
            storage: StorageOption.companion.none(),
            observer: observer
        )
        let request = WeatherContractDemo.shared.sampleRequest(
            cachePolicy: .networkOnly,
            maxStaleAgeMillis: 0
        )
        let finished = expectation(description: "fetchWeather ends after Task cancellation")
        let operation = Task {
            do {
                _ = try await fetchWeather(engine: engine, request: request)
                XCTFail("Expected the cancelled fetch not to return a result")
            } catch is CancellationError {
                // Expected.
            } catch {
                XCTFail("Expected CancellationError, received: \(error)")
            }
            finished.fulfill()
        }

        try await waitUntil("the Kotlin source call started") { observer.started }
        operation.cancel()
        await fulfillment(of: [finished], timeout: 5)
        try await waitUntil("the Kotlin source call was cancelled") { observer.cancelled }
        engine.close()
    }

    func testFetchAfterCloseGivesACatchableErrorNotACrash() async throws {
        let engine = WeatherContractDemo.shared.createEngine()
        engine.close()
        let request = WeatherContractDemo.shared.sampleRequest(
            cachePolicy: .networkOnly,
            maxStaleAgeMillis: 0
        )

        do {
            _ = try await fetchWeather(engine: engine, request: request)
            XCTFail("Expected an error from a closed engine")
        } catch let error as MeridianFetchError {
            XCTAssertEqual(error, .engineClosed)
        }

        // The generated bridge must also hand Swift an error (@Throws), not terminate the process.
        do {
            _ = try await engine.fetch(request: request)
            XCTFail("Expected an error from a closed engine")
        } catch {
            XCTAssertTrue("\(error)".contains("EngineClosedException"), "Unexpected error: \(error)")
        }
    }

    private func waitUntil(_ what: String, _ condition: @escaping () -> Bool) async throws {
        let deadline = Date().addingTimeInterval(5)
        while !condition() {
            if Date() > deadline {
                XCTFail("Timed out waiting for: \(what)")
                return
            }
            try await Task.sleep(nanoseconds: 10_000_000)
        }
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
        let status = try await IosKtorProbe.shared.verifyHttpStatusFailure(
            url: "http://127.0.0.1:8765/status/503"
        )
        XCTAssertTrue(status.boolValue)

        let malformed = try await IosKtorProbe.shared.verifyMalformedResponseFailure(
            url: "http://127.0.0.1:8765/malformed.json"
        )
        XCTAssertTrue(malformed.boolValue)
    }

    func testDarwinEngineMapsTimeoutAndTransportFailures() async throws {
        let timeout = try await IosKtorProbe.shared.verifyTimeoutFailure(
            url: "http://127.0.0.1:8765/slow"
        )
        XCTAssertTrue(timeout.boolValue)

        // The server accepts the request and closes the connection without a response. This
        // replaces a refused port (127.0.0.1:8766), whose refusal NSURLSession sometimes delivered
        // later than the 5 s probe timeout (CI runs 46181727364 and 46203234843).
        // describeFixtureFailure names the code that really came back, the elapsed time and how
        // many times the server saw /drop, so a failure shows whether NSURLSession retried it
        // (CI runs 47627750454 and 47629328237 failed here with 8.5 s and 20.9 s).
        //
        // Diagnosed on PR #82 (2026-12-06): `DROP-DIAGNOSTIC code=TIMEOUT (Fixture request exceeded
        // 5000ms); elapsedMs=5018; serverSawDropRequests=3`. NSURLSession retries an idempotent GET
        // after -1005 ("connection lost"), and the retries used up the 5 s timeout before the
        // error reached Ktor. Meridian's mapping is right; this is how Darwin behaves. The
        // timeout is therefore long enough for the retries to finish and -1005 to surface as
        // TRANSPORT. A TIMEOUT here is still a failure.
        let transport = try await IosKtorProbe.shared.describeFixtureFailure(
            url: "http://127.0.0.1:8765/drop", timeoutMillis: 20_000
        )
        print("DROP-DIAGNOSTIC \(transport)")
        XCTAssertTrue(transport.hasPrefix("code=TRANSPORT"), transport)
    }

    func testDarwinEngineMapsEmptyAndPartialResponses() async throws {
        let empty = try await IosKtorProbe.shared.verifyEmptyResponseFailure(
            url: "http://127.0.0.1:8765/empty.json"
        )
        XCTAssertTrue(empty.boolValue)

        let partial = try await IosKtorProbe.shared.verifyPartialResponseFailure(
            url: "http://127.0.0.1:8765/partial.json"
        )
        XCTAssertTrue(partial.boolValue)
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

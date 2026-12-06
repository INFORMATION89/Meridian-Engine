import XCTest
@preconcurrency import MeridianShared
@testable import MeridianSwiftConsumer

final class PublicApiTests: XCTestCase {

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
}

import XCTest
@preconcurrency import MeridianShared
@testable import MeridianSwiftConsumer

final class PublicApiTests: XCTestCase {
    private let mexicoCity = LatLon(latitude: 19.4326, longitude: -99.1332)

    private func fixtureEngine(
        _ scenario: FixtureScenario,
        clock: FixtureClock,
        storage: Storage,
        observer: FixtureObserver? = nil
    ) -> Meridian {
        MeridianFixtures.shared.create(scenario: scenario, clock: clock, storage: storage, observer: observer)
    }

    func testSwiftReadsAForecastFromFixturesThroughTheRealOpenMeteoAdapter() async throws {
        let engine = fixtureEngine(
            .allAvailable,
            clock: FixtureClock(startEpochMillis: 1_700_000_000_000),
            storage: Storage.companion.None
        )
        let outcome = try await fetchForecast(engine: engine, location: mexicoCity, cache: CacheNetworkOnly.shared)
        engine.close()
        guard let ok = outcome as? OutcomeOk<Forecast> else {
            XCTFail("Expected an Ok outcome, got \(outcome)")
            return
        }
        XCTAssertFalse(ok.stale)
        XCTAssertEqual(ok.value.timeZone, "America/Mexico_City")
        XCTAssertEqual(ok.value.current?.temperatureC?.doubleValue, 18.0)
        XCTAssertEqual(ok.value.hourly.count, 3)
        XCTAssertEqual(ok.value.daily.count, 2)
        XCTAssertEqual(ok.attributions.first?.url, "https://open-meteo.com/")
    }

    func testSwiftReadsABlendOfTwoModelsWithTheirSpread() async throws {
        let engine = fixtureEngine(
            .allAvailable,
            clock: FixtureClock(startEpochMillis: 1_700_000_000_000),
            storage: Storage.companion.None
        )
        let outcome = try await fetchBlend(engine: engine, location: mexicoCity, cache: CacheNetworkOnly.shared)
        engine.close()
        guard let ok = outcome as? OutcomeOk<Blend> else {
            XCTFail("Expected an Ok outcome, got \(outcome)")
            return
        }
        XCTAssertEqual(ok.value.models, [ForecastModel.gfsGlobal, ForecastModel.ecmwfIfs])
        XCTAssertEqual(ok.value.forecast.hourly.count, 3)
        XCTAssertEqual(ok.value.forecast.hourly.first?.temperatureC?.doubleValue, 19.0)
        XCTAssertEqual(ok.value.spread.first?.temperatureMinC?.doubleValue, 18.0)
        XCTAssertEqual(ok.value.spread.first?.temperatureMaxC?.doubleValue, 20.0)
        XCTAssertEqual(ok.attributions.first?.url, "https://open-meteo.com/")
    }

    func testSwiftReadsAirQualityWithBothCredits() async throws {
        let engine = fixtureEngine(
            .allAvailable,
            clock: FixtureClock(startEpochMillis: 1_700_000_000_000),
            storage: Storage.companion.None
        )
        defer { engine.close() }

        let outcome = try await fetchAirQuality(engine: engine, location: mexicoCity, cache: CacheNetworkOnly.shared)

        guard let ok = outcome as? OutcomeOk<AirQuality> else {
            return XCTFail("Expected an air quality result, got \(outcome)")
        }
        XCTAssertEqual(ok.value.current?.usAqi?.doubleValue, 60.0)
        XCTAssertEqual(ok.value.hasPollen, false)
        XCTAssertEqual(ok.attributions.count, 2)
    }

    func testSwiftServesSavedDataOfflineAsStale() async throws {
        let clock = FixtureClock(startEpochMillis: 1_700_000_000_000)
        let engine = fixtureEngine(.availableThenFails, clock: clock, storage: Storage.companion.InMemory)
        let cache = MeridianSwift.shared.allowStale(maxAgeMillis: 60_000)
        let online = try await fetchForecast(engine: engine, location: mexicoCity, cache: cache)
        XCTAssertEqual((online as? OutcomeOk<Forecast>)?.stale, false)

        clock.advanceBy(millis: 1_500)
        let offline = try await fetchForecast(engine: engine, location: mexicoCity, cache: cache)
        engine.close()
        XCTAssertEqual((offline as? OutcomeOk<Forecast>)?.stale, true)
    }

    func testSwiftSeesAFailedOutcomeWithItsProblem() async throws {
        let engine = fixtureEngine(
            .sourceFails,
            clock: FixtureClock(startEpochMillis: 1_000),
            storage: Storage.companion.None
        )
        let outcome = try await fetchForecast(engine: engine, location: mexicoCity, cache: CacheNetworkOnly.shared)
        engine.close()
        XCTAssertEqual((outcome as? OutcomeFailed)?.problem, Problem.sourceError)
    }

    func testSwiftTaskCancellationReachesTheKotlinSourceCall() async throws {
        let observer = FixtureObserver()
        let engine = fixtureEngine(
            .sourceWaitsUntilCancelled,
            clock: FixtureClock(startEpochMillis: 1_000),
            storage: Storage.companion.None,
            observer: observer
        )
        let finished = expectation(description: "fetchForecast ends after Task cancellation")
        let location = mexicoCity
        let operation = Task { [engine, location, finished] in
            do {
                _ = try await fetchForecast(engine: engine, location: location, cache: CacheNetworkOnly.shared)
                XCTFail("Expected the cancelled call not to return a result")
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

    func testCallAfterCloseGivesACatchableErrorNotACrash() async throws {
        let engine = fixtureEngine(
            .allAvailable,
            clock: FixtureClock(startEpochMillis: 1_000),
            storage: Storage.companion.None
        )
        engine.close()

        do {
            _ = try await fetchForecast(engine: engine, location: mexicoCity, cache: CacheNetworkOnly.shared)
            XCTFail("Expected an error from a closed engine")
        } catch let error as MeridianFetchError {
            XCTAssertEqual(error, .engineClosed)
        }

        // The generated bridge must also hand Swift an error (@Throws), not terminate the process.
        do {
            _ = try await engine.forecast(location: mexicoCity, cache: CacheNetworkOnly.shared, model: ForecastModel.bestMatch)
            XCTFail("Expected an error from a closed engine")
        } catch {
            XCTAssertTrue("\(error)".contains("EngineClosedException"), "Unexpected error: \(error)")
        }
    }

    func testSwiftPassesAnAccuWeatherKeyWhenCreatingTheEngine() async throws {
        // A blank key leaves AccuWeather off, so nothing is requested.
        let engine = Meridian.companion.create(storage: Storage.companion.None, accuWeatherKey: "")
        let outcome = try await engine.forecast(
            location: mexicoCity, cache: CacheNetworkOnly.shared, model: ForecastModel.accuweather)
        engine.close()
        XCTAssertEqual((outcome as? OutcomeFailed)?.problem, Problem.keyRejected)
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

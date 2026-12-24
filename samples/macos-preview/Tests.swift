import Darwin
import Foundation

private struct TestFailure: Error, CustomStringConvertible {
    let description: String
}

@main
struct PreviewTests {
    @MainActor
    static func main() async throws {
        let fixtures = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
        let good = try Data(contentsOf: fixtures.appendingPathComponent("name-mexico-city.json"))
        let ambiguous = try Data(contentsOf: fixtures.appendingPathComponent("ambiguous.json"))
        let safe = try CLIReply.decode(good, status: 0)
        try check(safe.current?.temperature == 18, "numeric reading")
        try check(safe.place?.timezone == "America/Mexico_City", "forecast time zone")
        try check(safe.fetchedAt == Date(timeIntervalSince1970: 1_700_000_000), "offset is applied to timestamp")
        try check(safe.daily?.first?.date == "2023-11-14", "calendar date remains local")
        try check(safe.attribution.licence == "CC BY 4.0", "forecast attribution")
        let search = try CLIReply.decode(ambiguous, status: 3)
        try check(search.error?.candidates?.count == 3 && search.locationAttribution != nil, "ambiguous candidates and attribution")
        try check(ForecastTarget.query("Place; example").arguments(fixtures: false).last == "Place; example", "query is one argument")
        try check(Formatting.temperature(18) == "18°C", "temperature formatting")
        try check(Formatting.temperature(nil) == "—", "missing temperature")
        try check(Formatting.menuBarTemperature(18.4) == "18°", "menu bar temperature stays short")
        try check(Formatting.menuBarTemperature(nil) == nil, "menu bar hides a missing temperature")
        try check(Sky.describe("clear", daylight: false).icon == "moon.stars.fill", "night symbol")
        try check(Sky.describe("rain").icon == "cloud.rain.fill", "rain symbol")
        let zone = try require(TimeZone(identifier: "America/Mexico_City"), "test time zone")
        try check(Formatting.day("2023-11-14", zone: zone).contains("14"), "calendar date is formatted")
        try check(Formatting.day("not-a-date", zone: zone) == "not-a-date", "unparsable date stays readable")

        var document = try JSONSerialization.jsonObject(with: good) as! [String: Any]
        document["current"] = NSNull()
        let missing = try CLIReply.decode(JSONSerialization.data(withJSONObject: document), status: 0)
        try check(missing.current == nil && missing.hourly?.first != nil, "missing weather")
        document["schema"] = "meridian-cli/3"
        let incompatible = try JSONSerialization.data(withJSONObject: document)
        do {
            _ = try CLIReply.decode(incompatible, status: 0)
            throw TestFailure(description: "accepted incompatible schema")
        } catch PreviewError.incompatible {}
        do {
            _ = try CLIReply.decode(Data("{".utf8), status: 0)
            throw TestFailure(description: "accepted malformed JSON")
        } catch is DecodingError {}

        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        defer { try? FileManager.default.removeItem(at: directory) }

        let file = directory.appendingPathComponent("reply.json")
        let code = directory.appendingPathComponent("status")
        let request = directory.appendingPathComponent("requested")
        let helper = directory.appendingPathComponent("fake-cli")
        try script("""
            #!/bin/sh
            cd "$(dirname "$0")" || exit 10
            printf '%s\\n' "$@" > requested
            case "$*" in
              *places*)
                cat places.json
                exit "$(cat places-status)"
                ;;
            esac
            cat reply.json
            exit "$(cat status)"
            """, to: helper)
        let model = PreviewModel(runner: CommandRunner(executable: helper), fixtures: true,
                                 freshness: .milliseconds(200), minimumDelay: .zero)
        model.query = "Springfield"
        try ambiguous.write(to: file)
        try Data("3".utf8).write(to: code)
        model.search()
        try await until { !model.candidates.isEmpty }
        let selection = try require(model.candidates.first, "ambiguous place selection")
        try good.write(to: file)
        try Data("0".utf8).write(to: code)
        model.select(selection)
        try await until { !model.busy }
        let last = try require(model.latest, "first successful forecast")
        try check(last.location == selection.name && last.locationCredit != nil, "resolved name and credit retained")
        let argv = try String(contentsOf: request, encoding: .utf8)
        try check(argv.hasSuffix("39.8\n-89.64\n"), "choice uses coordinates")

        document["schema"] = "meridian-cli/2"
        document["error"] = ["code": "offline"]
        try JSONSerialization.data(withJSONObject: document).write(to: file)
        try Data("4".utf8).write(to: code)
        model.refresh()
        try await until { !model.busy }
        try check(model.stale && model.latest?.receivedAt == last.receivedAt, "failure keeps the last forecast")

        try good.write(to: file)
        try Data("0".utf8).write(to: code)
        model.automatic = true
        try await until { model.latest?.receivedAt != last.receivedAt }
        try check(model.message == nil && !model.stale, "automatic refresh recovers")
        await model.stop()

        // Typing searches after the debounce, and a chosen place is remembered in this session.
        try ambiguous.write(to: file)
        try Data("3".utf8).write(to: code)
        let typing = PreviewModel(runner: CommandRunner(executable: helper), fixtures: true,
                                  freshness: .seconds(60), minimumDelay: .zero, searchDelay: .zero,
                                  debounce: .milliseconds(20))
        typing.query = "Springfield"
        try await until { !typing.candidates.isEmpty }
        try check(typing.candidates.count == 3, "debounced search returns every candidate")
        let typed = try require(typing.candidates.first, "typed candidate")
        try good.write(to: file)
        try Data("0".utf8).write(to: code)
        typing.select(typed)
        try await until { !typing.busy }
        try check(typing.recents.first?.id == typed.id, "chosen place is remembered")
        typing.clearRecents()
        try check(typing.recents.isEmpty, "recents can be cleared")
        await typing.stop()

        // A place search no longer starts the weather interval, and a choice made during
        // that interval is queued instead of being dropped.
        try ambiguous.write(to: file)
        try Data("3".utf8).write(to: code)
        let throttled = PreviewModel(runner: CommandRunner(executable: helper), fixtures: true,
                                     freshness: .seconds(60), minimumDelay: .milliseconds(400),
                                     searchDelay: .zero, debounce: .milliseconds(20))
        throttled.query = "Springfield"
        try await until { !throttled.candidates.isEmpty }
        try check(throttled.canRequest, "a place search does not start the weather interval")
        let first = try require(throttled.candidates.first, "first choice")
        let second = try require(throttled.candidates.dropFirst().first, "second choice")
        try good.write(to: file)
        try Data("0".utf8).write(to: code)
        throttled.select(first)
        try await until { !throttled.busy }
        throttled.select(second)
        try check(throttled.pendingPlace == second.name, "a second choice waits for the interval")
        try await until { throttled.pendingPlace == nil && !throttled.busy }
        try check(throttled.latest?.location == second.name, "the queued choice was fetched")
        await throttled.stop()

        // Saved places go through the CLI: load, remove the shown place, add it again.
        let placesFile = directory.appendingPathComponent("places.json")
        let placesStatus = directory.appendingPathComponent("places-status")
        try Data("0".utf8).write(to: placesStatus)
        let emptyPlaces = #"{"schema":"meridian-places/1","places":[]}"#
        let onePlace = #"{"schema":"meridian-places/1","places":[{"name":"Mexico City","latitude":19.43,"longitude":-99.13}]}"#
        try Data(onePlace.utf8).write(to: placesFile)
        try good.write(to: file)
        try Data("0".utf8).write(to: code)
        let saved = PreviewModel(runner: CommandRunner(executable: helper), fixtures: true,
                                 freshness: .seconds(60), minimumDelay: .zero, searchDelay: .zero,
                                 debounce: .milliseconds(20))
        saved.query = "Mexico City"
        saved.search()
        try await until { saved.latest != nil }
        saved.loadSavedPlaces()
        try await until { saved.savedPlaces.count == 1 }
        try check(saved.isCurrentSaved, "the shown place is marked saved")
        try Data(emptyPlaces.utf8).write(to: placesFile)
        saved.removeSaved(saved.savedPlaces[0])
        try await until { saved.savedPlaces.isEmpty }
        try check(!saved.isCurrentSaved, "removing clears the mark")
        try check(try String(contentsOf: request, encoding: .utf8).hasPrefix("places\nremove\n1"), "removing uses the CLI index")
        try Data(onePlace.utf8).write(to: placesFile)
        saved.toggleSaved()
        try await until { saved.savedPlaces.count == 1 }
        try check(try String(contentsOf: request, encoding: .utf8).hasPrefix("places\nadd\n"), "saving calls the CLI")
        await saved.stop()

        let noisy = CommandRunner(executable: URL(fileURLWithPath: "/usr/bin/yes"), limit: 32)
        do {
            _ = try await noisy.run([])
            throw TestFailure(description: "unbounded stdout")
        } catch PreviewError.outputLimit {}

        let slow = directory.appendingPathComponent("slow")
        let pidFile = directory.appendingPathComponent("pid")
        try script("""
            #!/bin/sh
            echo "$$" > "$1"
            exec /bin/sleep 60
            """, to: slow)
        do {
            _ = try await CommandRunner(executable: slow, timeout: .seconds(1)).run([pidFile.path])
            throw TestFailure(description: "timeout was ignored")
        } catch PreviewError.timedOut {}
        try assertReaped(pidFile)
        try FileManager.default.removeItem(at: pidFile)
        let work = Task { try await CommandRunner(executable: slow).run([pidFile.path]) }
        try await until { FileManager.default.fileExists(atPath: pidFile.path) }
        work.cancel()
        do {
            _ = try await work.value
            throw TestFailure(description: "cancellation was ignored")
        } catch is CancellationError {}
        try assertReaped(pidFile)
        print("Desktop preview checks passed.")
    }

    private static func script(_ content: String, to file: URL) throws {
        try Data((content + "\n").utf8).write(to: file)
        guard chmod(file.path, 0o700) == 0 else { throw TestFailure(description: "could not mark test helper executable") }
    }

    private static func assertReaped(_ file: URL) throws {
        let text = try String(contentsOf: file, encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines)
        let pid = try require(Int32(text), "test child PID")
        try check(kill(pid, 0) == -1 && errno == ESRCH, "child was reaped")
    }

    @MainActor
    private static func until(_ condition: () -> Bool) async throws {
        let limit = ContinuousClock.now + .seconds(5)
        while !condition() {
            if ContinuousClock.now >= limit { throw TestFailure(description: "test did not reach expected state") }
            try await Task.sleep(for: .milliseconds(20))
        }
    }

    private static func check(_ condition: Bool, _ description: String) throws {
        if !condition { throw TestFailure(description: description) }
    }

    private static func require<T>(_ value: T?, _ description: String) throws -> T {
        guard let value else { throw TestFailure(description: description) }
        return value
    }
}

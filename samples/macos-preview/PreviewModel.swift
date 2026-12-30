import AppKit
import SwiftUI

@MainActor
final class PreviewModel: ObservableObject {
    struct Display {
        let reply: CLIReply
        let location: String
        let locationCredit: String?
        let receivedAt: Date
    }

    /// A place the person picked, waiting for the weather request interval.
    private struct Queued {
        let candidate: CLIReply.Candidate
        let credit: String?
    }

    /// One entry of the CLI's saved-place list (`meridian places list --json`).
    struct SavedPlace: Decodable, Identifiable {
        let name: String
        let latitude: Double
        let longitude: Double
        var id: String { "\(name):\(Self.rounded(latitude)):\(Self.rounded(longitude))" }

        private static func rounded(_ value: Double) -> Int { Int((value * 10_000).rounded()) }
        func sameSpot(as other: SavedPlace) -> Bool {
            Self.rounded(latitude) == Self.rounded(other.latitude) && Self.rounded(longitude) == Self.rounded(other.longitude)
        }
    }

    private struct SavedList: Decodable { let places: [SavedPlace] }

    @Published var automatic = false
    @Published var query = "" {
        didSet { queryChanged(from: oldValue) }
    }
    @Published private(set) var latest: Display?
    @Published private(set) var candidates: [CLIReply.Candidate] = []
    @Published private(set) var recents: [CLIReply.Candidate] = []
    @Published private(set) var savedPlaces: [SavedPlace] = []
    @Published private(set) var savedBusy = false
    @Published private(set) var locationCredit: String?
    @Published private(set) var message: String?
    @Published private(set) var busy = false
    @Published private(set) var searching = false
    @Published private(set) var pendingPlace: String?
    /// Only changes when the state flips, so the panel does not redraw every second.
    @Published private(set) var stale = false

    private static let tick: Duration = .seconds(1)
    private static let recentLimit = 3
    /// Mirrors the CLI's place-name bound (Args.kt); longer names are refused before a request.
    private static let placeNameLength = 2...100

    // Match Meridian's freshness policy. Failed attempts also consume this automatic interval.
    private let freshness: Duration
    private let minimumDelay: Duration
    private let searchDelay: Duration
    private let debounce: Duration
    private var now = Date()
    private var nextRequest: ContinuousClock.Instant?
    private var nextAutomatic: ContinuousClock.Instant?
    private var nextSearch: ContinuousClock.Instant?
    private var selection: ForecastTarget?
    private var refreshFailed = false
    private var work: Task<Void, Never>?
    private var searchWork: Task<Void, Never>?
    private var savedWork: Task<Void, Never>?
    private var timer: Task<Void, Never>?
    private var queued: Queued?
    private var lastSearched = ""
    private let runner: CommandRunner
    let fixtures: Bool

    init(
        runner: CommandRunner,
        fixtures: Bool,
        freshness: Duration = .seconds(15 * 60),
        minimumDelay: Duration = .seconds(3),
        searchDelay: Duration = .seconds(2),
        debounce: Duration = .milliseconds(600),
    ) {
        self.runner = runner
        self.fixtures = fixtures
        self.freshness = freshness
        self.minimumDelay = minimumDelay
        self.searchDelay = searchDelay
        self.debounce = debounce
        timer = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: Self.tick)
                guard !Task.isCancelled, let self else { return }
                now = Date()
                updateStale()
                if let queued, canRequest {
                    self.queued = nil
                    pendingPlace = nil
                    request(.coordinates(queued.candidate, locationCredit: queued.credit))
                }
                if automatic, let selection, let nextAutomatic, ContinuousClock.now >= nextAutomatic {
                    request(selection)
                }
            }
        }
    }

    private func updateStale() {
        guard let latest else {
            stale = false
            return
        }
        let parts = freshness.components
        let seconds = Double(parts.seconds) + Double(parts.attoseconds) / 1e18
        let value = refreshFailed || now.timeIntervalSince(latest.receivedAt) >= seconds
        if value != stale { stale = value }
    }

    private var trimmedQuery: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    var canSearch: Bool {
        let name = trimmedQuery
        return Self.placeNameLength.contains(name.utf16.count) && !name.hasPrefix("-")
    }

    var canRequest: Bool { !busy && (nextRequest.map { ContinuousClock.now >= $0 } ?? true) }
    var canRefresh: Bool { selection != nil && canRequest }

    /// Runs the typed search now, skipping the debounce.
    func search() {
        guard canSearch else { return }
        searchWork?.cancel()
        let text = trimmedQuery
        searchWork = Task { [weak self] in
            guard let self else { return }
            await searchNow(text, remember: true)
        }
    }

    func select(_ candidate: CLIReply.Candidate) {
        let credit = locationCredit
        searchWork?.cancel()
        remember(candidate)
        searchWork = nil
        query = ""
        lastSearched = ""
        candidates = []
        message = nil
        if canRequest {
            request(.coordinates(candidate, locationCredit: credit))
        } else {
            queued = Queued(candidate: candidate, credit: credit)
            pendingPlace = candidate.name
        }
    }

    func refresh() {
        if let selection { request(selection) }
    }

    func cancel() {
        work?.cancel()
        searchWork?.cancel()
        queued = nil
        pendingPlace = nil
    }

    func clearSearch() {
        searchWork?.cancel()
        query = ""
        lastSearched = ""
        candidates = []
        message = nil
        locationCredit = nil
    }

    func clearRecents() { recents = [] }

    // MARK: Saved places (the CLI's list, shared with `meridian places`)

    var isCurrentSaved: Bool {
        guard let current = currentSavedPlace else { return false }
        return savedPlaces.contains { $0.sameSpot(as: current) }
    }

    private var currentSavedPlace: SavedPlace? {
        guard let latest, let place = latest.reply.place else { return nil }
        return SavedPlace(name: latest.location, latitude: place.latitude, longitude: place.longitude)
    }

    func loadSavedPlaces() {
        savedWork?.cancel()
        savedWork = Task { [weak self] in
            guard let self else { return }
            await savedCommand(["places", "list", "--json"])
        }
    }

    func toggleSaved() {
        guard let current = currentSavedPlace, !savedBusy else { return }
        if let index = savedPlaces.firstIndex(where: { $0.sameSpot(as: current) }) {
            removeSaved(at: index)
        } else {
            savedWork?.cancel()
            savedWork = Task { [weak self] in
                guard let self else { return }
                await savedCommand([
                    "places", "add", String(current.latitude), String(current.longitude), "--label", current.name, "--json",
                ])
            }
        }
    }

    func removeSaved(_ place: SavedPlace) {
        if let index = savedPlaces.firstIndex(where: { $0.sameSpot(as: place) }) { removeSaved(at: index) }
    }

    private func removeSaved(at index: Int) {
        savedWork?.cancel()
        savedWork = Task { [weak self] in
            guard let self else { return }
            await savedCommand(["places", "remove", String(index + 1), "--json"])
        }
    }

    private func savedCommand(_ arguments: [String]) async {
        savedBusy = true
        defer { savedBusy = false }
        do {
            let (data, status) = try await runner.run(arguments)
            try Task.checkCancellation()
            guard status == 0 else { throw PreviewError.invalidOutput }
            savedPlaces = try JSONDecoder().decode(SavedList.self, from: data).places
        } catch is CancellationError {
            // A newer saved-place action replaced this one.
        } catch {
            message = "Could not update saved places."
        }
    }

    func stop() async {
        timer?.cancel()
        work?.cancel()
        searchWork?.cancel()
        savedWork?.cancel()
        await timer?.value
        await work?.value
        await searchWork?.value
        await savedWork?.value
    }

    private func queryChanged(from old: String) {
        guard query != old else { return }
        searchWork?.cancel()
        guard canSearch else {
            candidates = []
            locationCredit = nil
            message = nil
            if trimmedQuery.isEmpty { lastSearched = "" }
            return
        }
        let text = trimmedQuery
        guard text != lastSearched else { return }
        candidates = []
        locationCredit = nil
        message = nil
        searchWork = Task { [weak self] in
            guard let self else { return }
            try? await Task.sleep(for: debounce)
            guard !Task.isCancelled else { return }
            await searchNow(text, remember: false)
        }
    }

    private func searchNow(_ text: String, remember: Bool) async {
        if let nextSearch, ContinuousClock.now < nextSearch {
            let wait = ContinuousClock.now.duration(to: nextSearch)
            try? await Task.sleep(for: wait)
        }
        guard !Task.isCancelled, canSearch, text == trimmedQuery else { return }
        lastSearched = text
        nextSearch = ContinuousClock.now + searchDelay
        searching = true
        defer { searching = false }
        do {
            let (data, status) = try await runner.run(ForecastTarget.query(text).arguments(fixtures: fixtures))
            try Task.checkCancellation()
            apply(try CLIReply.decode(data, status: status), query: text, remember: remember)
        } catch is CancellationError {
            // A newer search or place choice replaced this one.
        } catch {
            message = (error as? PreviewError ?? .invalidOutput).message
        }
    }

    private func apply(_ reply: CLIReply, query text: String, remember: Bool) {
        if let failure = reply.error {
            locationCredit = reply.locationAttribution
            candidates = failure.candidates ?? []
            if failure.code == "rate_limited" { nextSearch = ContinuousClock.now + freshness }
            message = failure.code == "not_found" && candidates.isEmpty
                ? "No matching place. Check the spelling or try a larger nearby city."
                : failure.message
            return
        }
        guard let place = reply.place else {
            message = PreviewError.invalidOutput.message
            return
        }
        let chosen = CLIReply.Candidate(name: place.name, latitude: place.latitude, longitude: place.longitude)
        let credit = reply.locationAttribution
        latest = Display(reply: reply, location: chosen.name, locationCredit: credit, receivedAt: Date())
        refreshFailed = false
        selection = .coordinates(chosen, locationCredit: credit)
        nextAutomatic = ContinuousClock.now + freshness
        candidates = []
        message = nil
        locationCredit = nil
        now = Date()
        updateStale()
        if remember { self.remember(chosen) }
    }

    private func remember(_ candidate: CLIReply.Candidate) {
        recents.removeAll { $0.id == candidate.id }
        recents.insert(candidate, at: 0)
        if recents.count > Self.recentLimit { recents.removeLast(recents.count - Self.recentLimit) }
    }

    private func request(_ target: ForecastTarget) {
        guard canRequest else { return }
        let instant = ContinuousClock.now
        nextRequest = instant + minimumDelay
        nextAutomatic = instant + freshness
        candidates = []
        message = nil
        busy = true
        work = Task { [weak self] in
            guard let self else { return }
            defer {
                busy = false
                now = Date()
                updateStale()
            }
            do {
                let (data, status) = try await runner.run(target.arguments(fixtures: fixtures))
                try Task.checkCancellation()
                try receive(CLIReply.decode(data, status: status), target: target)
            } catch is CancellationError {
                message = "Refresh cancelled."
            } catch {
                refreshFailed = true
                message = (error as? PreviewError ?? .invalidOutput).message
            }
        }
    }

    private func receive(_ reply: CLIReply, target: ForecastTarget) throws {
        if let failure = reply.error {
            refreshFailed = true
            message = failure.message
            candidates = failure.candidates ?? []
            locationCredit = reply.locationAttribution
            if failure.code == "rate_limited" { nextRequest = ContinuousClock.now + freshness }
            return
        }

        guard let place = reply.place else { throw PreviewError.invalidOutput }
        let chosen: CLIReply.Candidate
        let credit: String?
        switch target {
        case .coordinates(let candidate, let existingCredit):
            chosen = candidate
            credit = existingCredit
        case .query:
            chosen = .init(name: place.name, latitude: place.latitude, longitude: place.longitude)
            credit = reply.locationAttribution
        }
        latest = Display(reply: reply, location: chosen.name, locationCredit: credit, receivedAt: Date())
        refreshFailed = false
        locationCredit = nil
        selection = .coordinates(chosen, locationCredit: credit)
        nextAutomatic = ContinuousClock.now + freshness
    }
}

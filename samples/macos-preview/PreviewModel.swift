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

    @Published var query = ""
    @Published var automatic = false
    @Published private(set) var latest: Display?
    @Published private(set) var candidates: [CLIReply.Candidate] = []
    @Published private(set) var locationCredit: String?
    @Published private(set) var message: String?
    @Published private(set) var busy = false
    @Published private(set) var now = Date()

    // Match Meridian's freshness policy. Failed attempts also consume this automatic interval.
    private let freshness: Duration
    private let minimumDelay: Duration
    private var nextRequest: ContinuousClock.Instant?
    private var nextAutomatic: ContinuousClock.Instant?
    private var selection: ForecastTarget?
    private var refreshFailed = false
    private var work: Task<Void, Never>?
    private var timer: Task<Void, Never>?
    private let runner: CommandRunner
    let fixtures: Bool

    init(runner: CommandRunner, fixtures: Bool, freshness: Duration = .seconds(15 * 60), minimumDelay: Duration = .seconds(3)) {
        self.runner = runner
        self.fixtures = fixtures
        self.freshness = freshness
        self.minimumDelay = minimumDelay
        timer = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
                guard !Task.isCancelled, let self else { return }
                now = Date()
                if automatic, let selection, let nextAutomatic, ContinuousClock.now >= nextAutomatic {
                    request(selection)
                }
            }
        }
    }

    var stale: Bool {
        guard let latest else { return false }
        let parts = freshness.components
        let seconds = Double(parts.seconds) + Double(parts.attoseconds) / 1e18
        return refreshFailed || now.timeIntervalSince(latest.receivedAt) >= seconds
    }

    var canSearch: Bool {
        let name = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return (2...100).contains(name.utf16.count) && !name.hasPrefix("-")
    }

    var canRequest: Bool { !busy && (nextRequest.map { ContinuousClock.now >= $0 } ?? true) }
    var canRefresh: Bool { selection != nil && canRequest }

    func search() {
        guard canSearch, canRequest else { return }
        request(.query(query.trimmingCharacters(in: .whitespacesAndNewlines)))
    }

    func select(_ candidate: CLIReply.Candidate) {
        request(.coordinates(candidate, locationCredit: locationCredit))
    }

    func refresh() {
        if let selection { request(selection) }
    }

    func cancel() { work?.cancel() }

    func stop() async {
        timer?.cancel()
        work?.cancel()
        await work?.value
    }

    private func request(_ target: ForecastTarget) {
        guard canRequest else { return }
        let instant = ContinuousClock.now
        nextRequest = instant + minimumDelay
        nextAutomatic = instant + freshness
        candidates = []
        message = nil
        busy = true
        work = Task {
            defer {
                busy = false
                now = Date()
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

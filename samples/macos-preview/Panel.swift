import AppKit
import SwiftUI

/// The panel's layout scale: a 4 pt grid with named values instead of scattered numbers.
private enum Metrics {
    static let width: CGFloat = 340
    static let padding: CGFloat = 16
    static let section: CGFloat = 12
    static let row: CGFloat = 8
    static let list: CGFloat = 4
    static let table: CGFloat = 2
    static let detailsHeight: CGFloat = 240
    static let hitTarget: CGFloat = 28
    static let fieldInset: CGFloat = 6
    static let maxCandidates = 5
    static let maxHourly = 6
    static let temperatureColumn: CGFloat = 45
    static let rainColumn: CGFloat = 65
}

struct PreviewPanel: View {
    @ObservedObject var model: PreviewModel
    @FocusState private var searchFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: Metrics.section) {
            header
            search
            status
            if let latest = model.latest {
                Divider()
                // Current conditions stay visible; only the long forecast lists scroll.
                CurrentConditions(display: latest, stale: model.stale)
                Divider()
                ScrollView {
                    ForecastDetails(display: latest)
                        // macOS draws overlay scrollers on top of the content.
                        .padding(.trailing, Metrics.padding)
                }
                // A MenuBarExtra window sizes to its content's ideal height and a
                // flexible ScrollView contributes none, so the area needs a fixed height.
                .frame(height: Metrics.detailsHeight)
            } else if !model.busy && model.message == nil && model.candidates.isEmpty && model.recents.isEmpty {
                Text(model.fixtures
                    ? "Enter a place to load sample weather."
                    : "Find a place to request weather from Meridian’s data providers.")
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Divider()
            footer
        }
        .padding(Metrics.padding)
        .frame(width: Metrics.width)
        .onExitCommand {
            // Escape empties the field first; with nothing to clear it dismisses the panel.
            if model.query.isEmpty { NSApp.keyWindow?.close() } else { model.clearSearch() }
        }
        .onAppear {
            searchFocused = true
            model.loadSavedPlaces()
        }
    }

    private var header: some View {
        HStack(spacing: Metrics.row) {
            Text(model.latest?.location ?? "Meridian")
                .font(.headline)
                .lineLimit(1)
                .truncationMode(.tail)
            Spacer(minLength: Metrics.row)
            Button(action: model.toggleSaved) {
                Label(
                    model.isCurrentSaved ? "Remove from saved places" : "Save this place",
                    systemImage: model.isCurrentSaved ? "bookmark.fill" : "bookmark",
                )
                .frame(width: Metrics.hitTarget, height: Metrics.hitTarget)
                .contentShape(Rectangle())
            }
            .labelStyle(.iconOnly)
            .buttonStyle(.borderless)
            .help(model.isCurrentSaved ? "Remove from saved places" : "Save this place")
            .accessibilityLabel(model.isCurrentSaved ? "Remove from saved places" : "Save this place")
            .disabled(model.latest == nil || model.savedBusy)
            Button(action: model.refresh) {
                Label("Refresh", systemImage: "arrow.clockwise")
                    .frame(width: Metrics.hitTarget, height: Metrics.hitTarget)
                    .contentShape(Rectangle())
            }
            .labelStyle(.iconOnly)
            .buttonStyle(.borderless)
            .help("Refresh forecast")
            .accessibilityLabel("Refresh forecast")
            .keyboardShortcut("r")
            .disabled(model.busy || !model.canRefresh)
        }
    }

    private var search: some View {
        HStack(spacing: Metrics.row) {
            TextField("City or place", text: $model.query)
                .textFieldStyle(.roundedBorder)
                .focused($searchFocused)
                .accessibilityLabel("City or place")
                .overlay(alignment: .trailing) {
                    if model.searching {
                        ProgressView().controlSize(.mini).padding(.trailing, Metrics.fieldInset)
                    } else if !model.query.isEmpty {
                        Button(action: model.clearSearch) {
                            Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                        .padding(.trailing, Metrics.fieldInset)
                        .accessibilityLabel("Clear search")
                    }
                }
            Button("Find", action: model.search)
                .keyboardShortcut(.defaultAction)
                .disabled(!model.canSearch || model.searching)
        }
    }

    @ViewBuilder
    private var status: some View {
        if model.busy {
            HStack(spacing: Metrics.row) {
                ProgressView().controlSize(.small)
                Text("Getting forecast…")
                Spacer()
                Button("Cancel", action: model.cancel)
            }
        } else if let pending = model.pendingPlace {
            HStack(spacing: Metrics.row) {
                ProgressView().controlSize(.small)
                Text("Waiting to fetch \(pending)…")
                    .lineLimit(1)
                Spacer()
                Button("Cancel", action: model.cancel)
            }
            .font(.callout)
        }
        if let message = model.message {
            Text(message)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        if !model.candidates.isEmpty {
            VStack(alignment: .leading, spacing: Metrics.list) {
                Text("Matching places")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .accessibilityAddTraits(.isHeader)
                ForEach(Array(model.candidates.prefix(Metrics.maxCandidates).enumerated()), id: \.offset) { _, candidate in
                    placeRow(candidate)
                }
                if model.candidates.count > Metrics.maxCandidates {
                    Text("\(model.candidates.count - Metrics.maxCandidates) more matches. Refine the search.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            if let credit = model.locationCredit {
                Text(credit).font(.caption).foregroundStyle(.secondary)
            }
        } else if model.query.isEmpty && !model.savedPlaces.isEmpty {
            savedSection
        } else if model.query.isEmpty && !model.recents.isEmpty {
            recentsSection
        }
    }

    private var savedSection: some View {
        VStack(alignment: .leading, spacing: Metrics.list) {
            HStack {
                Text("Saved places")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                if model.savedBusy { ProgressView().controlSize(.mini) }
            }
            ForEach(model.savedPlaces.prefix(3)) { place in
                HStack(spacing: Metrics.row) {
                    Button {
                        model.select(.init(name: place.name, latitude: place.latitude, longitude: place.longitude))
                    } label: {
                        Text(place.name)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.borderless)
                    Button {
                        model.removeSaved(place)
                    } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Remove \(place.name)")
                    .disabled(model.savedBusy)
                }
            }
            if model.savedPlaces.count > 3 {
                Text("\(model.savedPlaces.count - 3) more in meridian places.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var recentsSection: some View {
        VStack(alignment: .leading, spacing: Metrics.list) {
            HStack {
                Text("Recent places")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Button("Clear", action: model.clearRecents)
                    .buttonStyle(.borderless)
                    .font(.caption)
            }
            ForEach(model.recents) { candidate in
                placeRow(candidate)
            }
        }
    }

    private func placeRow(_ candidate: CLIReply.Candidate) -> some View {
        Button {
            model.select(candidate)
        } label: {
            Text(candidate.name)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
    }

    private var footer: some View {
        VStack(alignment: .leading, spacing: Metrics.row) {
            Toggle("Refresh automatically every 15 minutes", isOn: $model.automatic)
                .controlSize(.small)
            HStack {
                Text("Meridian CLI \(Bundle.main.object(forInfoDictionaryKey: "MeridianCLIVersion") as? String ?? "unknown")")
                    .foregroundStyle(.secondary)
                Spacer()
                Button("Help") { NSWorkspace.shared.open(Help.page) }
                    .keyboardShortcut("?", modifiers: .command)
                    .help("Open Meridian help in your browser")
                Button("Quit") { NSApplication.shared.terminate(nil) }
                    .keyboardShortcut("q")
            }
        }
        .font(.caption)
    }
}

/// The help for this app is the Meridian Wiki, published from `wiki/` in this repository.
private enum Help {
    static let page = URL(string: "https://github.com/INFORMATION89/Meridian-Engine/wiki/Menu-bar-app")!
}

private struct CurrentConditions: View {
    let display: PreviewModel.Display
    let stale: Bool

    var body: some View {
        let forecast = display.reply
        let current = forecast.current ?? forecast.hourly?.first
        let sky = Sky.describe(current?.condition, daylight: current?.isDay)
        VStack(alignment: .leading, spacing: Metrics.row) {
            if forecast.fixtures == true {
                Label("Sample weather", systemImage: "flask").font(.caption)
            }
            HStack(alignment: .center, spacing: Metrics.section) {
                Image(systemName: sky.icon)
                    .font(.largeTitle)
                    .accessibilityHidden(true)
                Text(Formatting.temperature(current?.temperature))
                    .font(.largeTitle)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                VStack(alignment: .leading) {
                    Text(sky.title)
                    Text("Feels like \(Formatting.temperature(current?.apparentTemperature))")
                        .foregroundStyle(.secondary)
                }
                .font(.callout)
            }
            HStack {
                if let day = forecast.daily?.first {
                    Text("High \(Formatting.temperature(day.temperatureMax)) · Low \(Formatting.temperature(day.temperatureMin))")
                        .lineLimit(1)
                }
                Spacer()
                if stale {
                    Label("Last forecast", systemImage: "clock.arrow.circlepath")
                        .foregroundStyle(.secondary)
                        .help("Showing the last successful forecast")
                        .lineLimit(1)
                }
            }
            .font(.caption)
        }
    }
}

struct ForecastDetails: View {
    let display: PreviewModel.Display

    var body: some View {
        let forecast = display.reply
        let zone = forecast.place.flatMap { TimeZone(identifier: $0.timezone) } ?? .gmt
        VStack(alignment: .leading, spacing: Metrics.section) {
            Text("Hourly").font(.headline).accessibilityAddTraits(.isHeader)
            if let hours = forecast.hourly, !hours.isEmpty {
                VStack(alignment: .leading, spacing: Metrics.table) {
                    ForEach(Array(hours.prefix(Metrics.maxHourly).enumerated()), id: \.offset) { _, hour in
                        let sky = Sky.describe(hour.condition, daylight: hour.isDay)
                        HStack {
                            Text(Formatting.time(hour.time, zone: zone))
                            Spacer()
                            Image(systemName: sky.icon)
                                .accessibilityLabel(sky.title)
                            Text(Formatting.temperature(hour.temperature))
                                .frame(minWidth: Metrics.temperatureColumn, alignment: .trailing)
                            Text(Formatting.rainProbability(hour.precipitationProbability))
                                .foregroundStyle(.secondary)
                                .frame(minWidth: Metrics.rainColumn, alignment: .trailing)
                        }
                        .font(.callout)
                    }
                }
            } else {
                Text("Hourly forecast unavailable.").foregroundStyle(.secondary)
            }
            Divider()
            Text("Daily").font(.headline).accessibilityAddTraits(.isHeader)
            if let days = forecast.daily, !days.isEmpty {
                VStack(alignment: .leading, spacing: Metrics.table) {
                    ForEach(Array(days.enumerated()), id: \.offset) { _, day in
                        let sky = Sky.describe(day.condition)
                        HStack {
                            Text(Formatting.day(day.date, zone: zone))
                            Spacer()
                            Image(systemName: sky.icon)
                                .accessibilityLabel(sky.title)
                            Text("\(Formatting.temperature(day.temperatureMax)) / \(Formatting.temperature(day.temperatureMin))")
                        }
                        .font(.callout)
                    }
                }
            } else {
                Text("Daily forecast unavailable.").foregroundStyle(.secondary)
            }
            Divider()
            if let fetched = forecast.fetchedAt {
                Text("Updated \(Formatting.time(fetched, zone: zone, includeDate: true)) · \(zone.identifier)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Group {
                credit(forecast.attribution.text, url: forecast.attribution.url)
                credit(forecast.attribution.licence, url: forecast.attribution.licenceUrl)
                if let changes = forecast.attribution.changes { Text(changes) }
                if let locationCredit = display.locationCredit { Text(locationCredit) }
            }
            .font(.caption)
            .fixedSize(horizontal: false, vertical: true)
        }
        .monospacedDigit()
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func credit(_ title: String, url: URL) -> some View {
        if url.scheme?.lowercased() == "https", url.host != nil { Link(title, destination: url) }
        else { Text(title) }
    }
}

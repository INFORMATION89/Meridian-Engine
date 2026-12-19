import AppKit
import SwiftUI

@main
struct MeridianDesktopPreview: App {
    @NSApplicationDelegateAdaptor(PreviewLifecycle.self) private var lifecycle

    var body: some Scene {
        MenuBarExtra {
            PreviewPanel(model: lifecycle.model)
        } label: {
            MenuLabel(model: lifecycle.model)
        }
        .menuBarExtraStyle(.window)
    }
}

@MainActor
final class PreviewLifecycle: NSObject, NSApplicationDelegate {
    let model = PreviewModel(
        runner: CommandRunner(executable: Bundle.main.bundleURL
            .appendingPathComponent("Contents/Helpers/meridian.app/Contents/MacOS/meridian")),
        fixtures: ProcessInfo.processInfo.arguments.contains("--fixtures")
    )

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        Task {
            await model.stop()
            sender.reply(toApplicationShouldTerminate: true)
        }
        return .terminateLater
    }
}

// The menu bar is 24 pt tall and can be crowded, so the label stays a short
// symbol plus the temperature. A plain HStack is used instead of Label so the
// temperature is never dropped by an icon-only label style.
private struct MenuLabel: View {
    @ObservedObject var model: PreviewModel

    private var reading: CLIReply.Reading? {
        model.latest?.reply.current ?? model.latest?.reply.hourly?.first
    }

    var body: some View {
        let sky = Sky.describe(reading?.condition, daylight: reading?.isDay)
        HStack(spacing: 4) {
            Image(systemName: sky.icon)
            if let temperature = Formatting.menuBarTemperature(reading?.temperature) {
                Text(temperature).monospacedDigit()
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Formatting.menuBarAccessibility(
            condition: reading?.condition, daylight: reading?.isDay, temperature: reading?.temperature))
    }
}

private struct PreviewPanel: View {
    @ObservedObject var model: PreviewModel
    @FocusState private var searchFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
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
                }
                .frame(maxHeight: 240)
            } else if !model.busy && model.message == nil {
                Text(model.fixtures
                    ? "Enter a place to load sample weather."
                    : "Find a place to request weather from Meridian’s data providers.")
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Divider()
            footer
        }
        .padding(14)
        .frame(width: 340)
        .onAppear { searchFocused = true }
    }

    private var header: some View {
        HStack(spacing: 8) {
            Text(model.latest?.location ?? "Meridian")
                .font(.headline)
                .lineLimit(1)
                .truncationMode(.tail)
            Spacer(minLength: 8)
            Button(action: model.refresh) {
                Label("Refresh", systemImage: "arrow.clockwise")
                    .frame(width: 22, height: 22)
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
        HStack(spacing: 8) {
            TextField("City or place", text: $model.query)
                .textFieldStyle(.roundedBorder)
                .focused($searchFocused)
                .accessibilityLabel("City or place")
            Button("Find", action: model.search)
                .keyboardShortcut(.defaultAction)
                .disabled(!model.canRequest || !model.canSearch)
        }
    }

    @ViewBuilder
    private var status: some View {
        if model.busy {
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Getting forecast…")
                Spacer()
                Button("Cancel", action: model.cancel)
            }
        }
        if let message = model.message {
            Text(message)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        if !model.candidates.isEmpty {
            VStack(alignment: .leading, spacing: 4) {
                Text("Matching places")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .accessibilityAddTraits(.isHeader)
                ForEach(Array(model.candidates.enumerated()), id: \.offset) { _, candidate in
                    Button {
                        model.select(candidate)
                    } label: {
                        Text(candidate.name)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.borderless)
                    .disabled(!model.canRequest)
                }
            }
            if let credit = model.locationCredit {
                Text(credit).font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    private var footer: some View {
        VStack(alignment: .leading, spacing: 8) {
            Toggle("Refresh automatically every 15 minutes", isOn: $model.automatic)
                .controlSize(.small)
            HStack {
                Text("Meridian CLI \(Bundle.main.object(forInfoDictionaryKey: "MeridianCLIVersion") as? String ?? "unknown")")
                    .foregroundStyle(.secondary)
                Spacer()
                Button("Quit") { NSApplication.shared.terminate(nil) }
                    .keyboardShortcut("q")
            }
        }
        .font(.caption)
    }
}

private struct CurrentConditions: View {
    let display: PreviewModel.Display
    let stale: Bool

    var body: some View {
        let forecast = display.reply
        let current = forecast.current ?? forecast.hourly?.first
        let sky = Sky.describe(current?.condition, daylight: current?.isDay)
        VStack(alignment: .leading, spacing: 6) {
            if forecast.fixtures == true {
                Label("Sample weather", systemImage: "flask").font(.caption)
            }
            HStack(alignment: .center, spacing: 12) {
                Image(systemName: sky.icon)
                    .font(.largeTitle)
                    .accessibilityHidden(true)
                Text(Formatting.temperature(current?.temperature))
                    .font(.largeTitle)
                    .monospacedDigit()
                VStack(alignment: .leading) {
                    Text(sky.title)
                    Text("Feels like \(Formatting.temperature(current?.apparentTemperature))")
                        .foregroundStyle(.secondary)
                }
                .font(.callout)
            }
            HStack {
                if let day = forecast.daily?.first {
                    Text("High \(Formatting.temperature(day.temperatureMax))   Low \(Formatting.temperature(day.temperatureMin))")
                }
                Spacer()
                if stale {
                    Label("Last forecast", systemImage: "clock.arrow.circlepath")
                        .foregroundStyle(.secondary)
                        .help("Showing the last successful forecast")
                }
            }
            .font(.caption)
        }
    }
}

private struct ForecastDetails: View {
    let display: PreviewModel.Display

    var body: some View {
        let forecast = display.reply
        let zone = forecast.place.flatMap { TimeZone(identifier: $0.timezone) } ?? .gmt
        VStack(alignment: .leading, spacing: 10) {
            Text("Hourly").font(.subheadline.bold()).accessibilityAddTraits(.isHeader)
            if let hours = forecast.hourly, !hours.isEmpty {
                ForEach(Array(hours.prefix(6).enumerated()), id: \.offset) { _, hour in
                    HStack {
                        Text(Formatting.time(hour.time, zone: zone))
                        Spacer()
                        Image(systemName: Sky.describe(hour.condition, daylight: hour.isDay).icon)
                            .accessibilityLabel(Sky.describe(hour.condition, daylight: hour.isDay).title)
                        Text(Formatting.temperature(hour.temperature))
                            .frame(minWidth: 45, alignment: .trailing)
                        Text(Formatting.rainProbability(hour.precipitationProbability))
                            .foregroundStyle(.secondary)
                            .frame(minWidth: 65, alignment: .trailing)
                    }
                    .font(.callout)
                }
            } else {
                Text("Hourly forecast unavailable.").foregroundStyle(.secondary)
            }
            Divider()
            Text("Daily").font(.subheadline.bold()).accessibilityAddTraits(.isHeader)
            if let days = forecast.daily, !days.isEmpty {
                ForEach(Array(days.enumerated()), id: \.offset) { _, day in
                    HStack {
                        Text(Formatting.day(day.date, zone: zone))
                        Spacer()
                        Image(systemName: Sky.describe(day.condition).icon)
                            .accessibilityLabel(Sky.describe(day.condition).title)
                        Text("\(Formatting.temperature(day.temperatureMax)) / \(Formatting.temperature(day.temperatureMin))")
                    }
                    .font(.callout)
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

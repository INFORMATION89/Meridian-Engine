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

private struct MenuLabel: View {
    @ObservedObject var model: PreviewModel

    var body: some View {
        let reading = model.latest?.reply.current
        Label(
            temperature(reading?.temperature),
            systemImage: sky(reading?.condition, daylight: reading?.isDay).icon
        )
        .accessibilityLabel("Meridian \(temperature(reading?.temperature))")
    }
}

private struct PreviewPanel: View {
    @ObservedObject var model: PreviewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(model.latest?.location ?? "Meridian").font(.headline)
                Spacer()
                Button(action: model.refresh) { Label("Refresh", systemImage: "arrow.clockwise") }
                    .labelStyle(.iconOnly)
                    .help("Refresh forecast")
                    .disabled(model.busy || !model.canRefresh)
            }
            HStack {
                TextField("City or place", text: $model.query)
                    .onSubmit(model.search)
                Button("Find", action: model.search)
                    .disabled(!model.canRequest || !model.canSearch)
            }

            if model.busy {
                HStack {
                    ProgressView().controlSize(.small)
                    Text("Getting forecast…")
                    Spacer()
                    Button("Cancel", action: model.cancel)
                }
            }
            if let message = model.message {
                Text(message).foregroundStyle(.secondary)
            }
            if !model.candidates.isEmpty {
                ForEach(Array(model.candidates.enumerated()), id: \.offset) { _, candidate in
                    Button(candidate.name) { model.select(candidate) }
                        .disabled(!model.canRequest)
                }
                if let credit = model.locationCredit {
                    Text(credit).font(.caption).foregroundStyle(.secondary)
                }
            }
            if let latest = model.latest {
                ScrollView {
                    ForecastView(display: latest, stale: model.stale)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(maxHeight: 385)
            } else if !model.busy && model.message == nil {
                Text(model.fixtures ? "Enter a place to load sample weather." : "Find a place to request weather from Meridian’s data providers.")
                    .foregroundStyle(.secondary)
            }

            Divider()
            Toggle("Refresh automatically every 15 minutes", isOn: $model.automatic)
                .controlSize(.small)
            HStack {
                Text("Meridian CLI \(Bundle.main.object(forInfoDictionaryKey: "MeridianCLIVersion") as? String ?? "unknown")")
                    .foregroundStyle(.secondary)
                Spacer()
                Button("Quit") { NSApplication.shared.terminate(nil) }
                    .keyboardShortcut("q")
            }
            .font(.caption)
        }
        .padding(14)
        .frame(width: 340)
    }
}

private struct ForecastView: View {
    let display: PreviewModel.Display
    let stale: Bool

    var body: some View {
        let forecast = display.reply
        let current = forecast.current
        let conditions = sky(current?.condition, daylight: current?.isDay)
        let zone = forecast.place.flatMap { TimeZone(identifier: $0.timezone) } ?? .gmt
        VStack(alignment: .leading, spacing: 10) {
            if forecast.fixtures == true {
                Label("Sample weather", systemImage: "flask").font(.caption)
            }
            if stale {
                Label("Showing the last successful forecast", systemImage: "clock.arrow.circlepath")
                    .font(.caption).foregroundStyle(.secondary)
            }
            HStack(alignment: .center, spacing: 12) {
                Image(systemName: conditions.icon).font(.title)
                    .accessibilityHidden(true)
                Text(temperature(current?.temperature)).font(.largeTitle).monospacedDigit()
                VStack(alignment: .leading) {
                    Text(conditions.title)
                    Text("Feels like \(temperature(current?.apparentTemperature))")
                        .foregroundStyle(.secondary)
                }
                .font(.callout)
            }
            if let day = forecast.daily?.first {
                Text("High \(temperature(day.temperatureMax))  Low \(temperature(day.temperatureMin))")
                    .font(.callout)
            }
            Divider()
            Text("Hourly").font(.subheadline.bold())
            if let hours = forecast.hourly, !hours.isEmpty {
                ForEach(Array(hours.prefix(6).enumerated()), id: \.offset) { _, hour in
                    HStack {
                        Text(format(hour.time, zone: zone))
                        Spacer()
                        Image(systemName: sky(hour.condition, daylight: hour.isDay).icon)
                            .accessibilityLabel(sky(hour.condition, daylight: hour.isDay).title)
                        Text(temperature(hour.temperature)).frame(minWidth: 45, alignment: .trailing)
                        Text(rainProbability(hour.precipitationProbability))
                            .foregroundStyle(.secondary)
                            .frame(minWidth: 65, alignment: .trailing)
                    }
                    .font(.callout).monospacedDigit()
                }
            } else {
                Text("Hourly forecast unavailable.").foregroundStyle(.secondary)
            }
            Divider()
            Text("Daily").font(.subheadline.bold())
            if let days = forecast.daily, !days.isEmpty {
                ForEach(Array(days.enumerated()), id: \.offset) { _, day in
                    HStack {
                        Text(day.date)
                        Spacer()
                        Image(systemName: sky(day.condition).icon)
                            .accessibilityLabel(sky(day.condition).title)
                        Text("\(temperature(day.temperatureMax)) / \(temperature(day.temperatureMin))")
                    }
                    .font(.callout).monospacedDigit()
                }
            } else {
                Text("Daily forecast unavailable.").foregroundStyle(.secondary)
            }
            Divider()
            if let fetched = forecast.fetchedAt {
                Text("Updated \(format(fetched, zone: zone, includeDate: true)) · \(zone.identifier)")
            }
            credit(forecast.attribution.text, url: forecast.attribution.url)
            credit(forecast.attribution.licence, url: forecast.attribution.licenceUrl)
            if let changes = forecast.attribution.changes { Text(changes) }
            if let locationCredit = display.locationCredit { Text(locationCredit) }
        }
        .font(.caption)
    }

    @ViewBuilder
    private func credit(_ title: String, url: URL) -> some View {
        if url.scheme?.lowercased() == "https", url.host != nil { Link(title, destination: url) }
        else { Text(title) }
    }
}

private func format(_ date: Date, zone: TimeZone, includeDate: Bool = false) -> String {
    let formatter = DateFormatter()
    formatter.timeZone = zone
    formatter.dateStyle = includeDate ? .medium : .none
    formatter.timeStyle = .short
    return formatter.string(from: date)
}

private func temperature(_ celsius: Double?) -> String {
    guard let celsius, celsius.isFinite else { return "—" }
    return "\(celsius.formatted(.number.precision(.fractionLength(0))))°C"
}

private func rainProbability(_ value: Double?) -> String {
    guard let value, (0...100).contains(value) else { return "Rain —" }
    return "Rain \(Int(value.rounded()))%"
}

private func sky(_ condition: String?, daylight: Bool? = nil) -> (title: String, icon: String) {
    let icon: String
    switch condition {
    case "clear": icon = daylight == false ? "moon.stars.fill" : "sun.max.fill"
    case "mainly_clear", "partly_cloudy": icon = daylight == false ? "cloud.moon.fill" : "cloud.sun.fill"
    case "overcast": icon = "cloud.fill"
    case "fog", "rime_fog": icon = "cloud.fog.fill"
    case let value? where value.hasPrefix("thunderstorm"): icon = "cloud.bolt.rain.fill"
    case let value? where value.hasPrefix("snow"): icon = "cloud.snow.fill"
    case let value? where value.hasPrefix("freezing"): icon = "cloud.sleet.fill"
    case let value? where value.hasPrefix("rain"), let value? where value.hasPrefix("drizzle"):
        icon = "cloud.rain.fill"
    default: return ("Conditions unavailable", "cloud")
    }
    return (condition?.replacingOccurrences(of: "_", with: " ").capitalized ?? "Conditions unavailable", icon)
}

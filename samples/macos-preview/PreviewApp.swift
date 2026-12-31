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

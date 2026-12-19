import Foundation

/// Presentation helpers shared by the menu bar label and the preview panel.
enum Formatting {
    /// Full temperature for the panel, such as "23°C"; an em dash when the value is missing.
    static func temperature(_ celsius: Double?) -> String {
        guard let celsius, celsius.isFinite else { return "—" }
        return "\(celsius.formatted(.number.precision(.fractionLength(0))))°C"
    }

    /// Short temperature for the menu bar, where space is limited: "23°".
    static func menuBarTemperature(_ celsius: Double?) -> String? {
        guard let celsius, celsius.isFinite else { return nil }
        return "\(celsius.formatted(.number.precision(.fractionLength(0))))°"
    }

    static func rainProbability(_ value: Double?) -> String {
        guard let value, (0...100).contains(value) else { return "Rain —" }
        return "Rain \(Int(value.rounded()))%"
    }

    static func time(_ date: Date, zone: TimeZone, includeDate: Bool = false) -> String {
        let formatter = DateFormatter()
        formatter.timeZone = zone
        // A template (not a date/time style) keeps seconds out of the output even
        // when the process inherits an unusual locale from its environment.
        formatter.setLocalizedDateFormatFromTemplate(includeDate ? "yMMMd j:mm" : "j:mm")
        return formatter.string(from: date)
    }

    /// Turns the CLI's calendar date (yyyy-MM-dd) into a short localized label.
    static func day(_ calendarDate: String, zone: TimeZone) -> String {
        let input = DateFormatter()
        input.calendar = Calendar(identifier: .gregorian)
        input.locale = Locale(identifier: "en_US_POSIX")
        input.timeZone = zone
        input.dateFormat = "yyyy-MM-dd"
        guard let date = input.date(from: calendarDate) else { return calendarDate }
        let output = DateFormatter()
        output.timeZone = zone
        output.setLocalizedDateFormatFromTemplate("EEE MMM d")
        return output.string(from: date)
    }

    static func menuBarAccessibility(condition: String?, daylight: Bool?, temperature: Double?) -> String {
        let sky = Sky.describe(condition, daylight: daylight)
        let reading = temperature.map {
            "\($0.formatted(.number.precision(.fractionLength(0)))) degrees Celsius"
        } ?? "no reading"
        return "Meridian, \(sky.title), \(reading)"
    }
}

/// Maps Meridian condition codes to SF Symbol names and readable titles.
enum Sky {
    static func describe(_ condition: String?, daylight: Bool? = nil) -> (title: String, icon: String) {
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
}

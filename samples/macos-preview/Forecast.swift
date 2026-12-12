import Foundation

struct CLIReply: Decodable, Sendable {
    struct Credit: Decodable, Sendable {
        let text: String
        let url: URL
        let licence: String
        let licenceUrl: URL
        let changes: String?
    }

    struct Candidate: Decodable, Identifiable, Sendable {
        let name: String
        let latitude: Double
        let longitude: Double
        var id: String { "\(name):\(latitude):\(longitude)" }
    }

    struct Failure: Decodable, Sendable {
        let code: String
        let candidates: [Candidate]?

        var message: String {
            switch code {
            case "offline": "Meridian could not reach the forecast service."
            case "timeout": "The forecast request timed out."
            case "rate_limited": "The forecast service asked Meridian to wait."
            case "not_found": "No matching place was found."
            case "ambiguous": "Choose a matching place."
            case "bad_response": "The forecast service returned unusable data."
            default: "Meridian could not complete the request."
            }
        }
    }

    struct Place: Decodable, Sendable {
        let name: String
        let latitude: Double
        let longitude: Double
        let timezone: String
    }

    struct Reading: Decodable, Identifiable, Sendable {
        let time: Date
        let condition: String?
        let isDay: Bool?
        let temperature: Double?
        let apparentTemperature: Double?
        let precipitationProbability: Double?
        var id: Date { time }
    }

    struct Day: Decodable, Identifiable, Sendable {
        // A forecast calendar date, independent of the Mac's time zone.
        let date: String
        let condition: String?
        let temperatureMax: Double?
        let temperatureMin: Double?
        var id: String { date }
    }

    struct Units: Decodable, Sendable {
        let temperature: String
    }

    let schema: String
    let fixtures: Bool?
    let error: Failure?
    let units: Units?
    let place: Place?
    let fetchedAt: Date?
    let current: Reading?
    let hourly: [Reading]?
    let daily: [Day]?
    let attribution: Credit
    let locationAttribution: String?

    static func decode(_ bytes: Data, status: Int32) throws -> CLIReply {
        let header = try JSONDecoder().decode(Header.self, from: bytes)
        guard header.schema == "meridian-cli/2" else { throw PreviewError.incompatible }

        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let reply = try decoder.decode(Self.self, from: bytes)
        if status == 0 || status == 1 {
            guard reply.error == nil, let place = reply.place,
                  TimeZone(identifier: place.timezone) != nil,
                  reply.fetchedAt != nil, reply.units?.temperature == "°C",
                  reply.current != nil || !(reply.hourly ?? []).isEmpty || !(reply.daily ?? []).isEmpty
            else { throw PreviewError.invalidOutput }
        } else if reply.error == nil {
            throw PreviewError.invalidOutput
        }
        return reply
    }

    private struct Header: Decodable { let schema: String }
}

enum PreviewError: Error {
    case unavailable, timedOut, outputLimit, incompatible, invalidOutput

    var message: String {
        switch self {
        case .unavailable: "The built-in Meridian CLI could not start."
        case .timedOut: "The forecast request timed out."
        case .outputLimit, .invalidOutput: "Meridian returned unusable forecast output."
        case .incompatible: "This preview needs the Meridian CLI forecast schema meridian-cli/2."
        }
    }
}

enum ForecastTarget: Sendable {
    case query(String)
    case coordinates(CLIReply.Candidate, locationCredit: String?)

    func arguments(fixtures: Bool) -> [String] {
        let base = ["forecast", "--json", "--units", "metric", "--model", "best", "--hours", "12", "--days", "5"]
        let location: [String]
        switch self {
        case .query(let name): location = [name]
        case .coordinates(let place, _): location = [String(place.latitude), String(place.longitude)]
        }
        return base + (fixtures ? ["--fixtures"] : []) + location
    }
}

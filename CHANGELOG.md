# Changelog

## 0.1.0 (not released yet)

First version.

### Added

- Forecasts from Open-Meteo: current conditions, apparent temperature, hourly and daily values, up to 10 days.
- Models: Open-Meteo Best Match, NOAA GFS, ECMWF IFS, and an experimental equal-weight blend of GFS and IFS.
- Optional AccuWeather forecasts with your own API key.
- Air quality from Open-Meteo, based on Copernicus data, with pollen in Europe in season.
- Place search by name, with GeoNames data through Open-Meteo.
- Official alerts from Mexico's SMN and the US National Weather Service.
- Optional saved forecasts on Android and JVM desktop.
- The `meridian` command for macOS, Windows and Linux.
- An iOS XCFramework.

### Known limits

- The API can still change.
- Nothing has been tested on physical Android or iOS devices.
- iOS has no saved forecasts.
- The command-line packages are not signed with a developer certificate or notarized.
- Open-Meteo's free service is for non-commercial use.

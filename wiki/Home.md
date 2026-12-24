# Meridian help

Meridian gets weather forecasts, finds places and reads official weather alerts. It talks to the weather providers straight from your computer, so you don't need an account.

You can use it three ways:

| You want to… | Use | Read |
| --- | --- | --- |
| See the weather from the Mac menu bar | Meridian Desktop Preview | [Menu bar app](Menu-bar-app) |
| Get a forecast in Terminal or a script | The `meridian` command | [Command line](Command-line) |
| Show Meridian's data in your own app | The Meridian library | [Use Meridian in an app](Use-Meridian-in-an-app) |

**Status:** experimental. The menu bar app is an internal preview, the command line runs on macOS, Windows and Linux, and the library can still change between versions. There is no public release yet.

## Good to know

- Forecasts come from [Open-Meteo](https://open-meteo.com/) and place names from [GeoNames](https://www.geonames.org/). Rain alerts for Mexico come from the Servicio Meteorológico Nacional (SMN). [Where the data comes from](Where-the-data-comes-from) explains what Meridian sends and what it keeps.
- Official alerts cover Mexico only for now. Elsewhere Meridian tells you the place isn't covered instead of showing nothing.
- Meridian is not an official warning service. In an emergency, follow your local authorities.

If something doesn't work, start with [Fixing problems](Fixing-problems).

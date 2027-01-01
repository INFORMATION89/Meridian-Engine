# Where the data comes from

| Data | Source | Covers |
| --- | --- | --- |
| Forecasts | [Open-Meteo](https://open-meteo.com/): its best match, NOAA GFS and ECMWF IFS | Worldwide, up to 10 days |
| Air quality and European pollen | [Copernicus Atmosphere Monitoring Service](https://atmosphere.copernicus.eu/), through Open-Meteo | Air quality worldwide; pollen in Europe, in season |
| Place names | [GeoNames](https://www.geonames.org/), through Open-Meteo | Worldwide |
| Official alerts | [SMN](https://smn.conagua.gob.mx/), Mexico's national weather service | Rain alerts in Mexico |
| Official alerts | [US National Weather Service](https://www.weather.gov/) | Alerts in the US and its territories |

Meridian returns source credits with its results. Show the credits for each source used. The free Open-Meteo service is for non-commercial use. Anyone using Meridian commercially needs to check its [terms](https://open-meteo.com/en/terms) first.

## What Meridian sends

- When you search for a place, Meridian sends the name you typed to Open-Meteo's geocoding.
- When you ask for a forecast, it sends the place's coordinates, rounded to two decimal places, to Open-Meteo.
- When you ask for air quality, it sends the place's coordinates, rounded to two decimal places, to Open-Meteo.
- With your own AccuWeather key, Meridian sends the place's coordinates, rounded to two decimal places, to AccuWeather. The key goes only to AccuWeather.
- When you ask for alerts in Mexico, Meridian contacts SMN without sending your coordinates. For US alerts it sends the place rounded to two decimal places to NWS. Within 5 km of the US and Mexico border, it asks both. Outside covered areas it sends nothing.
- Near a warning boundary, the rounded NWS point can fall on the other side by up to about 0.75 km. A `PARTIAL` result means only one of the two sources answered. More alerts may be missing. Use the returned attributions for the sources that answered.

The menu bar app makes no request until you search, and refreshes on its own only if you turn that on.

## What Meridian keeps

- Meridian has no account, no tracking and no usage reports.
- Saved places are kept in a small file on your computer: `~/.config/meridian/places.json` on macOS and Linux, or in the folder set by `MERIDIAN_HOME`. It holds only the names and coordinates you saved. Delete it, or run `meridian places clear`, to remove them.
- The menu bar app keeps the last forecast and recent places in memory and forgets them when you quit.
- The command line keeps no forecasts.

## How far to trust a forecast

A forecast is the provider's model output, converted to your units. Meridian marks values the provider didn't send instead of guessing them. The `blend` average of two models is still being evaluated, so treat it as a comparison. Meridian is not an official warning service: for warnings in an emergency, follow your local authorities.

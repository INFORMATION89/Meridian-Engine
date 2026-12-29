# Where the data comes from

| Data | Source | Covers |
| --- | --- | --- |
| Forecasts | [Open-Meteo](https://open-meteo.com/): its best match, NOAA GFS and ECMWF IFS | Worldwide, up to 10 days |
| Place names | [GeoNames](https://www.geonames.org/), through Open-Meteo | Worldwide |
| Official alerts | [SMN](https://smn.conagua.gob.mx/), Mexico's national weather service | Rain alerts in Mexico |

Meridian shows these credits under every forecast. The free Open-Meteo service is for non-commercial use. Anyone using Meridian commercially needs to check its [terms](https://open-meteo.com/en/terms) first.

## What Meridian sends

- When you search for a place, Meridian sends the name you typed to the place search.
- When you ask for a forecast, it sends the place's coordinates to Open-Meteo.
- When you ask for alerts in Mexico, it contacts SMN. Outside Mexico it sends nothing.

The menu bar app makes no request until you search, and refreshes on its own only if you turn that on.

## What Meridian keeps

- Meridian has no account, no tracking and no usage reports.
- Saved places are kept in a small file on your computer: `~/.config/meridian/places.json` on macOS and Linux, or in the folder set by `MERIDIAN_HOME`. It holds only the names and coordinates you saved. Delete it, or run `meridian places clear`, to remove them.
- The menu bar app keeps the last forecast and recent places in memory and forgets them when you quit.
- The command line keeps no forecasts.

## How far to trust a forecast

A forecast is the provider's model output, converted to your units. Meridian marks values the provider didn't send instead of guessing them. The `blend` average of two models is still being evaluated, so treat it as a comparison. Meridian is not an official warning service: for warnings in an emergency, follow your local authorities.

# Data source credits

Meridian's Android library sends requests to these free services. Your app must show these credits wherever it shows the data. Meridian also returns the exact credit text with every result (the `attributions` field).

| Data | Credit text | Link | Licence |
|---|---|---|---|
| Forecasts (Open-Meteo) | Weather data by Open-Meteo.com | https://open-meteo.com/ | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Units are converted by Meridian. Free for non-commercial use only. |
| Air quality (CAMS, through Open-Meteo) | Contains modified Copernicus Atmosphere Monitoring Service information [year of the data]. Neither the European Commission nor ECMWF is responsible for any use that may be made of the Copernicus information or data it contains. Show it together with the Open-Meteo credit. | https://atmosphere.copernicus.eu/ | [Licence to use Copernicus Products](https://ads.atmosphere.copernicus.eu/licences/licence-to-use-copernicus-products). Modelled values, not station readings. |
| City search (GeoNames, through Open-Meteo) | Location data based on GeoNames | https://www.geonames.org | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| Mexico weather alerts (SMN) | Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0 | https://smn.conagua.gob.mx | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Alerts are filtered to the place and ordered; their text is not altered. |
| US weather alerts (NWS) | Alerts: US National Weather Service, public domain | https://www.weather.gov/ | Public domain. Alerts are ordered; their text is not altered. |
| AccuWeather (optional, needs your own key) | Weather data by AccuWeather. Show AccuWeather's name and logo, linked to https://www.accuweather.com/. | https://www.accuweather.com/ | Optional. Meridian ships no key; the user supplies one. Used under [AccuWeather's terms](https://developer.accuweather.com/documentation/terms-of-use). |

For US alerts Meridian sends the place rounded to two decimal places to NWS. Near a warning boundary the rounded point can fall on the other side by up to about 0.75 km. Near the US and Mexico border, `PARTIAL` means one source did not answer. Show the credits returned with the result.

Meridian itself is under the Apache License 2.0 (`LICENSE`). Notices for the libraries it uses are in `THIRD-PARTY-NOTICES.md`.

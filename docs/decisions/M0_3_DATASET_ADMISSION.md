# M0.3 dataset admission: first Mexico sample

**Status:** approved by the owner, 2026-11-28 (`continue.md` task 15).  
**Covers:** spec `docs/specs/M0_3_VERIFICATION_FOUNDATION.md` section 8 (dataset admission and legal review).  
**Method:** official documentation and terms pages only, read on 2026-11-28 through the session shell (no data APIs called, no data downloaded). Quotes are word for word.

## Decision

| Role | Source | How it is used |
|---|---|---|
| Issued forecasts | **Open-Meteo Single Runs API** (ECMWF IFS HRES 9 km, runs from 2024-03-14) | A small extract (a few runs, a few points in Mexico) may be committed as a test fixture, with the credit "Weather data by Open-Meteo.com" and a link. |
| Observations | **NOAA NCEI Integrated Surface Database (Global Hourly)**, Mexican stations | **Never committed to Git.** A short documented step downloads the chosen station files, and an integrity manifest (hashes, station ids, period, access date) pins them. Automated tests use small synthetic observation fixtures. |
| Not used now | Mexico SMN/CONAGUA direct data | Its terms pages could not be read from this environment, so it is not admitted. |
| Excluded | Open-Meteo Historical Forecast API | It stitches the first hours of each run into one series, so it is not an issued forecast (spec section 3.1). |

**Evaluation window:** a period where both sources overlap. ISD's Mexican stations currently end in August 2025 (for example station 766793, Mexico City), and IFS single runs start on 2024-03-14, so the first window falls between them. Task 16 picks it. It should include rainy-season weeks, so that precipitation is tested.

## Facts and sources

**Open-Meteo**
- Licence: "API data are offered under Attribution 4.0 International (CC BY 4.0)". The credit it asks for is "Weather data by Open-Meteo.com", with a link. https://open-meteo.com/en/licence
- Terms: "You may only use the free API services for non-commercial purposes." Its examples of non-commercial use include "Private or non-profit websites or apps that do not have subscriptions or advertising." Meridian is free, open source and has no ads or subscriptions (owner decision). Free-tier limits: under 10,000 calls a day, 5,000 an hour and 600 a minute. https://open-meteo.com/en/terms
- Single Runs: it lets you "request the exact forecast issued at a specific initialisation time". IFS HRES is available from 2024-03-14; other models from 2026-04-02. https://open-meteo.com/en/docs/single-runs-api
- Historical Forecast API: "Each run's first few hours are stitched into a continuous hourly timeseries", so it is not as-issued. https://open-meteo.com/en/docs/historical-forecast-api
- Upstream model licences are listed per provider on the licence page. The ECMWF entry is marked CC-BY. The upstream pages themselves were not opened.

**NOAA NCEI ISD**
- Product page and access over HTTPS, with no key: https://www.ncei.noaa.gov/products/land-based-station/integrated-surface-database
- Requested citation: "NOAA National Centers for Environmental Information (2001): Global Surface Hourly [indicate subset used]. NOAA National Centers for Environmental Information. [access date]". https://www.ncei.noaa.gov/access/metadata/landing-page/bin/iso?id=gov.noaa.ncdc:C00532
- Station list: about 40 Mexican stations, with the latest end dates in August 2025. https://www.ncei.noaa.gov/pub/data/noaa/isd-history.txt
- **No explicit redistribution statement was found.** Mexican records reach ISD through international exchange from Mexico's weather service, whose terms were not readable. This is why the observations stay out of Git (owner decision).

## Consequences
- The real-data baseline report (task 21) is reproduced by downloading the ISD files with the documented step and checking them against the manifest. CI tests do not need the network.
- If Meridian ever became commercial, Open-Meteo's free tier would no longer apply. The owner has decided Meridian stays free and open source.
- Before M1 uses Open-Meteo for live forecasts, the same terms apply. The owner already set that goal (`continue.md`, "Product goal after M0.3").

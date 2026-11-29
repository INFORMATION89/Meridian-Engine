# M0.3 sample dataset: Mexico, July 2025 (version 0.1.0)

A small, versioned sample of **issued forecasts** and **observations** for the M0.3 verification
foundation (`docs/specs/M0_3_VERIFICATION_FOUNDATION.md`, `docs/decisions/M0_3_DATASET_ADMISSION.md`).
It is test evidence, not a weather product. Nothing here is used by the Meridian engine at runtime.

## What is in it

| Part | Where | In Git? |
|---|---|---|
| Issued forecasts: ECMWF IFS HRES through the Open-Meteo Single Runs API. Seven 00Z runs (14 to 20 July 2025), three points, 72 hourly steps each, `temperature_2m` and `precipitation`. Saved exactly as the API returned them. | `forecasts/` | Yes (CC BY 4.0, credit below) |
| Observations: NOAA NCEI Integrated Surface Database (Global Hourly), stations 766793 (Mexico City), 766133 (Guadalajara), 766913 (Veracruz), 14 to 23 July 2025. | `local/observations/` (created by `fetch.py observations`) | **No.** No redistribution statement was found, so these are pinned by hash and retrieved on demand. |
| Synthetic observations for automated tests: a made-up station with a missing value and an implausible spike. | `synthetic_observations/` | Yes (contains no real data) |
| Integrity manifest: versions, file hashes and sizes, request URLs, station ids, period, access date, licences, known limits. | `manifest.json` | Yes |

The window is the rainy season (July), where Open-Meteo's IFS single runs (from 14 March 2024) overlap
the end of ISD's Mexican records (August 2025), so precipitation is tested. Each forecast file keeps the
run time, the grid point the API actually used (its coordinates and elevation) and the units.

## Commands

```bash
python3 datasets/m0_3_mexico_sample/fetch.py verify                       # offline: committed files match the manifest
python3 datasets/m0_3_mexico_sample/fetch.py observations                 # network: fetch only the local NCEI files and check their pinned hashes
python3 datasets/m0_3_mexico_sample/fetch.py build                        # network: re-retrieve the whole sample and rewrite the manifest
python3 datasets/m0_3_mexico_sample/fetch.py verify --require-observations  # offline: also check the local NCEI files
python3 -m unittest discover -s datasets/m0_3_mexico_sample               # the offline tests (run in CI)
```

`observations` and `build` are the only steps that use the network (hosts `single-runs-api.open-meteo.com` and
`www.ncei.noaa.gov`). It is not a general downloader: it fetches this one sample. If NCEI revises its
records, the observation hashes change and `observations` (or `verify --require-observations`) reports
it; compare row counts before accepting a new manifest. To reproduce a report, use `observations`:
`build` rewrites the manifest and the committed forecasts.

## Credit and terms

- Forecasts: **Weather data by Open-Meteo.com** (https://open-meteo.com/), licence CC BY 4.0
  (https://open-meteo.com/en/licence). Free API use is for non-commercial purposes
  (https://open-meteo.com/en/terms); Meridian is free and open source.
- Observations: NOAA National Centers for Environmental Information (2001): Global Surface Hourly
  [Mexican stations 766793, 766133, 766913, 2025-07-14 to 2025-07-23]. NOAA National Centers for
  Environmental Information. Access date: see `access_date_utc` in `manifest.json`.

## Known limits

- Three stations only; Veracruz reports fewer hours than the other two.
- ISD precipitation (`AA1`) appears only on some reports, so a missing value is not zero.
- One 00Z run per day and one model, so this cannot support claims about forecast skill in general.
- A passing check here proves the files match the manifest, not that the data is meteorologically correct.

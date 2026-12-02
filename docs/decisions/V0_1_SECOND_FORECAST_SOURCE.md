# v0.1 second forecast source proposal

**Status:** Proposed for owner review, 2026-12-02. Task 33 in [continue.md](../../continue.md).

## Recommendation

Use two explicitly selected global models through Open-Meteo for the first blend trial: NOAA GFS Global and ECMWF IFS HRES 9 km. Both cover Mexico and the planned 10-day window. They are produced by different forecasting centers and share one delivery service and some Open-Meteo processing. This gives Meridian two identifiable model inputs for evaluation and leaves Open-Meteo as a common outage and rate-limit dependency.

Keep the existing M1 forecast path available for the live smoke check and as a comparison baseline. Open-Meteo documents that its default `best_match` already draws on ICON, GFS, and IFS. Blending that output with GFS or IFS would risk counting the same model twice. For blend evaluation, keep both explicit models individually visible and give each model's values their own provenance. [Best Match and model availability](https://open-meteo.com/en/docs#best_match_model_selection), [GFS forecast](https://open-meteo.com/en/docs/gfs-api), [IFS forecast](https://open-meteo.com/en/docs/ecmwf-api).

## Candidates

| Candidate | Mexico and model lineage | Access and trade-offs |
|---|---|---|
| Open-Meteo with explicit GFS and IFS | Global coverage. GFS and IFS have different forecasting centers and distinguishable model runs. Published horizons are up to 16 and 15 days, respectively. | Free for non-commercial use without a key. Both models share the same API budget and availability. Reuses Meridian's existing provider integration. |
| MET Norway Locationforecast 2.0 | Global ECMWF HRES forecast up to 10 days. A different delivery service with shared ECMWF lineage in Mexico. Some fields are absent outside the Nordic region. | No API key. Needs an identifying User-Agent, a provider-compliant cache, and review of its mobile proxy guidance. The global API offers current forecasts without a historical archive. |
| AccuWeather Core Weather | Worldwide forecasts are offered, including Mexico. Independently operated. The exact upstream overlap with the M1 forecast was not established in this review. | Its free plan is a 14-day trial with 500 Core Weather requests per day. Continued use requires a paid plan and an account/API key. Its two-week user-experience cache permission, branding requirements, and restrictions on retained data make it unsuitable for the standing free release path. |

## Terms and use limits

- **Open-Meteo.** Non-commercial API access is capped at 600 call units/minute, 5,000/hour, 10,000/day and 300,000/month. Count both models in a shared service budget, including the effect of model count, variable count, forecast length and locations. The published terms reviewed do not specify a separate response-cache interval. Data are CC BY 4.0, allowing attributed storage and redistribution. Credit Open-Meteo next to results, link the licence, and describe conversions or blending as applicable. No paid access, user account, or Meridian-hosted service is needed for the proposed trial. [Terms](https://open-meteo.com/en/terms), [pricing and call weights](https://open-meteo.com/en/pricing), [data licence](https://open-meteo.com/en/license).
- **MET Norway.** Its default data licences are CC BY 4.0 and NLOD 2.0 unless otherwise specified. Attribution applies when reusing point results. Global model grids and point responses are distinct products. For Mexico, Locationforecast guidance calls for at least three hours between identical requests and the API terms also require respecting `Expires` and using conditional requests. Above 20 requests/second across all installations of an application requires a special agreement. The terms advise mobile apps to use a proxy, with limited low-volume exceptions and a proxy requirement for heavy traffic. This leaves direct-to-device use unresolved for Meridian's mobile scope. Human acceptance of the terms is required before use. [Service terms](https://docs.api.met.no/doc/TermsOfService), [licensing](https://docs.api.met.no/doc/License.html), [forecast data model](https://docs.api.met.no/doc/locationforecast/datamodel.html), [forecast FAQ](https://api.met.no/doc/locationforecast/FAQ).
- **AccuWeather.** The two-week cache permission covers user experience. Storage for other purposes needs separate rights. Attribution includes the name and logo, and the terms require removal of API data when a package ends. The trial is unsuitable for a durable fixture or historical evaluation plan. [Plans](https://developer.accuweather.com/documentation/overview), [trial FAQ](https://developer.accuweather.com/faq), [data terms](https://developer.accuweather.com/documentation/terms-of-use).

## Verification before release

- After approval, confirm that explicitly selected models provide comparable temperature and precipitation fields in Mexico. Check their time intervals and which hourly values were interpolated by the provider. Validate any other v0.1 fields before advertising parity, particularly precipitation probability. Keep missing or differently defined values out of the equal-weight calculation.
- Record model identifiers, initialization times when available, and transformations. Keep provider attribution on both model views and the blend. Report spread as disagreement between model outputs, and preserve the provider's separately identified precipitation probability where available.
- The [approved M0.3 Mexico dataset](M0_3_DATASET_ADMISSION.md) uses a 2025 observation window. Open-Meteo's Single Runs API lists GFS coverage from April 2, 2026, so it cannot supply matching GFS initializations for that window. An [officially catalogued NOAA GFS archive](https://doi.org/10.5065/d65d8pwk) covers 2025 at 0.25°. Task 38 can review a bounded extract and document its grid and processing differences, or propose a new matched evaluation window with admitted observations. Use matching lead and valid times with the same observation pairs for each model and the blend. [Single Runs coverage](https://open-meteo.com/en/docs/single-runs-api).

## Owner decision

Approve two named models through Open-Meteo for the first v0.1 blend trial, or require a separate delivery provider before blending. The former keeps the trial free, direct from device, and within the existing integration. The latter provides the basis for outage fallback and requires a separate source decision. This review used official documentation and terms. Live data, field parity and skill in Mexico are pending verification.

# Decisions

Only what the owner decided from 2026-12-29 on, newest first, each with their own words. The commit check refuses an entry without them, or with words they didn't write in the same session. If they said it somewhere else, name the place and date.

Technical decisions, and everything decided earlier, are in [decisions/](decisions/) and the [master plan](../PLAN.md).

## D-009 (2026-12-31): Ask the owner before any new dependency
Owner: "Yes, keep asking before new dependencies".
No agent adds a dependency, however small, without the owner's yes. `RULES.md` section 3 now says the same, so it no longer conflicts with `continue.md`.

## D-008 (2026-12-31): Maven Central waits until an app using Meridian ships
Owner: "Yeah keep Maven Central for way later because we haven't shipped an app using Meridian yet".
v0.1.0 ships for Android as the GitHub Release zip, as the alpha drafts do. Publishing on Maven Central, which needs the owner's Sonatype account and a signing key, waits until an app using Meridian has shipped. This changes S6, which had planned Maven Central at v0.1.

## D-007 (2026-12-31): No blended chance of rain; keep Open-Meteo's own
Owner: "We will be always be working with the same resources so if blended doesn't work well enough then it's better to throw that plan out. Keep what's better".
A test at 14 Mexican airports (June 8 to December 13, 2026, 00 UTC GFS and ECMWF IFS runs, rain read from airport reports) found:
- Meridian's current model share (0, 50 or 100%) scored worse than Open-Meteo's own chance of rain.
- A blend adjusted to past rain reports scored better (whole-day Brier score 0.254 to 0.182 in June to September). Open-Meteo's own number adjusted the same way did about as well, so blending added nothing.
- The adjustment needs a record of past rain at each place, which only airports have.
So the blended chance of rain (task T6) is dropped. `forecast()` keeps Open-Meteo's own chance of rain. `rainAgreementPercent` stays documented as model agreement, not a probability. Results are kept outside the repository with the other test files.

## D-010 (2026-12-31): Air quality design approved
Owner: "Approve it".
Meridian adds `airQuality()` as designed in `docs/specs/M8_AIR_QUALITY.md`: US and European AQI, six pollutants and European pollen, now and hourly for 5 days, with Open-Meteo and Copernicus credits. The exact Copernicus credit sentence is confirmed in AQ3 before release.

## D-006 (2026-12-31): Air quality comes from Open-Meteo
Owner: "Yes, use Open-Meteo for air quality".
Meridian gets air quality from Open-Meteo's free air quality service, which needs no key and uses Copernicus (CAMS) data. The Copernicus and Open-Meteo credits show wherever the data appears. Tasks AQ1 to AQ4 in `continue.md`.

## D-005 (2026-12-31): Solstice 1.0 uses v0.1.0-alpha.2
Owner (chat with another session, 2026-12-31): "Yes to both", answering the suggestion "countdown after 1.0 and yes to alpha.2".
Solstice 1.0 builds on the `v0.1.0-alpha.2` draft, which has US alerts and the GFS daily peak wind. The release stays a draft. A rain countdown (shorter rain steps) waits until after Solstice 1.0.

## D-004 (2026-12-31): v0.1.0-alpha.1 approved for Solstice
Owner (chat, 2026-12-31): "Yes, Solstice can start building with v0.1.0-alpha.1. Keep it as a draft release and record my yes in continue.md. Solstice 1.0 waits for alpha.2, with US alerts and the new peak wind."
Solstice may vendor the `v0.1.0-alpha.1` zips. The release stays a draft. Solstice 1.0 needs `v0.1.0-alpha.2`.
## D-003 (2026-12-31): Daily peak wind in the blend comes from GFS
Owner (chat with the coordinating session, 2026-12-31): "Use GFS alone for the daily peak wind, and record that it comes from GFS. Keep everything else blended, hourly wind included. Open a pull request for it."
In a blend, the day's peak wind is NOAA GFS alone, and empty when GFS has no full day. Turned down: the scalar mean of the models' speeds, the mean of each model's daily peak, and the current blend (results in PR #132).

## D-002 (2026-12-30): Wind speed in the blend
Owner (chat, 2026-12-30): "the menu bar app works fine, go with your wind fix"
The blend reports wind speed as the plain average of the models' speeds, hourly and daily, and takes the direction from the averaged wind vector. Turned down: changing only the daily peak. Before it ships, the fix follows the test plan in PR #120 with this order set in advance: (1) this fix, (2) the mean of each model's daily maximum, (3) the current blend or GFS alone. It must be no worse than GFS on any lead day.

Replaced by D-003: this fix failed its holdout test (#132); the hourly wind stays the vector mean.

## D-001 (2026-12-30): Menu bar preview accepted
Owner (chat, 2026-12-30): "the menu bar app works fine"
P1 is done. The owner uses the Mac menu bar preview day to day.

<!--
## D-001 (2027-01-10): Short title
Owner: "what they said"   or   Owner (chat, 2027-01-10): "what they said"
What it means for Meridian, and what was turned down.
-->

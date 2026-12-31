# Meridian M3: official alerts (CAP)

## S4: Mexico alerts for Solstice-ready

**Status:** proposed by Opus and approved by the owner on 2026-12-06 (task S4), including the rain-only limitation. S5 is done for desktop and the CLI (live runs 47603035841, 47624010853 and 47626714922; see continue.md); saving alerts on the device is S5b and the Android live read is S8. The sections from "Original proposal" on are from 2026-11-23 and apply only where this section or U1 points to them.

### Source

Meridian reads the official CAP feed of Mexico's Servicio Meteorológico Nacional (SMN, part of CONAGUA) directly. No aggregator sits in between.

| Item | What was checked on 2026-12-06 |
|---|---|
| Feed | `https://smn.conagua.gob.mx/tools/PHP/feedsmn/cap.php`, an Atom feed titled "Avisos del SMN". It returned HTTP 200, about 300 KB and 471 entries, dated 2026-07-12 to 2026-12-05. Each entry links to one CAP 1.2 file under `.../feedsmn/FILES/xml_cap/`. The WMO Severe Weather Information Centre lists the same address as SMN's feed (search result; the WMO site itself was not reachable from this environment). |
| Licence | The feed's own `rights` element: "Licensed under Creative Commons Attribution 4.0 International (CC BY 4.0)". |
| Terms | SMN's "Términos y Condiciones de uso de Datos del SMN": the data are open to reuse with explicit credit to the institution. Users must always cite the source, must never pose as an official channel, must respect the data's update cycles, and must not make mass or unjustified automated requests. No warranty of availability. Copying the original material for direct profit is prohibited; Meridian is free (owner decision), so this does not apply. |
| Message shape | One recorded message: namespace `urn:oasis:names:tc:emergency:cap:1.2`, `status` Actual, `msgType` Alert, `scope` Public, no `references`, one `info` block in `es-MX`, category Met, event "Aviso de lluvias", `effective` and `expires` given, `onset` absent, one area with one polygon of 10 points, no geocode. |
| Hazards carried | Every one of the 471 entries is a rain alert (`avisossmn-lluvias-...`). SMN's tropical-cyclone, cold-front and volcano notices are published as web pages, not in this feed. |

**Rejected for Solstice-ready:**
- **FOSS Public Alert Server (KDE):** its terms of service are still unread (the host was unreachable again on 2026-12-06), its own documentation calls it not production-ready, and the request would send a bounding box around the user to a third party. Not needed while SMN publishes directly.
- **WMO Severe Weather Information Centre as a route:** it lists SMN's feed but adds nothing a direct read lacks. Revisit for countries beyond Mexico.

### What the owner is asked to approve

- Use SMN's CAP feed directly, under CC BY 4.0, with the credit "Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0".
- Accept that, as published today, the feed covers **rain alerts only**. Solstice should call them official rain alerts until SMN adds other hazards. Meridian picks up new hazards in the same feed with no code change, because it never filters by event.

### Request rules

- **No location sent.** The feed is national. The point-in-area test runs on the device (S1 §7).
- **Polling:** the feed is read only when the app asks for alerts, at most once every 15 minutes per engine. Within that window the saved feed answers. With storage off, the in-memory copy answers.
- **Messages are fetched once.** A CAP file's address changes with each new message, so a downloaded message is cached by address until it expires. Only entries updated in the last 7 days are fetched. Every message seen so far expired within two days, so this bound is generous; it is a constant, not a setting.
- **Budget:** at most 20 message downloads per feed read, newest first. If more are pending, the rest wait for the next read and the result reports `RATE_LIMITED`.
- Same transport rules as the forecast source: the Meridian User-Agent, timeouts, bounded retries, a 2 MB cap on the feed and per message, same-host redirects only, no logging of addresses, coordinates or content.
- **Risk to verify in S5:** one download of a message file from this environment returned an HTML error page with HTTP 200, while a second client got the CAP file. S5 treats any response that is not CAP 1.2 XML as `SOURCE_RESPONSE_INVALID` for that message, and records whether the packaged CLI and the Android sample can download messages. If they can't, S5 stops and reports instead of working around the server's filter.

### Processing (changes to the original proposal)

- **Filters:** only `status` Actual, `scope` Public, `msgType` Alert or Update; Cancel withdraws what it references. SMN sends no `references` today, so each message stands alone until it expires. Meridian never guesses that two messages describe the same event: two overlapping rain alerts both show, ordered as below.
- **Area:** polygons and circles only (great-circle distance for circles, edges count as inside, no buffer). A geocode-only message can't be tested on the device, so S5 doesn't show it and reports `SOURCE_RESPONSE_INVALID`; none appears in the recorded feed. `REGION_CODE_ONLY` (S1 §7) stays reserved for a later geocode table.
- **Lifetime:** shown from `effective` (else `sent`) until `expires`. A message with no `expires` is dropped and reported, not given an estimated lifetime: SMN always sets it, and an invented expiry could keep a stale alert on screen. `expiryEstimated` therefore stays false in S5.
- **Personal data:** CAP `parameter` and `contact` values are never exposed or stored. SMN's messages name the forecasters who wrote and reviewed them.
- **Coverage (S1 §7):** `NOT_COVERED` when the place is outside Mexico; `COVERED` when inside and the feed was read, or a saved copy is within the request's stale limit; `PARTIAL` when inside and only one of the two sources answered. When neither answers, the call returns a failure instead of a coverage value. "Inside Mexico" uses Natural Earth's 1:10m country boundary (public domain), simplified to at most 1 km error and bundled with its provenance; places within 5 km of it count as inside, so coastal towns and islands aren't misreported. A bounding box is not enough: it would call San Diego "covered, no alerts".
- Ordering, CAP field mapping and the point-in-polygon rules stay as in the original proposal below.

### Fixtures and tests for S5

- Recorded, with the CC BY 4.0 credit in the fixture's provenance file: the Atom feed (trimmed to a few entries), one rain alert with a polygon, two overlapping alerts, an expired alert, and synthetic files for Cancel, Update with `references`, a Test message, a geocode-only message, a missing `expires`, a non-CAP HTML response and a malformed file.
- The S1 §8 tests for S5, plus: no request carries coordinates; message files are downloaded once; the 15-minute and 20-message limits; forecaster names never reach `OfficialAlert`.

### Live check (S5c)

`meridian alerts --lat <d> --lon <d> [--lang <tag>] [--summary]` calls `getAlerts` and prints coverage, then each alert's event, severity, urgency, area, effective and expiry times and headline, then the SMN credit. `--summary` prints only coverage, count and problem codes (used by `.github/workflows/smn-alert-live.yml`, which never logs alert text). The workflow's `record` input makes the ubuntu job upload the redacted fixture described above (7-day artifact). Live record run 47624349298 showed real messages up to about 476 KB, so the per-message size limit is 2 MB (S5d), not 256 KB. Live run 47603035841 returned the feed and a CAP 1.2 message on ubuntu, windows and macOS.

### Done when (S5)

Tests pass on the full platform matrix, and one documented live run per desktop system and the Android sample reads the real feed, within these limits.

## U1: US alerts (NWS)

**Status:** Marco approved U1 on 2026-12-27 by merging [PR #115](https://github.com/INFORMATION89/Meridian-Engine/pull/115). The live check is complete. Engine work is pending.

**In short:** for a place in the US, Meridian asks the National Weather Service (NWS) which official alerts apply there, and passes them on unchanged. Mexico keeps working as it does today. Near the US and Mexico border, Meridian asks both.

### What the owner approved

1. **The source:** NWS directly, free and public domain, with the credit "Alerts: US National Weather Service, public domain". No NWS logo, and nothing that suggests NWS endorses the app.
2. **What it sends:** the place rounded to two decimals, within about 1 km, goes to NWS for US places. Open-Meteo already gets the same rounded place for forecasts. Mexico's alerts still send nothing.
3. **Two additions to Meridian's public API**, below: when the event ends, and a "partly covered" answer.

### Source

| Item | Finding |
|---|---|
| Address | `https://api.weather.gov/alerts/active?point=<lat>,<lon>&status=actual` |
| Rights | Public domain. NWS asks that nobody changes the information and presents it as official, or implies its endorsement ([disclaimer](https://www.weather.gov/disclaimer)) |
| Key and cost | None today. NWS says the User-Agent will be replaced by an API key one day, with no date ([API page](https://www.weather.gov/documentation/services-web-api)). If that happens, stop and ask the owner |
| Limits | Not published. NWS asks for no more than one request every 30 seconds and may block apps that go over ([alerts page](https://www.weather.gov/documentation/services-web-alerts)) |
| What it carries | Watches, warnings, advisories and statements of every kind, not only rain. Hazardous Weather Outlooks are left out on purpose ([API discussion](https://github.com/weather-gov/api/discussions/469)) |
| Language | All alerts in the 2026-12-28 live reply carried `en-US`. The text scan found no Spanish in that reply |

See Live check for the 2026-12-28 results.

### Decisions

**Ask by point, not by zone or for the whole country.** Many NWS alerts have no shape, only a list of zones. NWS says a point query finds the alerts for an exact place however they were made, and warns that zone queries can miss some ([geolocation guide](https://www.weather.gov/media/documentation/docs/NWS_Geolocation.pdf)). A national feed would send no location, but Meridian would have to ship every zone outline and keep them current. A missed warning is worse than sending a rounded place that Open-Meteo already gets.

**Read GeoJSON, not CAP.** One request returns every alert with all the fields. CAP would need one request for the list and one more for each alert, against a limit NWS doesn't publish. GeoJSON also has the event's end time as a field of its own. The Mexico parser stays as it is.

**Use Meridian's own User-Agent,** the one every source gets. It names the project and holds no personal contact.

### API additions

No version has been tagged yet, so adding these now breaks nobody.

**1. `OfficialAlert.endsAtEpochMillis: Long?`, when the event itself should end.**
NWS sends two times. `expires` is when the message goes stale, and `ends` is when the hazard should be over ([CAP guide](https://www.weather.gov/media/alert/CAP_v12_guide_03-07-2017.pdf)). A heat warning can last until Friday while its message expires tonight and gets replaced by a newer one. Solstice's alert card says "Until 8 PM", so with `expires` alone it would show the wrong time. It's null when the source doesn't say, which includes all of SMN today. An app then says nothing about the end, and never shows `expires` as the end.

**2. `AlertCoverage.PARTIAL`, for a place with two sources when only one answered.**
Without it, El Paso could show "no warnings" while NWS is down. The listed alerts are real, but there may be more. `Attribution`s name only the sources that answered. If both fail, the result is `Outcome.Failed`, as now.

### Which source answers

| Place | Asks | If a source fails |
|---|---|---|
| In the US, over 5 km from Mexico | NWS | Failed |
| In Mexico, over 5 km from the US | SMN | Failed |
| Within 5 km of the US and Mexico border, on either side | Both | `PARTIAL`, or failed if both do |
| Up to 5 km off a US or Mexican coast | That country | Failed |
| Up to 1 km over the Canadian border | NWS | Failed |
| Anywhere else | Nobody | `NOT_COVERED`, nothing is sent |

- **US means** the 50 states, Washington DC, Puerto Rico, the US Virgin Islands, Guam, the Northern Marianas and American Samoa.
- **Why both sources near the border:** the bundled Mexico outline puts central El Paso inside Mexico, off by about 200 m (checked). No outline this small can choose one side there. Tijuana's center is 0.7 km from the border.
- **Why only 1 km toward Canada:** Meridian has no Canadian source. With 5 km, Windsor and Niagara Falls would read "covered, no alerts", which is false. Both lie more than 1 km outside the outline.
- **Outline:** Natural Earth 1:10m, as for Mexico. Coasts simplified to 2 km, which is less than the 5 km margin. The borders with Mexico and Canada stay unsimplified. A trial with everything at 2 km came to about 145 KB, against 48 KB for Mexico. The detailed borders add to that. Split any piece over 60 KB, because the JVM refuses text constants over 64 KB.
- Mexico's border with Guatemala and Belize has the same 5 km problem today. That's a separate small fix.

### Requests

- **Only when the app asks.** Meridian never checks in the background.
- **Same place: at most once every 2 minutes.** Until then the last answer is reused. Mexico's 15 minutes is too slow for tornado warnings, which are often shorter than an hour (inferred).
- **All places together: at most 10 requests in any 5 minutes,** which averages out to NWS's 30 seconds. Past that, `RATE_LIMITED`.
- If the answer's own caching time is longer, use that.
- An outside point can return HTTP 400 `InvalidParameter`. Keep track of whether the point lies outside coverage or the request was malformed.
- Write coordinates with two decimals and no trailing zeros.
- The rest follows the other sources: timeouts, limited retries, 2 MB cap, same-host redirects only. Addresses, coordinates and alert text are never logged.

### Processing

- **Keep** `status` Actual, `scope` Public, `messageType` Alert or Update. Drop Test, Exercise, Draft, Cancel and anything else.
- **Replaced alerts:** drop every alert that another one in the same answer lists in `references`. NWS lists all the earlier messages it replaces.
- **Lifetime:** shown from `effective` (else `sent`) until `expires`. No `expires` means drop it and count it as invalid, as for SMN. An `ends` in the past doesn't hide an alert that hasn't expired.
- **Area:** NWS already matched the place, so Meridian doesn't test it again. With a shape, `areaPrecision` is `POLYGON`. Without one, it's `REGION_CODE_ONLY`, a value the API already reserves.
- **Rounding:** near the edge of a warning's shape, the rounded place can fall on the wrong side by up to about 0.75 km. Say so in the API docs.
- **Text:** event, headline, description, instruction and area stay word for word. Meridian never translates or shortens them, and passes on the language tag.
- **Never read:** `parameters`, which Meridian has no use for.
- **Every hazard passes.** No filter by event. Order stays as in S4: severity, urgency, then start.
- **Two sources, one storm:** SMN's and NWS's alerts are both listed, each with its own route (`SMN`, `NWS`). Never merged.
- **Bad entries:** one unreadable alert is skipped and counted. An answer that isn't GeoJSON is `BAD_RESPONSE`.
- **Saved copies** also keep which sources answered, so credits and `PARTIAL` survive offline.

### Words to change with it

- `Meridian.alerts()` says the coordinates never leave the device. That stays true only for Mexico.
- `README.md`, `wiki/Where-the-data-comes-from.md`, `ci/android-package/CREDITS.md` and the zip's `README.txt`: the source, the credit and the rounded place.
- The app contract in the Android package plan asks for refreshes about every 15 minutes. Allow alerts more often.
- **Solstice:** its privacy text names NWS. Alerts in the US show in English even when the app is in Spanish. It also says that it doesn't replace the phone's own emergency alerts.

### Tests

Offline, with recorded and made-up answers:

- a warning with a shape, a zone-only advisory, an empty answer
- an Update that replaces another, a Cancel, a Test, an expired alert, one with no `expires`
- `ends` later than `expires`, and `ends` missing
- a broken entry among good ones, HTML instead of GeoJSON, 400, 404, 429 and 500 answers
- both sources near the border: both answer, one fails, both fail
- the 2-minute and 10-request limits
- no coordinates in logs or errors, and none sent for Mexico City or Toronto

Places the outline must get right:

| Place | Expected |
|---|---|
| Los Angeles, San Diego, Key West, Avalon (Catalina), Honolulu, Anchorage, San Juan, Hagåtña, Pago Pago, Saipan, Detroit | NWS |
| Tijuana center, San Ysidro, El Paso, Ciudad Juárez, Mexicali | Both |
| Rosarito, Mexico City | SMN |
| Windsor and Niagara Falls (Ontario), Toronto | Nobody |

### Live check

On 2026-12-28 the manual probe made 15 requests, at least 30 seconds apart. It saved replies outside the repo and logged only status codes, counts, field names and sizes.

1. **Fields.** The national GeoJSON feed returned 737 alerts. Present counts include empty values.

   | Field | Present | Empty | Missing | Values |
   |---|---:|---:|---:|---|
   | `ends` | 737 | 59 | 0 |  |
   | `references` | 737 | 418 | 0 |  |
   | `geometry` | 737 | 610 | 0 |  |
   | `scope` | 737 | 0 | 0 | `Public` 737 |
   | `status` | 737 | 0 | 0 | `Actual` 736, `Test` 1 |
   | `messageType` | 737 | 0 | 0 | `Alert` 418, `Update` 319 |
   | `language` | 737 | 0 | 0 | `en-US` 737 |

2. **Outside the US.** Tijuana, Mexico City and Windsor each returned an HTTP 400 `InvalidParameter` problem.
3. **Territories.** San Juan, Hagåtña and Pago Pago each returned HTTP 200 with a GeoJSON list. San Juan had one alert. The other two lists were empty.
4. **Zone alerts.** Three alerts without shapes came back by their original IDs. The distance is from each rounded point to the closest zone edge. The national reply had no active fire-weather alert.

   | Zone | Point (lat, lon) | Distance to edge | Same alert ID |
   |---|---|---:|---|
   | `CAZ380` | `34.31,-117.81` | 13.5 km | Yes |
   | `NYZ066` | `41.75,-73.62` | 9 km | Yes |
   | `FLZ239` | `29.36,-82.64` | 15.6 km | Yes |

5. **Spanish.** All 737 tags were `en-US`. A scan of event names, headlines, descriptions and instructions found no Spanish text.

**Decimal form.** At longitude `-117.04`, `32.50` and `32.5` returned the same HTTP 400 problem type and detail. Both answered directly. Only `correlationId` and `instance` differed.

**Size and caching.** The national reply was the largest at 3,786,608 bytes. The largest point reply was 12,343 bytes. The national reply sent `public, max-age=2, s-maxage=5`. Point replies with HTTP 200 sent `public, max-age=5, s-maxage=5`. Point replies with HTTP 400 sent `private, no-cache`. The national reply also sent an ETag and an Expires header. The 2 MB cap in Requests applies to point replies.

The repository has examples of each requested fixture in [the NWS fixture directory](../../engine/src/desktopTest/resources/nws/PROVENANCE.md). The recorder removed only `parameters` from each selected feature. The later desktop and Android workflow checks are still pending. Bring any field or zone failure in a future live check to Marco before changing these decisions.

### Tasks

| # | Work | Done when |
|---|---|---|
| 1 | Live check and recorded fixtures | The five answers are written into this spec |
| 2 | Outline for the US and the source rules | The places above pass |
| 3 | NWS source and the two API additions | The offline tests pass |
| 4 | Text changes, credits and one live run on each desktop system and the Android sample | Results are in the PR |

Tasks 1 and 2 don't depend on each other. Task 3 changes public types, so it's an [Opus] task under `AGENTS.md`. The owner merges, then the next alpha tag carries it.

### Not included

Notifications and background checks (Solstice's job), emergency phone alerts, Hazardous Weather Outlooks, open-sea forecasts and Canadian alerts.

### Read for this

NWS pages linked above, the NWS [CAP training](https://www.weather.gov/media/wrn/calendar/2023NWS-CAP-User-Training.pdf) and [May 2025 change notice](https://www.weather.gov/media/notification/pdf_2025/scn25-44_API_latest_changesmay22_2025.pdf). The S4 section above, Meridian's alert code and the Android package plan. Solstice's alert docs. Natural Earth's country outlines (public domain), used for the distances and sizes.

## Original proposal (2026-11-23)

**Status:** historical alert-normalization proposal, based on CAP 1.2 and public WMO/KDE/FPAS documentation. Superseded for Mexico by the S4 section above.

## Scope

For a place, return every official alert that covers it, from WMO's official feeds and the FOSS Public
Alert Server, merged so the same alert never shows twice, newest version only, ordered by importance.
Alerts are never reworded or blended.

## The alert model (CAP 1.2)

**Alert:** `identifier`, `sender`, `sent`, `status`, `msgType`, `scope`, `references`, `incidents`,
plus one or more **info** blocks.
- Keep only `status` = `Actual` and `scope` = `Public` (exercises, tests, drafts and restricted messages
  never show; Google's public alerts apply the same rule).
- `msgType`: `Alert` (new), `Update` (replaces the ones it references), `Cancel` (withdraws them), `Ack`
  and `Error` (ignored for display).
- `references`: a space-separated list of `sender,identifier,sent` triples.

**Info** (one per language, sometimes several per language for different events): `language`,
`category`, `event`, `responseType`, `urgency`, `severity`, `certainty`, `effective`, `onset`, `expires`,
`senderName`, `headline`, `description`, `instruction`, `web`, `contact`, `eventCode`, `parameter`, and
one or more **area** blocks.
- Language: the app's language, else the first block in the same language family, else the first block.

**Area:** `areaDesc`, any number of `polygon` (space-separated `lat,lon` pairs, first equals last),
`circle` (`lat,lon radius` in km), `geocode` (name and value), `altitude`, `ceiling`.

Meridian's alert type keeps all of these, plus the source and provenance.

## Sources

### WMO Severe Weather Information Centre
1. **Source list** (`https://severeweather.wmo.int/json/sources.json`), refreshed weekly: for each
   alerting authority its id, country (`authorityCountry`), whether it's official
   (`sourceIsOfficial`), registered, its CAP feed (`capAlertFeed`, an RSS list) and the feed's status
   (`capAlertFeedStatus`).
2. For a place: the authorities of the place's country that are official, registered and operating.
3. Read each eligible feed at an interval permitted by its current terms and cadence. The 15-minute interval in the original research is a candidate only, not an approved global polling default. Each item
   links to one CAP message.
4. Fetch only messages not already cached (by link and identifier); parse; keep those that pass the
   area test below.
- **Terms:** free to reuse; credit the issuing agency (`senderName`, for Mexico "Servicio Meteorológico
  Nacional"); WMO and the agencies give no warranty.

### FOSS Public Alert Server (completed 2026-11-23 from its OpenAPI description, version 1.0.0)
- Aggregates hundreds of CAP feeds worldwide, including civil-protection feeds the WMO list doesn't
  carry (6 providers in Germany, Taiwan's NCDR, Japan's typhoon centre). Server: `https://alerts.kde.org`.
- **`GET /alert/area?min_lat=&max_lat=&min_lon=&max_lon=`**: all alerts for a bounding box (latitudes
  −90 to 90, longitudes −180 to 180; max must be larger than min, so a box can't cross the antimeridian:
  split it in two there). The box is the place plus a margin from configuration. Response: a JSON list
  of alerts (the schema describes CAP fields; record a real response before building and map from that).
- **`GET /alert/{UUID}`**: one alert as CAP 1.2 XML, for anything the list doesn't carry in full.
- **`GET /source/area_status?country_codes=`**: which feeds the server has for ISO 3166-1 country codes,
  with each feed's name and status. Used for the sources screen ("Alerts for Mexico: none on this
  server").
- **`GET /config/server_status`**: version, operator, links to its privacy policy and terms of service,
  and a **congestion state**. Meridian checks it at most daily and backs off while the server reports
  congestion.
- Not used: the subscription endpoints (they register a push endpoint; Meridian polls instead, so no push
  token ever leaves the phone).
- **Terms:** a Terms of Service page on KDE's wiki, linked from the server status. Still not found from
  here (searched 2026-11-24); read it from the app's first `/config/server_status` response on Saturday
  before the adapter is merged. The project's README says it's still in development and not ready for
  production; KDE's 2025 CAP workshop slides list Breezy Weather among the apps already using it.
- **Clean room:** Breezy Weather's own FPAS source code is in this repo; don't open it while building
  Meridian's adapter (CLEAN_ROOM.md).
- The API calls itself early testing and says it may change: the adapter checks `server_version` and
  treats unknown shapes as problems. Always paired with WMO, never alone.

## Does it cover the place?

1. **Polygons:** the place is inside any polygon (ray casting; points on an edge count as inside).
2. **Circles:** distance to the centre (great-circle) at most the radius.
3. **Only geocodes:** kept, but marked "area not precise" in provenance; shown with "may not include
   your exact area". Geocode lookup tables come later, per country, as data.
4. **Altitude and ceiling:** ignored for ground-level places.
5. A place near an edge: no buffer for now (a token exists, set to 0).

## Lifetime

- Shown from `effective` (or `sent`) until `expires`. With no `expires`: `onset` (or `sent`) plus a
  default duration from configuration, marked as an estimate.
- Expired alerts drop out at once; a `Cancel` removes what it references even before expiry.

## Merging (no alert twice)

1. **Same message, two routes** (WMO and the alert server both carry it): same `sender` and
   `identifier` → one alert; provenance lists both routes.
2. **Versions:** an `Update` replaces every alert it references; a `Cancel` removes them. Chains are
   followed to the newest version. A referenced alert we never saw is fine: the update stands alone.
3. **Different authorities, same hazard** (SMN and the city's civil protection, for example): both
   kept, grouped, the most local first. Their texts are never merged.
4. **Same authority, several info blocks for different events:** separate alerts in the result.

## Order

Severity (Extreme, Severe, Moderate, Minor, Unknown), then urgency (Immediate, Expected, Future, Past,
Unknown), then onset, earliest first. Ties: most local authority first.

## Problems

A feed that fails, a malformed message, an unknown value: a problem in the result for that source;
other sources and other messages still go through. Never an exception across the API.

## Credit

Each alert names its issuing agency (`senderName`, or the WMO source name), and the route ("via WMO",
"via FOSS Public Alert Server").

## Fixtures

Real CAP messages recorded from public feeds: Mexico (SMN), the US (NWS), Germany (DWD), a MeteoAlarm
country; an Update chain; a Cancel; a message in two languages; a geocode-only message; a circle; an
expired message; a Test message; one malformed file.

## Tests

- Parsing every element above, polygons and circles included.
- Status and scope filters; language choice.
- Point in polygon (including concave shapes and edges) and in circle.
- Update and Cancel chains; the same message from two routes; two authorities kept apart.
- Expiry and the default lifetime; ordering.
- A failing feed doesn't block the others.

## Done when

Recorded alerts for Mexico, the US and Germany come out merged, ordered and credited correctly; all tests
pass on CI; the alert server's terms of service are read and recorded.

## Consulted

S4 (2026-12-06): SMN's Atom CAP feed and one CAP message (fetched), SMN's "Términos y Condiciones de uso de Datos del SMN", the WMO Severe Weather Information Centre source table (search result only), OASIS CAP 1.2.

Original proposal:

OASIS CAP 1.2; WMO Severe Weather Information Centre (notes to users, source list, CAP feeds page); WMO
Register of Alerting Authorities RSS; Google Public Alerts CAP requirements (alert and area entities); KDE's
FOSS Public Alert Server pages, source status and OpenAPI description (`openAPI-docu.yaml`,
version 1.0.0); Volker Krause's posts on the alert server.

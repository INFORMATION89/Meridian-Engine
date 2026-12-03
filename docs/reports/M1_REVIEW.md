# M1 review (task 31)

**Reviewer:** Opus, 2026-12-03. **Commit reviewed:** `main` at `07c2876`.
**Scope:** the Open-Meteo source (`engine/.../openmeteo/`), `MeridianEngine.create`, the `meridian` CLI (`meridian-cli/`), against `docs/specs/M1_FORECAST.md`. The M0.3 verification code was reviewed in task 22 and is out of scope.

## Verdict

M1 is sound. Requests, retries, the rate budget, parsing and time handling follow the spec. One open question blocks owner approval (R1): the macOS live run failed. Three small fixes (R2, R3, R4) can be done by any model in one PR.

## Findings

| # | Severity | Finding | Action |
|---|---|---|---|
| R1 | Blocks task 32 | The macOS live run in PR #59 exited 4 (no data). The smoke script hides stderr, so the log can't show whether the place lookup or the forecast failed. Windows and Linux passed. | Make the smoke script keep the CLI's error sentence. It is fixed text with no coordinates or response data. Run macOS once more and record the result. If it fails again, diagnose it under the two-diagnosis rule. |
| R2 | Should fix | The HTTP client rule (system proxy settings kept) doesn't hold on desktop. Both Ktor CIO and `java.net.http` use the JVM's default proxy selector. That selector reads Windows and macOS proxy settings only when `java.net.useSystemProxies=true`. A user behind a system proxy gets exit 4. | Set `-Djava.net.useSystemProxies=true` in `application { applicationDefaultJvmArgs }` and in the jpackage `--java-options`. Proxy properties set explicitly still win. Add a test that checks the launcher scripts contain the option. |
| R3 | Should fix | When a name matches several places, text mode prints the GeoNames candidates to stderr without the GeoNames credit. JSON mode includes it. The spec requires the credit on every output that shows data, errors included. | Print `Attribution.LOCATION_LINE` after the candidate list. Update the recorded example and test. |
| R4 | Minor | `OpenMeteoGeocoder` builds a new `java.net.http.HttpClient` for every lookup and never closes it. | Close it with `use`. Task S2 replaces this code anyway. |
| R5 | Minor, no action | Ktor brings in `slf4j-api` with no provider, so every run prints a SLF4J warning on stderr. Removing it means adding a dependency (for example `slf4j-nop`), which needs the owner's OK. | Leave it for now. Revisit at release preparation (task 40). |
| R6 | None (withdrawn) | Checked: closing the engine already turns pending calls into `EngineClosedException` for callers (`WeatherContractEngine.fetch`). | None. |

## Decision: elevation and grid cell (deferred to this task by the M1 spec)

Spec section 6 records the grid cell's coordinates and elevation in provenance. Section 9 passes the place's elevation when the lookup supplies one. Neither is implemented: `NativeResolution` carries no grid cell, and the public request has no elevation.

**Decision:** close both in the Solstice-ready work, not in M1.
- S1 (public API design) adds an optional place elevation to the request and returns elevation from place search.
- S2 (place search in the engine) passes that elevation to Open-Meteo and records the grid cell's coordinates and elevation in provenance.
- The v0.1 CLI keeps the accepted gap until then.

Reason: both change public types, which needs the S1 design. Without a supplied elevation, Open-Meteo uses its 90 m terrain model, so forecasts stay correct.

## Checks that passed

- **Privacy:** no logging in the engine or CLI. Coordinates are sent rounded to 2 decimals. Problems carry codes only. The place name goes only to the geocoding API.
- **Provider terms:**
  - the credit and licence appear on every output that shows forecast data;
  - the User-Agent names the project;
  - the budget can't be set above the free limits;
  - retries are bounded (429 at most twice, 5xx and transport once);
  - only same-host redirects are followed, and never a downgrade from https.
- **Correctness:**
  - one HTTP call per request, shared by all features;
  - cancellation stops the call when no caller is waiting;
  - responses are capped at 2 MB;
  - units, value ranges and timestamps are validated, and a bad value becomes a typed missing value;
  - daily dates use the response's UTC offset, with day bounds in the zone;
  - redirects keep an explicit model.
- **Compatibility:**
  - Android uses the Android engine;
  - iOS uses Darwin with only `waitsForConnectivity = false` changed, as the HTTP client rule requires;
  - desktop uses CIO;
  - the full platform matrix [passed on `main` at `07c2876`](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47040689304) after PR #65.

## Not checked

Forecast accuracy, live Android and iOS runs, and the macOS live run (R1).

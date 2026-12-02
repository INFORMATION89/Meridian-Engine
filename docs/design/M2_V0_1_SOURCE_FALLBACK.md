# v0.1 source catalog and fallback

**Status:** Source preference approved by the owner on 2026-12-02. The public contract is under review. Scope is task 35 in [continue.md](../../continue.md). [Task 34](https://github.com/INFORMATION89/Meridian-Engine/pull/61) is merged. Its full platform verification is still outstanding.

The first catalog covers the approved [Open-Meteo model pair](../decisions/V0_1_SECOND_FORECAST_SOURCE.md). Reuse the [M0.2 batch API and lifecycle](../specs/M0_2_PUBLIC_API_STORAGE.md) and [M1 request and cache rules](../specs/M1_FORECAST.md). This proposal narrows the historical [M2 design](../specs/M2_PROVENANCE.md) to the first implementation.

## Catalog and request planning

- Preserve the existing default of a single Best Match source. Add opt-in descriptors for NOAA GFS Global and ECMWF IFS HRES. Each consuming app may choose its own order of enabled sources. Its order determines preference where coverage overlaps and applies only to that app's engine configuration. Reject duplicate entries and an empty enabled list at construction. The catalog contains only Meridian-owned adapters.
- Make selection per feature. Consult the enabled sources in preference order and skip sources that do not cover the requested feature or place. Both named global products cover the three existing forecast features in the initial catalog. Keep this task to one result per feature, with blending handled later.
- Reuse Open-Meteo's shared service budget across all enabled models. A real provider rate limit applies to the service. A second model on that service must not be used to get around it. A local budget denial may still allow a narrower pending request if the existing budget admits it. A separate provider, when approved, can have its own budget.
- Preserve existing timeouts and cancellation. Each attempted source uses its existing per-source deadline. Check cancellation before attempting the next source. Keep the existing per-source request coalescing path so asking for several features does not multiply identical requests.

## Outcomes

| Situation | Proposed result |
|---|---|
| Preferred source has usable data | Return its feature outcome, including partial data and its problems. |
| Preferred source has no usable data and fallback succeeds | Return fallback data as `Partial`, with a diagnostic identifying the failed source, typed reason and fallback source. |
| Fallback also fails | Return a no-data outcome with the source-by-source typed reasons in attempt order. |
| One feature is unavailable | Preserve the outcomes of the other features. |
| No eligible source | Report a typed reason without sending a request. |
| Open-Meteo is rate limited | Report the limit. Skip further network requests to the same service after a provider limit response. For a local budget denial, let the existing limiter decide whether any narrower request can proceed. |

Data provenance retains the producing model, original timestamps and freshness. Keep source attempts on the feature result rather than overwriting sample provenance. Diagnostic fields should contain source identity, a typed reason and whether fallback supplied the result. Keep coordinates, URLs, HTTP bodies and exception messages out of diagnostics.

## Cache

Cache each accepted feature record under the producing source, normalized location and feature. Keep the existing freshness cutoffs. A fresh fallback cache hit retains its fallback identity and must not populate the preferred source's cache. Under a cache-enabled policy, check the preferred source's own fresh cache first, then give it the normal opportunity to refresh. Consult a fallback source's cache only when that source becomes eligible for the request. Follow the existing request policy for stale data and preserve timestamps and typed problems. Never return a stale record under a fresh label. No persistent-storage change is proposed.

## Tests and review

- Cover enabled order, disabled and ineligible sources, and unchanged single-source behavior.
- Cover preferred-source failure followed by fallback success, two failures, provider rate limiting and partial success across features. Verify source identities and failure reasons in each result.
- Cover fallback cache isolation, stale data and cancellation before starting a fallback.
- Run the full offline platform matrix after implementation. Confirm task 34's evidence before marking its gate complete.

The owner approved app-defined source ordering on 2026-12-02. An app that supplies no custom order keeps the existing Best Match default. The experimental public configuration and diagnostics still require contract review.

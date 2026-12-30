# AccuWeather as an optional, bring-your-own-key source

**Status:** owner approved on 2026-12-29 (in Claude Code). Design by Opus. Task AW1 in [continue.md](../../continue.md).
**Method:** AccuWeather's official developer pages, read on 2026-12-29: [terms of use](https://developer.accuweather.com/documentation/terms-of-use) (dated 28 April 2026), [FAQ](https://developer.accuweather.com/faq), [overview and plans](https://developer.accuweather.com/documentation/overview), [authentication](https://developer.accuweather.com/documentation/authentication) and [brand guidelines](https://developer.accuweather.com/documentation/brand-guidelines). The packages page returned HTTP 403. None of this is legal advice.

## Decision

Meridian supports AccuWeather as an optional forecast source. It is off unless the app passes an AccuWeather API key. Meridian never ships, stores or logs a key. Each app developer or user decides whether to get a key and turn it on.

AccuWeather data stays out of the blend. It is shown as its own forecast, with AccuWeather's credit and logo.

Task 33 ([V0_1_SECOND_FORECAST_SOURCE.md](V0_1_SECOND_FORECAST_SOURCE.md)) turned AccuWeather down as the blend's second source. That decision stands. This record adds AccuWeather as a separate source the user opts into.

## What AccuWeather's terms allow

| Topic | What the terms say | What Meridian does |
|---|---|---|
| Plans | No permanent free plan. A 14-day trial gives 500 Core Weather calls a day. The cheapest paid plan, Starter, costs $2 a month for 15,000 calls, for personal or non-commercial use only. | Ships no key. The user picks a plan and pays AccuWeather directly if they want one. Meridian stays free. |
| Mixing with other data | Section 7.4 forbids using the data to "commingle or supplement" other weather information. Section 7.1 forbids changing the data. | `blend()` never includes AccuWeather. Values pass through in metric units as AccuWeather returns them, with no conversion. |
| Keeping data | Cache up to two weeks to improve the user experience, no other storage, and delete all data when the subscription ends. | Meridian's cache already keeps data at most 7 days. `clearStoredData()` deletes it. The integration guide tells apps to call it when the user removes their key. |
| Credit | AccuWeather's name and logo, linked to accuweather.com, on every screen that shows its data. Logo at least 70 px wide. | The engine returns an `Attribution` for AccuWeather. Drawing the logo is the app's job, and the guide says so. |
| Keys | Keep keys confidential. AccuWeather advises against putting a key in a client app and suggests a server in between. | The key comes from the app at runtime. Meridian sends it only to AccuWeather, over HTTPS, in the `Authorization: Bearer` header. Whether an app proxies it is the app's choice. |
| Learning | Section 7.11 forbids using the data to train or improve machine learning. | AccuWeather data never goes into verification datasets or future learning (M7). |

Open question for the owner (not blocking): whether showing AccuWeather next to Open-Meteo counts as "supplementing" other weather data. AccuWeather can answer that. Until then, AccuWeather appears only in its own view, never in a combined number.

## Design

The public API gains one `create` overload, one enum value each in `ForecastModel` and `Problem`, and nothing else. The existing `create(storage)` stays unchanged, because Kotlin default arguments don't reach Swift and a changed signature would break existing apps.

```kotlin
public fun create(storage: Storage = Storage.None): Meridian                 // unchanged
public fun create(storage: Storage, accuWeatherKey: String): Meridian       // blank key = off

public enum class ForecastModel { BEST_MATCH, GFS_GLOBAL, ECMWF_IFS, ACCUWEATHER }

public enum class Problem { OFFLINE, TIMEOUT, RATE_LIMITED, SOURCE_ERROR, BAD_RESPONSE, STORAGE_ERROR, KEY_REJECTED }
```

- `forecast(location, model = ForecastModel.ACCUWEATHER)` returns an AccuWeather `Forecast` with AccuWeather's attribution only. Without a key it returns `Outcome.Failed(KEY_REJECTED)` without a network call. HTTP 401 and 403 also map to `KEY_REJECTED`. 429 and 503 map to `RATE_LIMITED`.
- `blend()` is unchanged and keeps using GFS and IFS only.
- **Requests:**
  - A geoposition lookup turns the coordinates into an AccuWeather location key. The key is cached in memory per rounded coordinate for the engine's lifetime.
  - Then current conditions, the 12-hour hourly forecast and the 5-day daily forecast. Every plan, Starter included, offers these.
  - All requests use `metric=true` and `details=true`.
  - One refresh costs 3 calls, or 4 on the first refresh for a place. On Starter that is about 160 refreshes a day.
- **Mapping:**
  - Temperature, RealFeel as apparent temperature, precipitation, wind, gust, cloud cover, UV, precipitation probability, sunrise and sunset go into the existing `Current`, `Hour` and `Day` fields.
  - Fields AccuWeather doesn't give stay null.
  - AccuWeather's icon number maps to `WeatherCondition`.
- **Cache:** the existing `Cache` policies and 7-day retention apply, under a cache key that includes `ACCUWEATHER`.
- **Key handling:**
  - The key is never written to disk, logs, exceptions, `toString()` or cache keys.
  - A test asserts that the key string doesn't appear in any stored record or error text.
- **CLI:** `meridian forecast <place> --model accuweather` reads the key from the `MERIDIAN_ACCUWEATHER_KEY` environment variable only (not a flag, so it stays out of shell history). The JSON schema adds the `accuweather` model value.
- **Swift facade:** the same `create(storage:accuWeatherKey:)` overload and the same model value.
- **No new dependency.** The adapter reuses the Ktor client and kotlinx-serialization.

## Tests and evidence

- Offline tests use hand-written JSON that follows AccuWeather's published response format. Recorded AccuWeather responses can't go into the repository, because the terms forbid storing the data beyond the two-week cache.
- Cover the following:
  - no key
  - rejected key
  - rate limit
  - missing fields
  - the location-key cache
  - that the blend ignores AccuWeather
  - that the key never leaks
- The live check is manual, with the owner's own key, and is not run in CI. No key goes into CI secrets unless the owner asks.
- Public types change, so the full platform matrix has to pass. The LOC budget may rise only by the new adapter code, stated in the PR.

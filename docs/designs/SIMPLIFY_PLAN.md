# Simplification plan (owner request, 2026-12-06)

Owner request: question every big abstraction, cut lines of code and branches by 2–4x, extreme simplicity, strict types, discriminated unions, AI lint rules.

**Status (Z3):** non-test Kotlin 7,905 → 3,492 after Z2; Z3 adds no behaviour change. Thresholds: complexity 8, method 30, class 200, parameters 6, line 160, nesting 3, conditions 3, returns 2; no baseline. Tighter limits (6/25/5, line 120) added 347 lines and were rejected.

Z3 raised the budget once, 3,492 → 3,514, to move the detekt baseline into reason-commented inline suppressions; MaxLineLength 160 because the longest real line is 172.

## Baseline (main at 2f04fad)

| Area | Main LOC | Verdict |
|---|---|---|
| `contractspike` public API (provenance model, value objects, engine, codec, fixtures) | 2,224 + 166 platform | **Rewrite** smaller (phase 2, owner decision D1) |
| `verification` (M0.3 baseline evaluation) | 1,786 + 307 | **Move out of the shipped engine** to `tools/verification` (phase 1) |
| `openmeteo` (adapter, MiniJson, specs, fixture engine) | 1,008 + 22 | Shrink: kotlinx-serialization replaces MiniJson (phase 1); typed DTOs (phase 2) |
| `alerts` (SMN CAP, MiniXml, outline) | 950 | Keep MiniXml (no first-party KMP XML); trim with phase 2 |
| `meridian-cli` | 1,176 | Shrink: kotlinx-serialization replaces `Json.kt`; render from typed model (phase 2) |
| M0.1 probes (`probe` packages, storage probe) | ~450 + Swift probe tests | **Delete**; CI tests call the real API instead (phase 1) |
| storage SQLite | 182 | Keep; codec becomes kotlinx-serialization JSON (phase 2) |
| **Total main** | **8,601** (tests 5,527) | Target: **≤ 3,500 main, ≤ 2,500 tests** |

## Big abstractions questioned

1. **Per-sample provenance model** (`Provenance`, `Derivation`, `Contribution`, `MethodId`, `NativeResolution`, `Retrieval`, `Quantity`/`VerticalReference` string ids, `ValidTime`, `SampleValue`, `Series`, `FeatureData`). Built for a future blend. Solstice needs current conditions, hourly rows and daily rows. **Replace** with typed rows: `Forecast(current, hourly: List<Hour>, daily: List<Day>, freshness, attributions)` where each field is a typed nullable `Double`. The blend, if it resumes, adds only what it proves it needs.
2. **`ValueObject` base with `parts` lists.** It hand-rolls `equals` to avoid `data class`. Pre-1.0 there is no binary contract to protect. **Replace** with `data class` (constructor stays internal where callers must not build results).
3. **Four outcome variants** (`Available`, `Partial`, `Unavailable`, `Failed`, two of them identical). **Replace** with one sealed result: `Ok(value, stale: Boolean)` | `Failed(reason: Problem)`, `Problem` an enum. Each request returns one result, not a per-feature map.
4. **Three `WeatherStore.write` overloads plus a clear-generation token.** **Replace** with one `write(key, record, clearGeneration)`.
5. **`contractspike` package + `@ExperimentalWeatherContractSpike` on every type.** The API ships to Solstice. **Rename** to `io.meridian`, drop the marker.
6. **Hand-written JSON (MiniJson, CLI `Json.kt`) and the record codec.** **Replace** with `kotlinx-serialization-json` (Apache-2.0, JetBrains). MiniXml stays.
7. **M0.1 probes and three consumer harnesses.** They proved the toolchain in M0.1. **Delete**; the Android sample, the CLI and one Swift test against the real API prove the same.
8. **Verification code inside the shipped library.** **Move** to a non-shipped JVM module; it still reproduces the M0.3 report.

## Lint guardrails (AI-written code)

- Kotlin compiler: `explicitApi()` on library modules, `allWarningsAsErrors = true`.
- detekt (Apache-2.0) as a required CI check. Thresholds: `CyclomaticComplexMethod` 8, `LongMethod` 30, `LargeClass` 300, `NestedBlockDepth` 3, `ReturnCount` 2, `LongParameterList` 6, `ComplexCondition` 3; plus `SwallowedException`, `TooGenericExceptionCaught`, `UnusedPrivateMember`, `UnusedParameter`, `ForbiddenComment` (TODO/FIXME), `MagicNumber` (excluding tests). Use the latest release that runs against Kotlin 2.4 (1.23.8 stable first; 2.0.0 alpha only if 1.23.8 cannot parse the code).
- `ci/loc_budget.py`: fails if non-test Kotlin LOC exceeds the budget in `ci/loc_budget.txt`. The budget only goes down.

These are starting thresholds from detekt's rule set, not an established standard; they are tightened as the code shrinks.

## Phases

- **Phase 1 (no public API change, Sonnet):** lint baseline; delete probes; move verification; kotlinx-serialization for JSON. Behaviour and public API unchanged; all platform CI green.
- **Phase 2 (public API rewrite, needs owner decision D1):** items 1–5, the codec, CLI and sample updated; one PR per module group. [Opus] designs the type sketch, Sonnet implements.
- **Phase 3:** set the LOC budget at the new size; tighten detekt thresholds.

## Owner decisions

- **D1:** Replace the detailed provenance model with simple typed forecast rows, and rename the public API. Solstice's calls change once (it is not released yet). The blend work (tasks 35–38) would restart from the simpler model. Recommended: yes.

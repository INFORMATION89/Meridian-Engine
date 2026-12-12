# Meridian — Project Overview

**Document type:** Human-readable project summary  
**Status:** Derived from PLAN.md, updated 2026-12-12
**Authority:** PLAN.md is the authoritative master plan. This overview summarizes it and does not replace its technical decisions or acceptance criteria.

## What is Meridian?

Meridian is an independent weather engine designed to power weather applications and other products. It gathers information from suitable weather sources, evaluates the quality of that information, combines forecasts and observations, and returns structured results with source information, freshness, uncertainty, and explanations.

Meridian is not a weather app. It does not own screens, maps, charts, saved locations, notifications, or user-facing presentation. Applications choose how to display and use the information they receive.

Solstice is intended to be an important first consumer of Meridian, but Meridian must be useful to other apps without depending on Solstice.

## What makes Meridian different?

The central goal is **Level 2 weather intelligence**: improve the usefulness of existing weather models and observations instead of attempting to build a new fundamental weather-prediction model.

Over time, Meridian is intended to:

- Choose suitable weather sources for each place, variable, and forecast period.
- Evaluate their quality, coverage, freshness, and historical performance.
- Combine multiple existing forecast models when doing so improves the result.
- Learn from verified observations and correct systematic regional errors when there is enough evidence.
- Explain uncertainty, source disagreement, and the reasons behind important results.
- Detect and track weather phenomena when available evidence and validated methods support it.
- Provide historical and climatological context without confusing it with a current forecast.

Meridian will not build its own fundamental numerical weather-prediction model or global climate model. Its intelligence will come from better selection, combination, validation, and processing of existing information.

## Where should it run?

The design target includes:

- Windows
- macOS
- Linux
- Android
- iOS

The goal is a consistent weather API and shared meteorological behaviour across those platforms. The approved initial technology is Kotlin Multiplatform for the shared core, Ktor for HTTP, and optional SQLDelight/SQLite behind a storage contract. Desktop uses JVM-first distribution on Windows, macOS, and Linux; iOS is consumed through a Swift-friendly framework facade. Rust/UniFFI and native desktop libraries are deferred unless real consumer requirements justify them.

A platform is not considered supported just because the code compiles. Its actual library or framework must be loaded and exercised by the kind of application expected to use it.

## Privacy and operation

Meridian is local-first. Its normal use should not require the project owner or app developer to operate a Meridian server, database, account system, telemetry service, or AI service.

Weather requests go directly from the user's device to eligible providers when their terms and technical requirements permit it. Local cache and learning data remain on the device by default.

Telemetry and data contribution are off by default. Any future sharing must be optional and require clear, separate consent. Before a person opts in, the app must explain what information is collected, why it is needed, where it is sent, who receives it, and how long it is kept. Users must be able to inspect an example of the data, withdraw consent, and delete eligible local data.

AI may help contributors build the project, but the released engine must not need an AI model, AI account, credential, inference service, or token budget.

## How the weather intelligence will develop

The roadmap is staged so that each capability is supported by evidence before it becomes a product promise.

| Stage | What it establishes |
|---|---|
| M0 — Foundation | Repository governance, licensing, documentation, and CI |
| M0.1 — Platform proof (complete) | Confirmed the KMP/Ktor/SQLDelight candidate path across the CI-tested targets; production baseline approved |
| M0.2 — Public API and storage (complete) | Establish application requests and optional storage |
| M0.3 — Verification foundation (complete) | Compare forecasts with later observations reproducibly |
| M1 — First forecast (approved) | Deliver the experimental engine and CLI forecast path |
| M2 — Source resilience | Add source selection, provenance, cache, fallbacks, and clear failure reporting |
| M3 — Official alerts | Normalize alerts while preserving the authority that issued them |
| M4 — Observations | Assess station measurements and their local representativeness |
| M5 — Multi-model forecast | Combine existing models and communicate their disagreement and uncertainty |
| M6 — Independent consumers | Prove that different applications can integrate Meridian without Solstice |
| M7 — Regional intelligence | Improve forecasts using verified local performance, calibration, and bounded corrections |
| M8 — Weather events | Detect and track supported weather phenomena |
| M9 — Historical context | Add licensed historical and climatological information |
| M10 — Radar and nowcasting | Build regional precipitation detection and short-term evolution where data supports it |

The first stable release must deliver meaningful, validated intelligence from multiple sources and regional evaluation. Advanced radar, climatology, and other capabilities can remain experimental until their own evidence gates are met.

## How Meridian relates to Solstice

Solstice is a consumer application. It owns its interface, saved places, settings, refresh schedule, and notification decisions. Meridian supplies structured weather information and explanations through a public API.

Meridian must not copy Solstice's UI or application-specific behaviour into the engine. Other consumers must be able to use the same weather contracts independently.

## Current project status

**Meridian is experimental and is not ready for production use.**

M0.1 platform proof is complete for the approved CI-only acceptance, and the production technology baseline has been approved. The five-job CI run #224 passed, covering an Android x86_64 emulator, an iOS ARM64 simulator with a native Swift consumer, and JVM desktop consumers on Windows, macOS, and Linux, plus dependency/license auditing.

The approved baseline is Kotlin Multiplatform + Ktor + optional SQLDelight/SQLite, with JVM-first desktop distribution and a Swift-friendly iOS framework facade. Rust/UniFFI and native desktop ABIs are deferred unless concrete consumer requirements justify reconsideration. See [ADR-0003](docs/decisions/ADR-0003-approved-production-technology-baseline.md).

Android ARM64 runtime, physical Android/iOS devices, native desktop ABIs, and final mobile release-package notice inclusion remain explicitly unverified. Mobile notice inclusion must be staged and verified before public mobile distribution.

The experimental API and CLI provide forecasts, search, optional offline storage and official rain alerts for Mexico. Named models and the on-demand blend are available for testing. The scientific blend comparison, distributed Android qualification and stable release are still open.

## What happens next?

Keep the CLI and engine usable, collect feedback from the internal macOS preview, and qualify the Android AARs in a standalone consumer. Solstice live integration follows its approved development sequence. Scientific evaluation and stable release each retain their [own acceptance gates](PLAN.md#11-milestones-and-acceptance-criteria).

## Project documents

- [Master plan](PLAN.md) — authoritative scope, architecture boundaries, milestones, and acceptance gates.
- [AI implementation plan](AI_IMPLEMENTATION_PLAN.md) — detailed execution instructions for coding agents.
- [Project rules](RULES.md) and [agent instructions](AGENTS.md) — repository working and automation requirements.
- [AI policy](AI_POLICY.md) and [AI cost policy](AI_COST_POLICY.md) — contributor AI boundaries and resource-efficiency rules.

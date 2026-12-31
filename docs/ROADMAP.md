# Meridian roadmap

**Reviewed:** 2026-12-12

Meridian is an independent weather engine for applications. Our immediate goal is to use the engine in real conditions, make it easy to integrate, and improve forecasting methods only when evidence supports them.

## Delivery priorities

| Deliverable | Status |
| --- | --- |
| Working engine and CLI | Implemented; experimental |
| macOS menu bar preview | First internal build ready for owner feedback |
| Android SDK qualification | Distributed AARs pass on API 29 and 36 emulators; physical-device check pending |
| Private development builds and reliability | Ongoing, guided by real usage |
| Solstice live integration | Pending the physical-device check and Solstice's own live-data milestone |
| Scientific blend evaluation | Temperature and wind evaluated for one season; precipitation not evaluated; in review |
| Stable public release | Pending all applicable acceptance gates |

The [macOS preview](https://github.com/INFORMATION89/Meridian-Engine/tree/main/samples/macos-preview) provides a way to use Meridian before Solstice's live-data milestone. Android package qualification, scientific evaluation and physical-device testing remain separate.

## Capability milestones

| Area | Status |
| --- | --- |
| M0 / M0.1 — Foundation and platform proof | Completed for the approved scope |
| M0.2 — Public API and storage contracts | Approved; experimental API since simplified |
| M0.3 — Verification foundation | Approved |
| M1 — Forecasts | Implemented |
| M2 — Provenance and source resilience | Initial behavior implemented; multi-provider catalog and fallback deferred until a second provider |
| M3 — Official alerts | SMN rain alerts implemented for Mexico; broader coverage not claimed |
| M4 — Observations | Future work |
| M5 — Multi-model forecasts | Initial blend implemented; first comparison of temperature and wind in review |
| M6 — Independent consumer compatibility | CLI and platform consumers exercised. macOS preview built for feedback. Android package qualified on emulators; physical devices pending. |
| M7 — Regional intelligence | Future, evidence-gated |
| M8 — Weather events | Future |
| M9 — Historical and climatological context | Future |
| M10 — Radar, satellite and nowcasting | Future, regional feasibility-gated |

Milestone numbers identify capabilities and acceptance gates. They do not require unrelated work to wait. Work in small verified slices, keep the engine independent, and use development artifacts to collect feedback.

The [international research baseline](https://github.com/INFORMATION89/Meridian-Engine/blob/main/docs/reports/INTERNATIONAL.md) separately evaluates US and Dutch stations. Rain occurrence and peak wind results are specific to that sample. Mexico validation remains independent.

## Release gates

Meridian is experimental. A stable release requires documented and reproducible scientific evaluation, reliable consumer integration, applicable platform verification, privacy and security review, provider rights, third-party notices and owner approval. Internal use does not establish forecast accuracy or production support.

## Further information

- [README: available features and how to try Meridian](https://github.com/INFORMATION89/Meridian-Engine/blob/main/README.md)
- [Current engineering tasks and test evidence](https://github.com/INFORMATION89/Meridian-Engine/blob/main/continue.md)
- [Master plan: architecture, detailed milestone requirements and acceptance gates](https://github.com/INFORMATION89/Meridian-Engine/blob/main/PLAN.md)
- [Project rules](https://github.com/INFORMATION89/Meridian-Engine/blob/main/RULES.md)

This page is a readable summary, not a competing implementation specification.

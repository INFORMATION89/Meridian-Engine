# Meridian-Engine — Rules

**Project:** Meridian (the reusable weather engine)  
**Repository:** INFORMATION89/Meridian-Engine  
**Status:** Working rules baseline, reconciled with PLAN.md on 2026-11-26

These rules govern the design, implementation, testing, and maintenance of Meridian. They take priority over speed and convenience. Changes to these rules require the project owner's approval and a corresponding decision record.

## Adopted project decisions

1. **Repository identity:** the repository is INFORMATION89/Meridian-Engine. The product and library name remains Meridian.
2. **Production technology:** owner-approved baseline is Kotlin Multiplatform, Ktor, and optional SQLDelight/SQLite behind an engine-owned storage contract; desktop is JVM-first across Windows, macOS, and Linux; iOS uses a Swift-friendly framework facade. Rust/UniFFI and native desktop ABIs are deferred unless concrete consumer evidence justifies reconsideration. See PLAN.md section 5 and ADR-0003.
3. **Storage boundary:** the core remains independent of concrete databases. SQLDelight/SQLite is the approved initial optional implementation behind a storage boundary; Room is not a Meridian-wide requirement. M0.2 defines the schema and extension contract.
4. **Clean-room policy:** CLEAN_ROOM.md is a separate, authoritative policy. This file explains when it applies but does not duplicate its detailed requirements.

## 1. Read before every session

1. Read this file and CLEAN_ROOM.md before changing code or project documentation. Every AI-assisted task must follow AI_POLICY.md and AI_COST_POLICY.md; read the sections relevant to the task rather than repeatedly loading unrelated material.
2. Read the relevant decision, status, and roadmap sections. For PLAN.md and other long documents, search for the active milestone and read only the sections needed for the current task. Do not load the full master plan unless the task is a plan audit or rewrite.
3. Read the approved specification for the task. A research note or draft is not automatically an approved implementation requirement.
4. Inspect the actual repository, code, tests, and build configuration. Start with targeted searches and relevant line ranges; expand only when the evidence requires it.
5. Report contradictions, missing decisions, and outdated documentation before relying on them. Do not repeat repository exploration already completed for the same commit unless something changed.

## 2. Meridian's purpose and boundaries

1. Meridian is a reusable weather-data and forecasting engine exposed as a library.
2. Meridian has no user interface: no screens, navigation, visual styling, presentation components, or app-specific copy.
3. Consuming applications depend on Meridian. Meridian must never depend on Solstice or another consuming application. Solstice is only the first reference consumer, never an architectural authority or a required build/test dependency. Meridian must build and pass its own tests without checking out Solstice.
4. The core must not depend on Android Context, an application's lifecycle, or a UI framework.
5. Meridian does not schedule refreshes. The consuming application decides when to refresh and supplies scheduling facilities.
6. Meridian returns structured, documented data. Each application decides how to present it.
7. Accounts, analytics, advertising, tracking, social features, AI providers, model downloads, and remote services require explicit approval.

## 3. Approval boundaries and technical autonomy

Follow the authority model in PLAN.md and AI_IMPLEMENTATION_PLAN.md. These rules do not require owner approval for every routine implementation choice.

1. **Owner review is required** before changing product scope or principles, privacy or consent commitments, legal/licensing obligations, external data-sharing or hosted-service design, paid or recurring costs, the production language/shared-core decision, major platform/consumer compatibility promises, public API compatibility, persistent-data formats/retention, releases, or destructive/external actions.
2. **Technical autonomy is expected** within an approved milestone and specification. Agents may choose internal structures, routine implementation details, focused tests, and reasonable supporting dependencies when they remain within the approved architecture and public contracts, have no unapproved paid/recurring cost or legal/privacy impact, and are documented and verified.
3. Agents may implement algorithmic details that satisfy an approved specification and its scientific acceptance criteria. A new meteorological capability, a change in data meaning, a change to the approved scientific method or its assumptions, promotion of adaptive weights/corrections, or any weakening of an evaluation gate requires a reviewed specification and owner approval where it changes the approved product or scientific contract.
4. A dependency may be selected autonomously only after documenting why it is needed, its supported targets, maintenance and security posture, licence, size, and verification. Escalate if it introduces legal uncertainty, a recurring/paid service, significant platform restrictions, a new trust boundary, or a strategic architecture commitment.
5. Before owner review, present the problem, evidence, bounded proposal, alternatives, trade-offs, maintenance cost, licensing/privacy implications, and affected modules. Do not merely ask the owner to choose between unexplained technical options.
6. If an implementation choice proves unsuitable, use evidence to recommend a replacement. Do not silently alter product scope, public semantics, or strategic boundaries.
7. Do not interrupt the owner for routine technical choices. Ask only when the work crosses one of the owner-review boundaries or cannot proceed safely within the approved scope.

## 4. Architecture and dependency boundaries

1. Keep domain models, units, provenance, source selection, blending, alert normalization, and platform-independent logic in the owner-approved Kotlin Multiplatform core. Follow PLAN.md section 5 and ADR-0003. Rust/UniFFI and native desktop ABIs are deferred and must not be introduced as part of routine implementation.
2. Keep provider-specific request and response details inside that provider's adapter. Provider DTOs must not leak into the public domain model.
3. Put platform-specific implementations behind narrow interfaces or in the appropriate platform source sets. Do not add platform dependencies to common code for convenience.
4. Access storage, HTTP, time, and other external capabilities through explicit interfaces or injected dependencies. Core logic must be testable without a real network, database, device, or wall clock.
5. Do not introduce a dependency-injection framework into the core without approval. Prefer explicit construction.
6. Keep module responsibilities narrow: shared weather semantics in the core; provider adapters in their own modules; optional concrete storage behind an interface; language bindings isolated from engine internals; deterministic fixtures and fakes in test support.
7. The core must not depend on provider adapters, storage implementations, or consuming applications. Avoid circular dependencies.
8. Do not expose transport DTOs, database entities, vendor SDK types, or platform-specific types in the stable public API.
9. Keep the public API small and application-neutral. Existing API sketches remain proposals until approved.

## 5. Weather data integrity

1. Use SI units internally. Unit conversion and locale-specific formatting belong to consuming applications.
2. Represent instants and time-series timestamps internally in UTC. Apply local time zones only where calendar interpretation or presentation requires them.
3. Never silently mix observations, forecasts, derived values, and corrected values. Their nature must be explicit.
4. Preserve a source's native temporal resolution. Any interpolation, aggregation, or resampling must be explicit, tested, and represented in metadata or provenance.
5. Missing, unavailable, stale, invalid, and zero values are distinct states. Never use a plausible numeric default to conceal missing data.
6. Keep variable identity, units, valid time, issue time, and measurement time unambiguous.
7. Preserve quality information that affects interpretation, such as station distance, elevation difference, observation age, source freshness, and model spread.
8. Never present a model estimate as a direct observation.

## 6. Provenance is mandatory

1. Every returned weather value must retain enough provenance to explain where it came from.
2. Identify contributing sources and, where applicable, model identifiers and blend weights.
3. Record relevant issue and fetch times, freshness, transformations, corrections, and whether a fallback was used.
4. A correction must identify its amount, the observations or statistics that informed it, and its applicable window or lead time.
5. Results must explain which sources were selected, skipped, or unavailable and why (for example: outside coverage, disabled, missing key, stale, rate-limited, or failed).
6. Applications obtain source names and required credits from Meridian's result or source metadata. Never guess or hardcode attribution in a consuming application.
7. When values are combined, preserve the lineage of their inputs. Do not remove provenance merely to simplify an API.

## 7. Weather sources and external services

Before adding or changing a source:

1. Read its official API documentation, applicable terms, licence, attribution requirements, and rate-limit policy.
2. Record its operator, documentation and terms links, access type, coverage, supported features, update cadence, resolution, key requirements, costs, limits, and minimum request interval.
3. Prefer documented APIs. Website-reading adapters are best-effort and must never be the sole source for a critical feature.
4. Keep source metadata declarative where practical. Do not scatter coverage, attribution, tier, and rate-limit rules through unrelated code.
5. Keep credentials out of source control, build files, fixtures, logs, crash reports, and public artifacts. Use the consuming application's approved secure configuration mechanism.
6. Respect rate limits, minimum intervals, cache headers, expiry information, and source terms. A refresh request must never bypass a provider's limits.
7. Isolate source failures. Use only approved fallbacks and record them; never silently present stale or lower-quality data as if it came from the preferred source.
8. Document known shared upstream data or dependencies before treating multiple models as independent inputs to a blend.
9. Test adapters offline against recorded responses. Live-service checks supplement but never replace deterministic tests.
10. Re-check terms and behaviour when an integration changes materially. Do not assume an endpoint or licence remains unchanged forever.

## 8. Forecasting, observations, and alerts

1. Scientific or statistical changes require a written rationale and reproducible verification. Plausibility alone is not evidence of better forecast skill.
2. Establish and retain a baseline before changing source selection, model weights, bias correction, interpolation, or other forecast logic.
3. Evaluate changes against appropriate historical forecasts and observations. Report relevant metrics by variable and forecast lead time; examples include MAE and RMSE for continuous values and Brier score for precipitation probabilities.
4. Compare a proposed blend or correction with the previous Meridian result and a reasonable reference, such as the best individual model. Claim improvement only when evidence supports it.
5. Do not introduce adaptive weights, local learning, or statistical correction without sufficient data, documented safeguards, deterministic tests, and archive-based evaluation.
6. Keep uncertainty and model disagreement available to consumers. Do not imply precision unsupported by the input data.
7. Select observations using approved quality criteria such as distance, elevation difference, and age. Thresholds must be named configuration, not unexplained constants.
8. Preserve the meaning and lifecycle of official alerts. Where CAP is used, respect identifiers, sender, status, message type, references, updates, cancellations, severity, urgency, certainty, validity, and geographic areas.
9. Alerts are not forecast values. Do not average or casually rewrite official warning messages. Deduplicate and resolve updates or cancellations according to the approved alert specification while preserving source and authority.
10. Do not implement later-phase capabilities, such as radar nowcasting, ahead of their approved milestone and specification.

## 9. Configuration and dependency versions

1. Operational values must have named, documented configuration: weights, thresholds, distances, age limits, time windows, cache lifetimes, call intervals, rate limits, and retention periods.
2. Do not scatter unexplained numeric constants through adapters or core algorithms.
3. Each configurable default must state its unit, purpose, and rationale. Validate configuration at the boundary and fail clearly when invalid.
4. Keep configuration separate from algorithms so applications can configure supported behaviour without forking the engine.
5. Agents may introduce or adjust internal parameters when they are implementation details of an approved specification, remain within its scientific method and public behaviour, and include boundary tests and rationale. A new consumer-configurable threshold, a changed default that materially changes forecast results, or a parameter that changes the approved scientific method, data meaning, or product behaviour requires a reviewed specification and owner approval.
6. Centralize and lock dependency versions using the package/build system selected in PLAN.md (Gradle version catalog and dependency locking for KMP; Cargo only if a Rust component is later approved). Do not scatter unpinned versions across modules.

## 10. Storage, caching, privacy, and retention

1. The core defines storage contracts; it does not depend on a concrete database.
2. An optional SQLDelight/SQLite implementation may provide the official local storage backend. It depends on the core contract, never the reverse. Do not make Android Jetpack Room a required engine dependency.
3. For v1, the Storage SPI is internal to Meridian. Consumers cannot inject or implement storage adapters. The public weather API must remain independent of storage technology and support no-persistence operation. An optional official SQLDelight/SQLite implementation depends on the internal storage contract. Reconsider a public extension point only through a separate owner-approved decision backed by a concrete consumer need.
4. Document what is stored, why it is needed, where it is stored, how long it is retained, and how it is deleted.
5. Do not store saved-place history or introduce location tracking into Meridian. Persist only the minimum data required by explicitly approved engine functions.
6. Apply the approved retention period to forecasts, observations, statistics, and cached responses. Do not extend retention silently.
7. Cache according to each provider's cadence, expiry, and terms. A cache must never cause stale data to appear fresh.
8. Do not transmit location history, raw coordinates, forecast logs, or diagnostics to a server by default.
9. Any optional sharing of forecast errors or other data is off by default and requires a separate, explicit opt-in. Before consent, disclose the exact data fields, purpose, destination, recipients, and retention; provide an inspectable payload example, withdrawal controls, and deletion of eligible local data. Declining must not reduce ordinary weather functionality. A hosted collection service additionally requires an approved server design and legal review before implementation.
10. Do not build a remote learning or aggregation service as a shortcut for local functionality.

## 11. Clean-room development and licensing

CLEAN_ROOM.md is the authoritative policy for permitted research sources, independent specifications, implementation sessions, source records, and code-similarity concerns. Read and follow it before writing or changing implementation code. If its requirements cannot be met, stop and report the blocker.

Review every new dependency for maintenance, supported targets, and licence compatibility before adding it. Keep Meridian's Apache-2.0 licence and notices accurate.

## AI-assisted development and optional chat adapters

Contributor use of AI for engineering and occasional manual data analysis is governed by `AI_POLICY.md`. Read it before using a coding agent or sharing project data with an AI tool. Claude Code sessions must follow the "Session and context hygiene" rules in `AI_COST_POLICY.md` section 6 (one task per session, no mid-session model switches, short always-loaded files, denied noisy paths); CI enforces the file-length limits. Meridian has no AI runtime integration: the shipped engine must not call a model, require an AI provider or credentials, or incur token costs. An optional MCP adapter may be considered outside the weather core to expose approved read-only queries to an external chat client; it must not become a core dependency and requires its own specification and owner approval.

## 12. Testing and verification

Follow `AI_COST_POLICY.md` when selecting AI/tool usage and verification scope. Choose tests according to the changed surface and risk: do not run expensive platform or historical suites for unrelated documentation changes, do not duplicate equivalent coverage, and never omit checks required by the affected risk or release gate.

1. Core logic must have deterministic unit tests. Use fake clocks, fake HTTP clients, and fixtures where applicable.
2. Test each source adapter offline with representative recorded responses, including empty, malformed, partial, stale, and error responses.
3. Test rate-limit enforcement, minimum intervals, cache expiry, fallback selection, provenance propagation, and partial-source failures.
4. Test units, time zones, daylight-saving transitions, UTC conversion, and date boundaries explicitly.
5. Test CAP parsing, alert updates, cancellations, deduplication, and geographic matching with recorded examples.
6. Changes to blending, weighting, observations, or correction logic require reproducible archive verification. Record the baseline, dataset, period, metrics, and result in the pull request.
7. Ordinary unit tests and the normal build must not require network access.
8. Test every supported target to the level promised by the project. A single successful compile is not sufficient to advertise platform support.
9. Report scientific verification separately from compilation and unit-test results. A passing build does not prove meteorological correctness.

## 13. Documentation and decisions

1. Maintain one source of truth for each topic. Do not duplicate decisions across documents and allow them to drift.
2. The project decision document records decisions in force. When a decision changes, update it and add a dated history entry.
3. Specifications define intended behaviour and acceptance criteria before implementation begins.
4. The roadmap records remaining work; the continuation document records the current state and next concrete step; the history log records completed changes.
5. Update the relevant specification, decision record, roadmap, and continuation notes when implementation changes their truth.
6. Resolve contradictions by correcting the authoritative document. Do not leave conflicting versions appearing valid.
7. Mark ideas, research findings, and proposals as such until approved.

## 14. Git and pull requests

1. Work on a feature branch. Merge development work into main through a pull request; do not push ordinary development work directly to main.
2. The initial repository bootstrap may create the first commit on main because an empty repository has no commit from which to branch. After bootstrap, use branches and pull requests.
3. Keep commits focused and explain what changed. Do not combine unrelated refactors with feature work.
4. Never commit credentials, API keys, private datasets, local configuration, IDE state, generated build output, or machine-specific paths.
5. A pull request must state its purpose, affected modules, design decisions, sources consulted, tests run, archive-verification results when relevant, licence implications, and known limitations.
6. Do not add a dependency without explaining why the standard library or an existing dependency is insufficient and checking maintenance, platform support, and licence compatibility.
7. CI must pass before merge. Once CI is established, protect main and require the checks to pass.

## 15. Done means verified

A change is complete only when all applicable conditions are met:

1. The implementation follows the approved specification and these rules.
2. Relevant unit, fixture, integration, and platform tests pass.
3. Scientific changes have the required archive verification and reported metrics.
4. Source attribution, provenance, error states, and fallback behaviour are correct.
5. Public API and persistent-data compatibility have been considered and documented.
6. Documentation and decision records reflect the actual implementation.
7. CI passes, licensing has been checked, and the pull request describes what was and was not verified.
8. Any untested platform, live source, or device behaviour is explicitly labelled as unverified.

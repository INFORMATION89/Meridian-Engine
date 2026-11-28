# M0.2 dependency boundaries (task S5)

Derived from the raw Gradle output in this folder (`engine-dependencies.txt` and the four `insight-*.txt` files), produced on `86bc39e1593a73bfc535070e4b5584e94d57ba71` (see `README.md`). Interop constraints come from `../MER-0.1-platform-validation.md` and `../../decisions/ADR-0003-approved-production-technology-baseline.md`. This is analysis only: no build file, lockfile or dependency was changed.

## Diagram

```mermaid
flowchart LR
  subgraph consumers["Consumers (standalone, public API only)"]
    DC[desktop-consumer<br/>JVM]
    AC[android-consumer<br/>Android]
    IC[ios-consumer<br/>Swift package]
  end
  subgraph core[":engine (Kotlin Multiplatform)"]
    COMMON[commonMain<br/>kotlin-stdlib 2.4.21<br/>kotlinx-coroutines-core 1.11.0<br/>ktor-client-core 3.6.1<br/>sqldelight runtime 2.4.1]
    DESK[desktop<br/>ktor-client-cio<br/>sqldelight sqlite-driver]
    AND[android<br/>ktor-client-android<br/>sqldelight android-driver]
    IOS[iOS<br/>ktor-client-darwin<br/>sqldelight native-driver]
  end
  DC --> DESK
  AC --> AND
  IC --> IOS
  DESK --> COMMON
  AND --> COMMON
  IOS --> COMMON
```

Arrows are "depends on". Nothing points from `:engine` to a consumer, to Solstice, to UI, to a hosted service or to an AI runtime.

## What the engine depends on

| Layer | Direct dependencies seen in the report |
|---|---|
| common | `org.jetbrains.kotlin:kotlin-stdlib` 2.4.21; `org.jetbrains.kotlinx:kotlinx-coroutines-core` 1.11.0; `io.ktor:ktor-client-core` 3.6.1; `app.cash.sqldelight:runtime` 2.4.1 |
| desktop (JVM) | `io.ktor:ktor-client-cio` 3.6.1; `app.cash.sqldelight:sqlite-driver` 2.4.1 (brings `jdbc-driver`; `org.xerial:sqlite-jdbc` 3.53.4.0 appears in the runtime classpath) |
| Android | `io.ktor:ktor-client-android` 3.6.1; `app.cash.sqldelight:android-driver` 2.4.1 |
| iOS | `io.ktor:ktor-client-darwin` 3.6.1; `app.cash.sqldelight:native-driver` 2.4.1 (brings `co.touchlab:sqliter-driver` 1.3.3) |

Gradle settings include only `:engine`, `:desktop-consumer` and `:android-consumer`. The Swift consumer is a Swift package outside Gradle.

## Boundary checks against the report

| Claim | Result |
|---|---|
| Core has no Solstice dependency | Holds. No `solstice` coordinate appears anywhere in `engine-dependencies.txt`. |
| Core has no UI dependency | Holds. No Compose or other UI toolkit coordinate appears. |
| Core has no hosted-service or AI SDK | Holds. No Firebase, Sentry, OpenAI or Anthropic coordinate appears. |
| Core has no telemetry | Mostly holds. `com.android.tools.analytics-library` appears only under the `androidLintTool` configuration, which is Android build tooling and not part of the shipped runtime. |
| Networking is behind the Ktor engine abstraction | Holds. Only `ktor-client-core` is in common; each platform adds one engine. |
| Persistence is optional | Cannot be shown from dependencies alone. SQLDelight is a common dependency, so the non-persistent mode must be proved by contract tests (M0.2 spec section 7), not by the dependency graph. |

## Limits of this evidence

- The report has 1,396 lines marked `FAILED`. These are nodes Gradle did not resolve on the Linux x86_64 host; the README does not state why. Declared coordinates and versions in the graph are usable, but resolved artifact contents are not verified here. The iOS and Android configurations are the most affected.
- `dependencyInsight` was run for the `desktopRuntimeClasspath` configuration only. Android and iOS runtime classpaths were read from `:engine:dependencies`, not inspected with `dependencyInsight`.
- Kotlin 2.4.21 (stdlib) appears next to Kotlin 2.4.0 as the Gradle plugin runtime and 2.3.10 on the SQLDelight tooling classpaths (`ProbeDatabaseIntellijEnv`, `ProbeDatabaseMigrationEnv`). The first is the library the engine ships; the others are build tooling. Do not read them as a version conflict without a runtime check.
- A dependency graph proves what is declared, not what a release package contains. Release-package notice inclusion is still not verified for mobile.

## Interop constraints carried from M0.1

| Platform | What was exercised | Constraint for M0.2 contracts |
|---|---|---|
| Android | x86_64 emulator, 8/8 instrumentation tests; Ktor Android engine; SQLDelight android-driver | ARM64 runtime and physical devices are **not tested**. Do not claim them. |
| iOS / Swift | ARM64 simulator; Ktor Darwin engine; native Swift consumer; XCFramework with `ios-arm64` and `ios-arm64-simulator` slices | Direct Swift `async` over the generated bridge does not propagate Task cancellation (PR #21). The cancellation facade is an open owner decision (PR #24). Physical devices and release-package notices are **not tested**. |
| JVM desktop | Windows, macOS and Linux consumers; CIO engine; SQLDelight sqlite-driver; self-contained app image (169.7–183.0 MiB, probe sizes only) | Native desktop ABIs (`.dll`/`.dylib`/`.so`) are **not tested**. |
| All | Fixture-based tests use a local deterministic HTTP server, never a live provider | The Darwin fixture tests have shown intermittent first-request stalls (run #221 and CI run 46088942543). Treat Darwin timing assertions as environment-sensitive until S1's fix is verified on CI. |

Support labels follow `PLAN.md`. Nothing here upgrades a "not tested" cell.

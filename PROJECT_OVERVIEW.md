# Meridian — Project overview

Meridian is an independent, open-source weather engine for applications. Its purpose is to make existing weather forecasts easier to consume, compare and evaluate, while preserving the information needed to understand their limitations.

## Product direction

Meridian builds on existing weather models instead of creating its own global numerical weather model. Over time it aims to select and combine suitable forecasts, evaluate them against observations, explain uncertainty and apply regional corrections only when the evidence supports them.

Applications own their interface, preferences, saved places and advice. Meridian owns the weather data contract and scientific processing. Solstice is a reference consumer, not a dependency. The macOS menu bar preview is another deliberately small reference consumer, intended for internal everyday testing.

## Principles

- Independent and reusable across Android, iOS, macOS, Windows and Linux.
- Local-first, with no mandatory Meridian backend, account or AI service. Live weather queries go to providers; local storage is optional.
- Traceable source attribution, timestamps, freshness, missing data and uncertainty.
- Reproducible scientific evaluation before claiming forecast improvements.
- Platform support based on actual artifact and runtime tests, not compilation alone.

## Where to follow the project

The [README](README.md) describes available capabilities, how to try the CLI and current platform limitations. The [roadmap](docs/ROADMAP.md) gives the delivery sequence. [continue.md](continue.md) tracks engineering tasks and verification evidence. The [master plan](PLAN.md) remains authoritative for scope, architecture and stable-release acceptance gates.

Meridian remains experimental. No stable public release is available.

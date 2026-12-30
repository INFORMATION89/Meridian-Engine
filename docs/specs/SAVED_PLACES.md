# Saved places for the Meridian CLI

**Status:** owner-approved 2026-12-19 ("Yes on saved places, integrate with meridian functionality so it works in cli").
**Scope:** `meridian-cli` only. The engine, its storage contract and the public `io.meridian` API are unchanged.

## Purpose

Let a person keep a short list of named places and reuse them from the CLI, and let the macOS preview read and change the same list through the CLI.

## Ownership

`PROJECT_OVERVIEW.md`: applications own their interface, preferences, saved places and advice; Meridian owns the weather data contract. The CLI is an application, so it owns this file. The engine is not involved, and no location history is collected.

## Storage

- Path: `$MERIDIAN_HOME/places.json` when `MERIDIAN_HOME` is set and non-blank, otherwise `~/.config/meridian/places.json`.
  - `meridian.home` system property is an internal test override, checked between the environment variable and the home directory.
- UTF-8 JSON:
  ```json
  {"schema": "meridian-places/1", "places": [{"name": "Mexico City, Mexico", "latitude": 19.43, "longitude": -99.13}]}
  ```
- The file holds only place names and coordinates the person chose. It has no timestamps, queries, forecasts or account data.
- Writes create the directory, write a sibling temporary file, then replace the file atomically (falling back to a normal replace when the file system cannot do an atomic move).
- At most **20** places, newest first. Adding when full is refused until one is removed.
- A missing file is an empty list. An unreadable file, invalid JSON or an unknown schema is refused with one sentence naming the path, and exit code 4. The CLI never overwrites a file it could not read.

## Commands

```
meridian places [list] [--json]
meridian places add <place name> [--label <name>] [--timeout <1-60>] [--fixtures] [--json]
meridian places add <latitude> <longitude> [--label <name>] [--json]
meridian places remove <index|name> [--json]
meridian places clear [--json]
meridian forecast --saved <index> [options]
meridian blend --saved <index> [options]
```

- `add` with a place name resolves it exactly like `forecast` does: the same search, timeouts and ambiguity rules. The stored name is the resolved `Name, Admin, Country` label, or `--label` when given.
- `add` with coordinates stores `--label` if given, otherwise `19.43, -99.13` formatted to two decimals.
- Adding coordinates that already exist (compared at four decimals) updates the name and moves the entry to the front instead of duplicating it.
- `remove` takes a 1-based index or a case-insensitive exact name.
- `--saved <index>` is 1-based and mutually exclusive with a positional place. It uses the stored coordinates and name as the forecast label.
- `--json` prints the resulting list after every subcommand, in the storage schema.

## Exit codes

Same as the existing CLI: `0` ok, `2` wrong usage (including an unknown saved index or name), `3` place not found or ambiguous, `4` no data (including an unreadable places file), `5` rate limited, `10` internal error.

## Edge cases

- Empty list: `No saved places.` on stdout, exit 0.
- Removing from an empty list, a bad index, or an unknown name: one sentence on stderr, exit 2.
- Ambiguous place name on add: the existing explanation and candidate lines on stderr, exit 3.
- Duplicate names with different coordinates are allowed; removal by name then refuses as ambiguous ("more than one saved place is called ...; use an index").
- JSON output is one object and one trailing newline.

## Acceptance criteria

- Offline unit tests cover: empty list, add coordinates, add by name with fixtures, label override, duplicate update, limit, list text and JSON, remove by index and name, ambiguous removal, clear, invalid file, unknown index, `--saved` in forecast and blend, and mutual exclusion with a positional place.
- `:meridian-cli:detekt`, `:meridian-cli:test` and the LOC budget pass.
- The macOS preview can list, save and remove places through these commands.

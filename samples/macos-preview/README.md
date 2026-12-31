# Meridian Desktop Preview

An internal SwiftUI menu bar app for trying Meridian on macOS. It runs the bundled Meridian CLI and reads its [versioned forecast JSON](../../docs/specs/MERIDIAN_CLI_JSON_SCHEMA.md). Use it to exercise the consumer contract and report how refreshes and failures behave during normal use.

## Run

1. Open `Meridian Desktop Preview.app` on the development Mac.
2. Click the weather symbol in the menu bar. Type a city: the search runs as you type after a short pause, and Return (or Find) runs it immediately. If several places match, choose one from the list.
3. Refresh manually or turn on automatic refresh. Use Quit in the panel to stop the app.

The panel shows current conditions, apparent temperature, six hourly entries, five days, forecast fetch time in the selected place's time zone, and source credits. A dash indicates a missing value. The last successful forecast stays visible and is labelled after a refresh fails. The preview defaults to Best Match and displays only provider-supplied rain probabilities.

Places you choose in this session appear as Recent places under an empty search field when nothing is saved, with a Clear action. Places you bookmark are saved through the CLI and appear under an empty field as Saved places, shared with `meridian places`; remove them with the x beside each row. Recents live in memory only. Help in the panel footer, or ⌘? while the panel is open, opens the [Menu bar app](https://github.com/INFORMATION89/Meridian-Engine/wiki/Menu-bar-app) help page in the default browser. Pressing Escape clears the field first and dismisses the panel when it is already empty; the clear button empties the field.

## Opening the preview can look like nothing happened

The owner reported being unable to open the first preview build. On macOS ARM64, a subsequent launch with `open` started the signed app and left its process running. The preview has no Dock icon or startup window by design (`LSUIElement`). Its first visible control is the weather symbol in the macOS menu bar.

The owner later opened the menu bar item and retrieved a Mexico City forecast. The screenshot confirms launch, menu item visibility, and a forecast result on the owner's desktop. The cause of the original opening difficulty is unknown.

Apple's menu bar guidance notes that the system can hide menu bar extras when the menu bar is crowded, so a missing symbol is not proof that the app failed to launch. The symbol now shows a plain weather icon before the first forecast instead of a dash, and shows the temperature beside it once a reading exists.

## Forecast content is clipped after a search

The owner's screenshot shows the panel after finding **Mexico City**. The location, search field, and footer were fully visible, while the current weather row was cut off at the top and the high and low row was barely visible. Hourly and daily forecasts, update time, and source credits were outside the visible area. The menu bar showed the weather icon without a temperature, even though the panel showed 23 °C.

The panel was then restructured: current conditions (symbol, temperature, conditions, apparent temperature, high and low) are pinned above a bounded scrolling area that holds the hourly, daily, update-time, and credit detail. The menu bar label is a symbol plus a short temperature (`23°`) and falls back to the first hourly reading when the forecast has no current entry.

The restructured panel was checked on the owner's Mac with the bundled CLI in fixtures mode: the current row stays fully visible, the hourly and daily detail renders, and the menu bar shows the temperature (`18°`). The scrolling area needs a fixed height because a `MenuBarExtra` window sizes to its content's ideal height and a flexible `ScrollView` contributes none. A live Open-Meteo forecast in dark appearance also rendered correctly, and the scrolling content is inset so the overlay scroller does not cover the right-hand columns.

Model: GPT-6.2 Sol (model label shown in the desktop UI), for the original clipping report.
Model: SubQ Savant 1.4 Free (`subq-savant-1.4-free`), for the layout fix.

## Design notes

The preview follows Apple's Human Interface Guidelines for [menu bar extras](https://developer.apple.com/design/human-interface-guidelines/the-menu-bar#Menu-bar-extras), [popovers](https://developer.apple.com/design/human-interface-guidelines/popovers) and [searching](https://developer.apple.com/design/human-interface-guidelines/searching). The menu bar label is a template SF Symbol with minimal text, and the panel stays compact and bounded. A window-style extra is used instead of a menu because place search and a forecast need standard controls; the guidelines prefer a menu only when the functionality is simple enough. Quit stays visible in the panel.

The search flow also follows Baymard's autocomplete findings: a manageable result list, no nested scrollbar, disambiguating place names, and a visible active state for the field. Search-as-you-type is debounced and cancels the previous request; the weather request interval and the place-search interval are separate, and a place chosen during the weather interval is queued rather than dropped.

## Build

On a Mac with Swift 6 and the macOS 13 or later SDK, download a matching-architecture `meridian-cli-macos` Actions artifact. Extract the outer ZIP and then its inner `meridian-cli-macos.tar.gz`. Use the CLI version for that build. The tested input was [artifact 16635816075](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/49017998298/artifacts/16635816075), CLI 0.1.0.

```sh
bash samples/macos-preview/test.sh
bash samples/macos-preview/build.sh /path/to/meridian.app 0.1.0 /path/to/output
open '/path/to/output/Meridian Desktop Preview.app'
```

The build copies the signed CLI and its Java runtime, compiles the app, adds the project licence and notices, then ad hoc signs and verifies the entire bundle. Use an empty output location for each build. The tested artifact is Apple silicon. The bundle is for local development. Developer ID signing, notarization and Intel runtime verification are outside this slice.

For a deliberate offline GUI session, first quit any running instance, then run:

```sh
open -n '/path/to/output/Meridian Desktop Preview.app' --args --fixtures
```

Try **Springfield** for ambiguous results and **Mexico City** for a unique place. Sample weather carries a visible label.

## Network and privacy

Finding a place sends the entered name through the CLI's GeoNames-backed search. A resolved place's coordinates are sent through the CLI to Open-Meteo for weather. The preview makes no request at startup. Refresh uses the selected coordinates, so it can skip further place searches. Automatic refresh is off initially and, when selected, uses Meridian's 15-minute freshness interval. Manual requests are separated by at least three seconds. A rate-limit result pauses all further requests for 15 minutes. These are preview-side safeguards in addition to the bundled CLI's own request limits.

The query, selection, forecast, and automatic refresh setting live in memory until quit. The preview keeps only the last successful forecast. Saved places are the one exception: they are kept by the CLI in `~/.config/meridian/places.json` (or `$MERIDIAN_HOME/places.json`) so `meridian places` and the preview share one list, and they contain only the names and coordinates you chose. The preview has no location tracking, telemetry, account, or weather history on disk. The bundled CLI and operating system manage their own runtime process resources. The live service is for eligible non-commercial testing. [Open-Meteo terms](https://open-meteo.com/en/terms)

## Verification

`test.sh` decodes the existing CLI fixtures and exercises missing data, ambiguous places, incompatible schemas, stale fallback, automatic recovery, output limits, deadlines and child reaping after cancellation. It runs offline. Hosted CI provides a separate macOS Swift check.

On the Apple silicon development Mac (macOS 27.2.1, Swift 6.4.2), the app launched and the signed bundle passed verification after ZIP extraction. The ZIP was 62.2 MB, including the bundled runtime. One idle resident-memory reading was 36 MiB and an offline bundled forecast took about 0.36 seconds. The first local live CLI attempt returned `offline` after 11.8 seconds. A retry returned 12 hourly and five daily entries in 1.05 seconds. On 2026-12-30 the owner reported using the preview day to day and that it works.

Model: GPT-6 family (exact assigned model identifier unavailable).

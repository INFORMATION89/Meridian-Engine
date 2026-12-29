# Meridian Desktop Preview

An internal SwiftUI menu bar app for trying Meridian on macOS. It runs the bundled Meridian CLI and reads its [versioned forecast JSON](../../docs/specs/MERIDIAN_CLI_JSON_SCHEMA.md). Use it to exercise the consumer contract and report how refreshes and failures behave during normal use.

## Run

1. Open `Meridian Desktop Preview.app` on the development Mac.
2. Click the weather symbol in the menu bar. Enter a city, then click Find. If several places match, choose one from the list.
3. Refresh manually or turn on automatic refresh. Use Quit in the panel to stop the app.

The panel shows current conditions, apparent temperature, six hourly entries, five days, forecast fetch time in the selected place's time zone, and source credits. A dash indicates a missing value. The last successful forecast stays visible and is labelled after a refresh fails. The preview defaults to Best Match and displays only provider-supplied rain probabilities.

## Opening the preview can look like nothing happened

The owner reported being unable to open the first preview build. On macOS ARM64, a subsequent launch with `open` started the signed app and left its process running. The preview has no Dock icon or startup window. Its first visible control is a cloud with a dash in the macOS menu bar before a city is selected.

The owner later opened the menu bar item and retrieved a Mexico City forecast. The screenshot confirms launch, menu item visibility, and a forecast result on the owner's desktop. The cause of the original opening difficulty is unknown.

## Forecast content is clipped after a search

The owner's screenshot shows the panel after finding **Mexico City**. The location, search field, and footer are fully visible. The current weather row is cut off at the top, and the high and low row is barely visible at the bottom of the forecast area. Hourly and daily forecasts, update time, and source credits are outside the visible area. The menu bar shows the weather icon without a temperature beside it, even though the panel shows 23 °C.

To reproduce, open the menu bar panel, enter `mexico city`, click **Find**, and inspect the panel when the result appears. The expected layout shows the full current weather row, including conditions, apparent temperature, and daily high and low, with more detail available through scrolling. The screenshot confirms clipping in the initial view. Whether scrolling exposes all forecast content and what causes the clipping remain open.

Model: GPT-6.2 Sol (model label shown in the desktop UI).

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

The query, selection, forecast, and automatic refresh setting live in memory until quit. The preview keeps only the last successful forecast. It has no location tracking, telemetry, account, or weather history on disk. The bundled CLI and operating system manage their own runtime process resources. The live service is for eligible non-commercial testing. [Open-Meteo terms](https://open-meteo.com/en/terms)

## Verification

`test.sh` decodes the existing CLI fixtures and exercises missing data, ambiguous places, incompatible schemas, stale fallback, automatic recovery, output limits, deadlines and child reaping after cancellation. It runs offline. Hosted CI provides a separate macOS Swift check.

On the Apple silicon development Mac (macOS 27.2.1, Swift 6.4.2), the app launched and the signed bundle passed verification after ZIP extraction. The ZIP was 62.2 MB, including the bundled runtime. One idle resident-memory reading was 36 MiB and an offline bundled forecast took about 0.36 seconds. The first local live CLI attempt returned `offline` after 11.8 seconds. A retry returned 12 hourly and five daily entries in 1.05 seconds. Menu interaction and both appearances still need an owner check on the Mac.

Model: GPT-6 family (exact assigned model identifier unavailable).

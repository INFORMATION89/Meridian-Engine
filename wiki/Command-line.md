# Command line

The `meridian` command prints a forecast, a model comparison or the official alerts for a place. It runs on macOS, Windows and Linux and brings its own Java runtime, so you don't need Java installed.

## Get it

Download the build for your system from a successful run of the [Meridian CLI workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/workflows/meridian-cli.yml) (you need to be signed in to GitHub, and the files expire after a while). On macOS the zip holds a second `.tar.gz` file: extract that too.

To build it yourself, install JDK 21 and run this from the source folder:

```sh
./gradlew :meridian-cli:installDist
```

The command is then at `meridian-cli/build/install/meridian/bin/meridian` (`meridian.bat` on Windows).

## Get a forecast

Give a place name in quotes, or a latitude and longitude:

```sh
meridian forecast "Mexico City"
meridian forecast 19.43 -99.13
```

You get the current conditions, the next 24 hours and the next 10 days, followed by the data sources. If a name matches several places, Meridian lists them with their coordinates and stops. Add the state or country, or use the coordinates.

Change what you see with these options:

| Option | Does |
| --- | --- |
| `--current`, `--hourly`, `--daily` | Show only those parts. You can combine them. |
| `--hours 1-48` | Number of hours (24 by default) |
| `--days 1-10` | Number of days (10 by default) |
| `--units imperial` | °F, inches and mph instead of °C, mm and km/h |
| `--model gfs`, `--model ifs` | Use the NOAA GFS or ECMWF IFS model instead of Open-Meteo's best match |
| `--model accuweather` | Use AccuWeather with your own key from the `MERIDIAN_ACCUWEATHER_KEY` environment variable (metric only, up to 12 hours and 5 days) |
| `--json` | Print JSON for scripts instead of a table |
| `--timeout 1-60` | Seconds to wait for the provider (15 by default) |

## Compare two models

```sh
meridian blend "Mexico City"
```

`blend` shows the hourly forecast as the average of NOAA GFS and ECMWF IFS, with the temperature range between them. The agreement column is the share of models that expect rain. It is not a chance of rain, and nobody has measured yet whether the average is more accurate than either model alone.

## Check official alerts

```sh
meridian alerts --lat 19.43 --lon -99.13
meridian alerts --lat 19.43 --lon -99.13 --lang es
```

Alerts come from Mexico's SMN and cover Mexico only. For a place outside Mexico, Meridian says it isn't covered and doesn't contact anyone. Add `--summary` to print only the coverage, the number of alerts and any problems.

## Save places

Keep a short list of places so you don't have to type them each time:

```sh
meridian places add "Mexico City"
meridian places add 32.53 -117.02 --label Home
meridian places
meridian forecast --saved 1
meridian places remove 2
meridian places clear
```

The list holds up to 20 places, newest first. `--saved` takes the number shown by `meridian places`. The [menu bar app](Menu-bar-app) uses the same list.

## When a command fails

Meridian prints one sentence about what went wrong and exits with a code that scripts can check:

| Code | Meaning |
| --- | --- |
| 0 | Worked |
| 1 | Worked in part (some data was missing) |
| 2 | The command was typed wrong |
| 3 | No place matched, or more than one did |
| 4 | No data came back |
| 5 | Too many requests. Wait a few minutes. |
| 10 | Meridian itself failed |

`alerts` uses codes 1 and 4 a little differently: 1 means the alert list may be incomplete and 4 means alerts are unknown right now. `meridian --help` lists every command and option. [Fixing problems](Fixing-problems) covers the common messages.

# Meridian command line

The `meridian` command prints a forecast, a model comparison or the official alerts for a place.

**Status:** experimental. Version 0.1.0 is not released yet.

## Try it

Build with JDK 21, from the repository root:

```sh
./gradlew :meridian-cli:installDist
```

```sh
meridian-cli/build/install/meridian/bin/meridian forecast "Mexico City"
```

On Windows, run `meridian.bat` from the same folder. CI also builds packages that bring their own Java runtime: open a successful run of the [Meridian CLI workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/workflows/meridian-cli.yml). The files expire after 7 days.

## Use

```sh
meridian forecast "Mexico City"
meridian forecast 19.43 -99.13 --units imperial
meridian blend "Mexico City"
meridian alerts --lat 19.43 --lon -99.13 --lang es
meridian places add "Mexico City"
meridian forecast --saved 1
```

Alerts cover Mexico, the United States and its territories. `meridian --help` lists every option and exit code, and the [command line guide](../wiki/Command-line.md) explains them.

## License

Apache 2.0. See [LICENSE](../LICENSE) and [THIRD-PARTY-NOTICES.md](../THIRD-PARTY-NOTICES.md) for dependency licenses and data credits.

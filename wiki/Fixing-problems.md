# Fixing problems

## I can't find the menu bar symbol

The menu bar app has no Dock icon or window, only a weather symbol near the clock. Before the first forecast it shows the symbol without a temperature.

macOS hides menu bar items when there isn't room, for example on a small screen or when an app with many menus is in front. Switch to Finder, which has short menus, and look again. If you use an app that manages the menu bar, check whether it hid the symbol.

To check that the app is running, open Activity Monitor and search for Meridian.

## macOS won't open the app

The preview isn't signed with a developer certificate. Control-click it in Applications, choose **Open**, then **Open** again. If that option doesn't appear, open System Settings, go to Privacy & Security and click **Open Anyway** next to the message about Meridian.

## The panel says "Last forecast"

The latest refresh failed, so the app is showing the forecast it fetched before. The **Updated** time tells you how old it is. Refresh again once you're back online.

## No matching place

Check the spelling, or try a larger city nearby. On the command line you can also give a latitude and longitude, such as `meridian forecast 19.43 -99.13`.

## Several places match

Pick the right one from the list in the panel. On the command line, add the state or country (`"Springfield, Illinois"`) or use the coordinates Meridian prints next to each match.

## Too many requests

Meridian uses the free tier of its providers, which limits how often anyone can ask. When a provider says no, the menu bar app pauses for 15 minutes and the command line exits with code 5. Wait and try again.

## Could not look up the place name

Meridian couldn't reach the place search. Check your internet connection, or give a latitude and longitude, which skips the search.

## Alerts say "not covered"

Official alerts only cover Mexico for now. Outside Mexico there is nothing to show, and Meridian says so rather than implying there are no warnings.

## Still stuck

Open an [issue](https://github.com/INFORMATION89/Meridian-Engine/issues) with what you did, what you saw and the version shown at the bottom of the panel or printed by `meridian --version`.

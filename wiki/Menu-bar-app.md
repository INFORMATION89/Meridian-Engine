# Menu bar app

Meridian Desktop Preview puts the current temperature in the Mac menu bar. Click it to search for a place and see the next hours and days. It needs macOS 13 or later. The builds made so far are for Apple silicon Macs.

The app is an internal preview. It isn't signed with a developer certificate, so it comes as a zip from a development build rather than from a download page.

## Open it

1. Unzip the file and drag **Meridian Desktop Preview** to Applications.
2. Open it. If macOS says it can't check the developer, Control-click the app, choose **Open**, then **Open** again. You only do this once.
3. Look at the right side of the menu bar for a weather symbol. The app has no Dock icon and no window. The symbol is the whole app.

If you don't see the symbol, the menu bar may be full. See [Fixing problems](Fixing-problems#i-cant-find-the-menu-bar-symbol).

## Find a place

Click the symbol and start typing a city in the search field. Results appear after a short pause, or press Return to search right away. When several places share a name, such as Springfield, pick the right one from the list. If the list says there are more matches, add the state or country to the search.

Once you pick a place, the panel shows:

- the temperature, what it feels like, the conditions and today's high and low
- the next six hours and the next five days
- when the forecast was fetched, in that place's time zone
- the sources the data came from

A dash means the provider sent no value for that item. The menu bar shows the temperature for the place you picked, such as `23°`.

## Save places

Click the bookmark next to the place name to save it. Saved places appear under the search field when it's empty. Click one to load its forecast, or click the x beside it to remove it.

Saved places are shared with the command line, so a place you save here also appears in `meridian places`. The app keeps up to 20.

Places you open without saving show up under **Recent places** until you quit. **Clear** empties that list.

## Refresh

Click the circular arrow or press ⌘R to fetch the forecast again. Turn on **Refresh automatically every 15 minutes** at the bottom of the panel to keep it current while the app runs. Automatic refresh starts off each time you open the app.

If a refresh fails, the app keeps the last forecast on screen and marks it **Last forecast**. Check the time next to **Updated** to see how old it is.

## Keyboard

| Key | Does |
| --- | --- |
| Return | Search now |
| Escape | Clear the search field. Press it again to close the panel. |
| ⌘R | Refresh the forecast |
| ⌘? | Open this help page |
| ⌘Q | Quit |

## Get help

Click **Help** at the bottom of the panel, or press ⌘? while the panel is open, to open this page in your browser.

## Quit

Click **Quit** at the bottom of the panel or press ⌘Q. The app forgets recent places and the last forecast when it quits. Saved places stay.

## Sample weather

Developers can open the app with built-in sample data and no network. It shows a **Sample weather** label at the top of the panel. If you see that label, the numbers are not a real forecast.

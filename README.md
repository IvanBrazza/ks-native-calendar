# Native Calendar for Kiosk Satellite (0.2.6)

Experimental independent plugin for KS 2026.12.8 or newer. Three native dashboard cards: Calendar Day, Calendar Agenda and Calendar Week, using the KS template renderer rather than a WebView. No extra Home Assistant sensors, tokens, integrations or external services are needed.

## Build and installation

This archive is **source**, not an installable plugin ZIP. It does not contain a compiled DEX. To build on GitHub, create a repository, commit the archive contents (including `.github/workflows/build.yml`), and run **Actions → Build developer plugin**. Download the workflow artifact and extract it; the plugin ZIP is inside. It is a developer ZIP, not a community-directory release. Alternatively install JDK 17+, Python 3, Android SDK platform 35 and Android build tools 35.0.0, set `ANDROID_HOME`, then `bash build.sh`. The script uses the upstream official SDK and builder from main; optionally pass an existing checkout of https://github.com/jxlarrea/kiosk-satellite-plugins as its first argument. Pass a platform version as the second argument if your installed Android platform differs, for example `bash build.sh /path/to/sdk 36`. For a reproducible build, retain the SDK checkout's commit SHA.

1. Open Kiosk Satellite **Settings → Plugin Manager**, enable plugins.
2. Open **Developer Tools → Install from ZIP**, on device or in Remote Admin. Select the built ZIP from `dist/` (not this source archive). Review and trust the plugin, then enable it.
3. Open **Native Calendar** in Plugin Manager. Add your `calendar.*` entities in **Calendars**. Choose a display name and colour for each. Kiosk Satellite versions that support filtering the picker show calendar entities only. Configure the look-ahead and interval.
4. Open your native dashboard in edit mode and **Add card → Calendar Day**, **Calendar Agenda** or **Calendar Week**. Resize to fit. Day is designed for a large portrait card (12 columns × 12 rows by default). Agenda settings let you change the title, event count and calendar label visibility. Week is best on a wide panel; it is a rolling seven-day overview, not a month grid. It shows up to three upcoming/ongoing events per day with an overflow count.
5. Tap the arrow icon to open the built-in full-screen calendar. The refresh icon invokes the plugin's Refresh calendar command. The built-in calendar uses its own existing KS calendar settings, which may differ from this plugin's selection.

## Calendar Day

A portrait-oriented, single-day schedule in the style of a conventional day calendar. The native vector template shows the month, weekday and date; an all-day strip; a labelled hourly grid; colour-tinted event rectangles sized by duration; side-by-side overlapping events; and a green current-time marker that uses the template clock and updates every minute. Finished events remain visible. Overnight events are clipped to the displayed range, and titles are clipped to their assigned rectangles. The timeline fills the card at the chosen width and height. Reducing the row count redistributes the timeline vertically while the event lanes span the card. Labels and controls scale uniformly to preserve their proportions.

- **Day timeline** in plugin settings: start and end hours (08:00–20:00 by default; 24 means midnight). If the end is not after the start it is adjusted to at least one hour later.
- **Previous / Home / Next** buttons: select a day from seven days in the past to the end of the configured look-ahead. The selection is shared by all Day cards on that kiosk and resets when the plugin restarts.
- **Refresh**: requests calendar data again. The calendar and external-arrow buttons open the built-in full-screen KS day calendar (not necessarily the selected date).
- Light and dark skins are respected, with per-calendar colours; use `#009FC8` for the cyan appearance. Existing configured colours are retained.
- Up to three all-day events and 60 timed events are drawn, with overflow notices; appointments outside the configured hours are counted rather than drawn. The layout uses wall-clock hours; a repeated hour at the autumn DST transition is not shown as a separate axis interval.
- The timeline is read-only: no search, date picker, in-card filtering, scrolling or event editing. Use the built-in calendar shortcut for the full-screen calendar experience.

## Data and lifecycle

The plugin sends read-only `calendar.get_events` requests using KS's authenticated Home Assistant WebSocket connection, one calendar at a time. The query starts at local midnight rather than the current time, so finished events remain available to the day card. Navigating to an earlier day extends the query to that date; the additional history can increase response size. It never receives credentials. It retains the most recent good event data in memory and marks failed refreshes; data is not written to disk, transmitted to third parties or logged. It automatically polls only while at least one card is shown, refreshes on return and permits manual refresh. An in-flight request can finish after the card hides. If Kiosk Satellite reports its 32 KB response limit, the plugin bisects the date range and merges overlapping results. A failed range preserves the last complete refresh of that calendar. The card shows a short error and the plugin log includes the calendar ID and request dates. A single day that exceeds the limit is reported in the card and log. Card data is bounded to 24 agenda entries and three entries per day for the week. Time zone is the Android device's zone; align it to HA for all-day dates. All cards on a kiosk share the configured calendar sources; title and agenda length are per-card. No event editing, interactive month grid or scrolling is included. Day navigation and the displayed hour range are shared across instances. Increase the card height or lower its event count if rows clip. The week only shows events still ongoing or in the future.

## Validation status

Run `bash tests/test.sh` for Java fixture and template checks. After building, use `bash tests/test.sh dist/kiosk-plugin-sdk-1.jar` to compile and run the same tests against the official SDK. Install the developer ZIP on the kiosk and open Calendar Day to verify live events for your calendars. If a refresh fails, check the Day footer and Native Calendar’s log in Plugin Manager.

References: [SDK cards](https://github.com/jxlarrea/kiosk-satellite-plugins/blob/main/docs/dashboard-cards.md), [HA access](https://github.com/jxlarrea/kiosk-satellite-plugins/blob/main/docs/home-assistant.md), [build docs](https://github.com/jxlarrea/kiosk-satellite-plugins/blob/main/docs/getting-started.md), [HA calendars](https://www.home-assistant.io/integrations/calendar/).

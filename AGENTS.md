# AGENTS.md

Instructions for coding agents that work on DiPlay.

## Checks

Run the CI command from `.github/workflows/android.yml` before you report a change as done:

```sh
./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :home:testDebugUnitTest \
  :mobile:lintDebug :home:lintDebug :maphost:lintDebug \
  :mobile:assembleDebug :home:assembleDebug :maphost:assembleDebug
```

Set `ANDROID_HOME` or `local.properties` if Gradle cannot find the SDK.

## Adding or moving a setting

The Settings screen is grouped by driver goal, not by implementation.
`SettingsCategory`, `SettingsSection` and `SettingsInformationArchitecture` at the top of
`common/src/main/java/com/shilapi/xcertplay/DiPlayActivity.kt` define the groups.
`SettingsLayoutPolicyTest` fails when a section has no category or has more than one.

### Choose the category

Ask which goal the driver has when they look for the setting. Use the first row that fits.

| Category | Put a setting here when it controls… | Examples |
| --- | --- | --- |
| Connection | how the iPhone connects and how DiPlay starts | connection setup, connect on open, start with the car, its early start and its repair, one Wi-Fi channel, car Bluetooth pause, USB permissions, car hotspot automation, iPhone choice, MFi certificate (CH341), Android permissions |
| Display | how CarPlay and DiPlay look on the head-unit screen | day/night mode, picture, size, resolution, frame rate, dock, system bars, multi-window resolution, split screen, video while parked, HEVC video, direct video output, low-latency decoding, app icon on the home screen |
| Audio | what the driver hears | media and navigation streams, music buffer, buffered music, audio focus, other iPhone sound as music |
| Navigation | location and turn-by-turn guidance | location to iPhone, turn hints, dashboard map and HUD map (with their sizes, positions and centre-screen card) |
| Vehicle | how CarPlay fits this car and its driver | driving side, wheel keys (Siri, joystick and map zoom), car button, gestures that conflict with the head unit |
| Diagnostics | troubleshooting evidence | diagnostic reports |
| Experiments | every feature under test, and only those | car hotspot import, wheel navigation volume, call echo cancellation |
| Overview | nothing new | see "Overview" below |

There is no "Advanced" page: a rarely changed or firmware-specific setting that is not experimental goes to the category of its goal, with its risk in the "i" details.
An experimental setting goes to Experiments (see "Experiments" below).
Exception: a gated control that only its own audience sees, and that completes an everyday goal, stays in that goal's category.
Example: auto car hotspot needs ADB but appears only for car-hotspot users, so it is in Connection.

### Experiments: the suffix and the page go together

Mark an experimental setting with the title suffix ` (experimental)`, never `· experimental`, a dash, or an `Experimental …` prefix.
DiPlay has two languages, and each MUST use its form: `(experimental)` in English and `(экспериментально)` in Russian.

A title carries the suffix if and only if the setting is on the Experiments page.

1. Register the feature in `Experiments.all` (`common/.../Experiments.kt`) with a key from `ExperimentKeys` (`shared/...`), its title, its group (Connection, Display, Audio, Dashboard, Wheel), how to read it and how to turn it off.
   An action that changes the head unit once (for example one Wi-Fi channel) has `state = null`: it is not counted and "Turn off all" leaves it.
2. Draw its control in the group's function on the Experiments page with `experimentToggle(...)`.
   It writes `exp <key>: off → on` to the session log before it saves.
3. Log what the feature does at run time with the same prefix: `ExperimentLog.event(context, key, "applied …")`, `refused: …`, `fallback …` or `error …`.
   Shared code that cannot reach `ExperimentLog` writes `ExperimentKeys.line(key, event)` to its own diagnostic callback.
   An event MUST NOT contain a hotspot name, a password or other words that `DiagnosticRedactor` drops.
4. Hide an experiment that only works on another make in `SettingsInformationArchitecture.hiddenExperiments`.
5. Its sub-settings (sizes, positions, choices) move with it and carry no suffix of their own.
6. The setup guide MAY offer an experiment beside the page, with an "Experimental" badge.
   Its switch uses the experiment's title and logs `ExperimentLog.toggled(..., reason = "setup guide")`.

To promote a feature out of Experiments: remove the suffix in both languages, remove it from `Experiments.all`, and move its control to the category that fits.
Its run-time lines keep their `exp <key>:` name, so old and new reports search alike; a switch writes a plain `Setting <key>: off → on` line instead of `ExperimentLog.toggled`, and the diagnostic report prints its value among the regular settings.
Promoted in 1.4.0: the dashboard and HUD maps (Navigation), direct video output and low-latency decoding (Display), buffered music (Audio).
Promoted in 1.5.0: one Wi-Fi channel and the boot auto-start repair (Connection).
Removed in 1.5.0: the music and call cards on the cluster (the car's own skin and HUD show both); `RetiredSettings` turns them off once.
`ExperimentsTest` and `AdaptiveSettingsUiTest.experimentalTitlesLiveOnlyOnTheExperimentsPage` fail when the suffix and the page disagree.
The diagnostic report lists every experiment, on or off, with the time of its last change.

### Add the code

1. To extend an existing card, add the control inside the `filteredSection(...)` block of a card in the correct category.
2. For a new card, add a `SettingsSection` entry and map it to exactly one category in `SettingsInformationArchitecture.sectionsByCategory`.
3. Build the new card with `filteredSection(content, SettingsSection.X, …)` inside `allSettingsSections()`.
   A plain `section(...)` call there MUST NOT be used: it renders on every category page.
4. A setting MUST NOT appear in two categories.
   Overview quick settings are the only duplicates. They MUST use the same persistence as the full control. Overview SHOULD NOT have more than four quick settings.
   Since 1.2.0 it has five, by the owner's choice: connect on open, default connection mode, full screen, open after the car starts, guidance volume.
   A header shortcut MAY duplicate a Display setting when it uses the same persistence.
5. Apply a change to the running session when that is safe (a live setter, the next audio stream, an open window). Otherwise it waits for the next connection, and the description MUST say so.
   A setting that only takes effect at the next connection MUST call `markReconnectNeeded()` after it saves.
   This shows the bar "Applies at the next connection" with "Reconnect now". Its dialog button says "Save".
   A settings change MUST NOT drop a running session by itself: no `connect()` or `reconnectIfRunning()` from a setting.
   Only an explicit connect request reconnects: the bar's own button, or the setup guide's "Connect now".
   `SettingsNextConnectionTest` and `ClusterSettingsConsentTest` check this.
6. Add each new string to `common/src/main/res/values/` and `values-ru/`. DiPlay ships only English and Russian.
   New Settings copy SHOULD use the `settings_` prefix. `SettingsTranslationsTest` fails when a `settings_*` string has no translation.
7. A control that opens a choice uses `button()` with the text `"Title · Value"`.
   That form renders as a setting row with the value and a chevron, and Search indexes the title.
8. When you move a control between categories, update `AdaptiveSettingsUiTest.settingsLiveWhereDriversLookForThem`.

### Overview

Overview holds the connection status, the iPhone's Bluetooth and USB links, quick settings, and, in the compact layout only, links to the categories.
Do not add a new setting to Overview. Add it to its category. Then promote it to quick settings only if drivers change it often.

## Settings layout

Spacing, size and shape in the Settings screen MUST come from one place.

1. A gap between blocks MUST use a named dp constant, such as `SETTINGS_BLOCK_GAP_DP`.
   A new literal gap value MUST NOT be added.
2. A size MUST NOT be a pixel constant (`*_PX`). Use dp, and clamp to the available window width.
   Test a menu or panel on a narrow window and on a high-density screen.
3. Controls in one row MUST have the same height.
   Corner radius MUST follow the control height. A new button MUST NOT set its own radius.
4. Every `SettingsCategory` except Overview MUST have a link in the side menu.
   Overview lists them only in the compact layout, which has no side menu; with the side menu it would repeat it.
   Language is the exception: it is not in the side menu, so Overview links to it in both layouts.
   `AdaptiveSettingsUiTest.overviewLinksToEveryOtherCategory` checks this.
5. A layout change MUST include compact and full screenshots with a large font scale.
   Add a right-to-left (`ldrtl`) screenshot when the change touches row alignment.

# Home screen widgets

Six widgets, drawn by Android with Ebbflow closed. All resize both ways, from one row (110 x 40 dp) up, follow light and dark, large text and a screen reader, and ask for no permission.

| Widget | Shows, once you press Show | Press |
|---|---|---|
| Log today | The habits you keep, and what is written down today | A habit is written down at once. One that needs a choice or a number opens the evening page |
| Today | Today's readings so far, as plain numbers | A reading opens Today |
| Last night | How long you slept and the middle of the night, with the seven nights drawn as they lay on the clock | The key opens Time |
| Last recording | How long the headset last recorded, and how much of the signal was good | The key opens the headset page |
| EEG headset | Whether it is linked, and its battery with the time it was read. Never hidden | Opens the headset page |
| Quick start | Log, Time and Headset. Nothing of the record | Opens there |

`Log today` is the widget that was here before. It keeps its class name (`rhythm.LogWidget`), so one that is already placed stays, and now starts hidden.

## Private

- The first four say `Hidden` until Show is pressed on that very widget. A press beside the rows and keys hides it again, at every size.
- Mood, stress, alcohol, smoking, weight and period are never on a widget, nor what was joined with them, nor names of apps. The headset's own name isn't either.
- No comparison, no advice, no praise. The headset's signal is only ever told as length and quality. Nothing is said about the mind.
- Samples stay in the app: the widgets say `Samples on`.

## How it works

- Each time the record is drawn, `RhythmRepository` calls `Widgets.drawn`. It leaves one small file (`no_backup/widgets/ebbflow.json`) with what the widgets may say, and only while one of them is placed. The file goes when the last widget does. Delete everything empties it.
- `WidgetFacts.kt` picks what goes into that file, `WidgetWords.kt` says it for each state, `Widgets.kt` hands it to the kit. The first two know no Android and are tested in `WidgetWordsTest`.
- A widget is drawn again when something in that file changed, when the headset's link changes, and after a restart, an update, or a new language, time or time zone. No timer and no alarm. The one wait for just after midnight was here before (`NewDay`); it now also serves Today and Last night.
- Link and battery come from the running recorder. The headset tells its battery once per recording, so it always carries a time. If Android closes Ebbflow mid-recording, the widget is put right the next time Ebbflow runs, at most about four hours later (`SyncWorker`).
- A recording ends after 30 seconds without signal.
- Presses use `MainActivity`'s fixed words (`SCREENS`). Any other opens nothing.
- `widget-kit/` is a copy of the one in Shared-Libraries-asoc. Change it there first.

## Checked, and not

Pictures at every size come from Shared-Libraries-asoc's `widget-bench`, on an emulator with a made-up record. Still to see on a real phone: the headset while it records, a habit written down from a cold start, and a maker's own launcher.

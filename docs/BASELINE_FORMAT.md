# The Baseline file: `baseline/1`

Baseline defines **your normal**. Ebbflow records **how you change over time**. A Baseline file is the
written-down normal: for every signal you choose, where it usually sits, how much it usually moves, and
when in the day and week it happens.

It is a plain JSON file, so any app (Orrery, Crocodyl, Runout, someone else's) can read it, draw it, or
compare a new reading against it without running Ebbflow.

## Rules

1. **Computed, never typed.** A Baseline file is written by an engine from the record. It carries
   `auth: machine` and the algorithm in `ver.algo`. You choose *which* signals it covers, not their numbers.
2. **Dated and kept.** Each file describes one window of days. A newer file names the one it replaces in
   `supersedes`, and the older one stays. "What was my normal in March?" is the March file.
   (This amends personal-data-repo D-AT, which calls every baseline a disposable cache: Baseline files
   live in `local/baseline/`, not `derived/`, because they are history.)
3. **Private by default.** `class: private`. The file holds your body's signals; it syncs only with the
   rest of `local/`, and only encrypted.
4. **Open format, layered engines.** The open engine (`baseline-community/1`, in `:core-rhythm`) uses
   medians and percentiles only. Baseline Advanced may write its own fields (prefixed `x_`) or its own
   files; it never changes the open numbers. Readers ignore fields they do not know.
5. **Honest about thin data.** A signal with fewer days than `min_days` is `status: too_few_days`. Views
   show it as provisional, and it never drives a change.

## Example

```json
{
  "schema": "baseline/1",
  "id": "2026-12-20-baseline-3fa91c",
  "at": "2026-12-21T07:00:00+05:30",
  "subject": "me",
  "src": "ebbflow",
  "auth": "machine",
  "class": "private",
  "ver": { "app": "0.2.0", "algo": "baseline-community/1" },
  "window": { "from": "2026-11-23", "until": "2026-12-20", "days": 28 },
  "min_days": 14,
  "supersedes": "2026-12-13-baseline-81c0d2",
  "signals": [
    {
      "key": "steps",
      "label": "Steps",
      "unit": "count",
      "category": "activity",
      "rollup": "sum",
      "status": "ok",
      "n": 27,
      "coverage": 0.9643,
      "center": 8120.0,
      "low": 5410.0,
      "high": 10950.0,
      "spread": 1630.5,
      "weekday": { "mon": 8800.0, "sat": 11200.0, "sun": 5300.0 },
      "hourly": [0.0, 0.0, 0.0, 0.0, 0.0, 0.01, 0.04, 0.09, 0.12, 0.11, 0.07, 0.05,
                 0.06, 0.06, 0.05, 0.05, 0.06, 0.08, 0.07, 0.04, 0.02, 0.01, 0.01, null]
    }
  ]
}
```

## Fields

| Field | Meaning |
|---|---|
| `schema` | Always `baseline/1`. A reader that sees another major stops. |
| `id` | `<window until>-baseline-<6 hex>`; the file name is `<id>.json`. |
| `at` | When it was computed, ISO-8601 with offset. |
| `subject` | Whose normal. `me` on a personal device. |
| `src`, `auth`, `ver` | Who computed it, always `machine`, app and algorithm versions. |
| `class` | `private` (spec §5.1). |
| `window` | The days described: `from`, `until` (inclusive), `days`. |
| `min_days` | Days a signal needs before its normal is `ok`. |
| `supersedes` | The id of the file this one replaces, if any. |
| `signals[]` | One entry per selected signal that had any data in the window. |

Per signal:

| Field | Meaning |
|---|---|
| `key` | The signal's stable key (see below). |
| `label`, `unit`, `category` | From the ontology, for display. |
| `rollup` | How a day's readings make the day's value: `sum`, `mean` or `last`. |
| `status` | `ok` or `too_few_days`. |
| `n`, `coverage` | Days with a value, and that over the window's days. |
| `center` | The median day. |
| `low`, `high` | The 10th and 90th percentile days: your usual range. |
| `spread` | 1.4826 x the median absolute deviation: the unit a deviation is counted in. |
| `active_days`, `center_active` | Optional. For something that comes and goes, like practice: the days it happened, and the median of those days. |
| `source`, `source_since` | Optional. The device most of these days came from, and since when, so a new watch is not read as a new you. |
| `weekday` | Median per weekday (`mon`..`sun`), only for weekdays with 3+ days in the window. |
| `hourly` | 24 values from midnight local time. For counters, the share of the day's total in that hour; for levels, the mean level. `null` = no readings that hour. Empty when the signal is only daily. |

A reading's **deviation** is `(value - center) / spread`. Its **band** is `below` (< `low`), `within`, or
`above` (> `high`).

## Signal keys

Lower-case dotted words; never re-used for a different meaning.

| Key | Unit | Category | Rollup | Source in the beta |
|---|---|---|---|---|
| `steps` | count | activity | sum | Health Connect |
| `distance` | m | activity | sum | Health Connect |
| `energy.active` | kcal | activity | sum | Health Connect |
| `exercise.minutes` | min | activity | sum | Health Connect |
| `hr` | bpm | heart | mean | Health Connect |
| `hr.resting` | bpm | heart | last | Health Connect |
| `hrv.rmssd` | ms | heart | mean | Health Connect |
| `sleep.minutes` | min | sleep | sum | Health Connect (counted on the day you wake) |
| `sleep.midpoint` | min after midnight | sleep | last | Health Connect |
| `screen.minutes` | min | device | sum | Usage Access |
| `app.sessions` | count | device | sum | Usage Access |
| `app.minutes:<package>` | min | device | sum | Usage Access |
| `eeg.minutes` | min | mind | sum | MW75 |
| `eeg.usable` | fraction | mind | mean | MW75 |

Other apps add their own keys under their name (`bocal.practice.minutes`, `runout.listening.minutes`).
A key Ebbflow does not know is kept and shown in the `other` category.

## Where it sits in the personal data repo

```
local/baseline/<id>.json        Baseline files, all of them
local/metrics/<key>.jsonl       one line per day (metric/1)
local/streams/<yyyy>/<id>/      every reading (stream/1, jsonl)
derived/ebbflow/                changes, the graph, the ontology (rebuildable)
```

The JSON Schema for `baseline/1` is published with the other contracts in
`Shared-Libraries-asoc/evidence-schema`.

# Ebbflow

Ebbflow is the open, local-first rhythm app: a time series of your signals (steps, heart, sleep,
phone use, EEG and records from other apps) that shows your rhythm, when it changes and how your
signals move together. Baseline defines your normal; Ebbflow sees the change over time.

- `:core-rhythm` holds the record (append-only observations), the Baseline file format
  (`baseline/1`, see [docs/BASELINE_FORMAT.md](docs/BASELINE_FORMAT.md)), change detection, the
  signal graph and the personal-data-repo export. Pure JVM, tested without the Android SDK.

It also owns EEG device connection, signal-quality checks and explicit raw-data capture.

The application builds and captures data without a proprietary dependency:

- `:core-eeg-community` provides documented packet parsing and acquisition-quality checks.
- `:app` owns Android Bluetooth, storage, and the Compose acquisition surface.
- Baseline is an optional evidence-engine integration. It may return versioned estimates or
  explanations, but Ebbflow remains authoritative for EEG observations and quality flags.

## The live reading

While the headset records, Ebbflow can say whether the signal looks more like the person's own rest or more like
their own concentrating (`own-rest/1`, in `:core-eeg-community`). It is live only and never stored.

- **Taught by the person.** Six minutes of resting and counting back in the head, in turn. No fixed rule, such as a
  theta/beta ratio, is used: which way a band moves differs between tasks and people. The old placeholder that did
  so stays removed.
- **Checked before it speaks.** Stretches left out of the learning must be told apart at least 75% of the time (half is
  chance), or the reading stays "can't tell".
- **From 4 to 20 Hz, by shape.** Muscle reaches these electrodes from about 20 Hz, so nothing above counts, and 30 to
  45 Hz only serves to notice a tight jaw. How strong the signal is never counts.
- **Rest first.** Forty seconds at the start of each recording find today's rest, because the cups never sit the same.
- **What it is.** A guess at effort. In a lab, with wet electrodes around the ear and tasks like these, one group told
  low from high effort apart about 85 to 95% of the time within a person (10 to 14 people, chance 57%,
  [PMC10565859](https://pmc.ncbi.nlm.nih.gov/articles/PMC10565859)). Across a year of driving tests the same person's
  readings agreed only weakly ([PMC10790874](https://pmc.ncbi.nlm.nih.gov/articles/PMC10790874/)). Nothing here has been
  tested with this headset yet, and music in the same cups may move the reading.

Apps the person switches on under Sharing can follow it on the phone through `rhythm-now/1`
([contract](https://github.com/mbaliga/Shared-Libraries-asoc/blob/main/docs/RHYTHM_NOW.md)): one word and a number.
"No headset? Try one" plays a made-up headset through the same code, marked as a sample everywhere.

## Build

```bash
./gradlew :core-eeg-community:test :core-rhythm:test
```

With Android SDK 35 configured in `local.properties`:

```bash
./gradlew :app:assembleDebug
```

The app is offline-first. Raw EEG is never stored, only how good the signal was in each minute.
Advanced Baseline features must be optional and must preserve source, model version, uncertainty,
and evidence grade.

The older `research_brief.md` and `build_plan.md` are retained as historical research inputs;
they are not the current cross-repository architecture.

## Licence

Licensed under the [Apache License 2.0](LICENSE) (SPDX: `Apache-2.0`). Copyright 2026 Madhav Baliga.

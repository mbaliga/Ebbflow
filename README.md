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

Ebbflow does not infer focus from a theta/beta ratio. The old bring-up placeholder was removed;
the default UI reports packet integrity, clipping, flatlining, and usable-channel coverage only.

## Build

```bash
./gradlew :core-eeg-community:test :core-rhythm:test
```

With Android SDK 35 configured in `local.properties`:

```bash
./gradlew :app:assembleDebug
```

The app is offline-first. Raw EEG storage is disabled unless the user explicitly enables it.
Advanced Baseline features must be optional and must preserve source, model version, uncertainty,
and evidence grade.

The older `research_brief.md` and `build_plan.md` are retained as historical research inputs;
they are not the current cross-repository architecture.

## Licence

Licensed under the [Apache License 2.0](LICENSE) (SPDX: `Apache-2.0`). Copyright 2026 Madhav Baliga.

# Ebbflow for iPhone

SwiftUI on the shared engine in `core-rhythm/`. iOS 18 or later. No account, no network code, no packages from outside this repository except Kotlin's own.

| Folder | What it holds |
|---|---|
| `core/` | The engine as an Apple framework, the record in SQLite, and `Desk`, the one door Swift uses |
| `App/` | Screens, Apple Health, backup |
| `Kit/` | Shared by the app, its widgets and the Focus filter |
| `Widgets/`, `Intents/` | Today and Log widgets, the Log control, Siri and Shortcuts, the Focus filter |
| `Tests/`, `Journey/` | Unit tests, and a walk through every screen that keeps pictures |

## Build

On a Mac with Xcode 26.4, a JDK 17 or later and [XcodeGen](https://github.com/yonaskolb/XcodeGen):

```
git submodule update --init
ios/scripts/build.sh
open ios/Ebbflow.xcodeproj
```

`ios/scripts/journey.sh` runs the tests in a simulator and leaves the pictures in `ios/pictures/screens`.
GitHub does the same on each push and puts the pictures on the branch `ci/ios-journey`.

## What an iPhone does not tell

- Screen time and app use: Apple shows them only inside its own sealed view.
- Unlocks, sound mode and dark theme: there is no log to read.
- Focus: only for a Focus the person adds Ebbflow's filter to.
- Whether reading a kind of Health data was refused.
- Readings while the iPhone is locked. They come in at the next unlock.

## Where things are kept

- The record: the app's own folder, encrypted by iOS until the first unlock, left out of the iPhone's backups because Apple does not allow health data in iCloud.
- Backups: a folder the person picks, never iCloud Drive, in the [age](https://age-encryption.org) format. Android and Ubuntu Touch open the same file.
- The passphrase: this iPhone's keychain.

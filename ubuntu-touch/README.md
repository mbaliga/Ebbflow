# Ebbflow for Ubuntu Touch

One click package: a Qt window, and the shared engine (`core-rhythm/`) on a small Java runtime beside it. They talk over a pipe. No account, no network; the package does not ask for one.

## What it records

| | |
|---|---|
| Steps | On phones whose port has a step counter, while Ebbflow runs and for what the counter kept since the phone started. Over days it was not opened they are shared out evenly |
| Habits | By hand, in one tap. Those it sees in the days can be kept |
| Watches, rings, other phones | From a file: Gadgetbridge, Amazfish, Apple Health, Fitbit, Samsung Health, CSV, or an Ebbflow backup or export |

Mood, stress, alcohol, smoking, weight and periods are off until turned on. Off means not read, not asked, not shown and not in an export. What is already there stays hidden, and is back when it is on again, or can be deleted for good. A locked backup keeps what was typed for it, but not what another app or device recorded; Files says so. Only the phone may delete its copy of a file another app hands over: Ebbflow tells it to once the file was read. What a person deletes is written over, and the file written anew.

## What Ubuntu Touch does not let an app do

- See which apps are used, or when the screen, sound mode or dark theme changes.
- Keep working once it is closed or the screen is off, so there are no reminders. A test's day shows on Today instead.
- Read another app's files. You hand each file over.
- Save backups by itself to a folder you pick. You send each one where you want it.

## Build

Java 21, Docker and `clickable-ut` 8.10.0, on a machine of the package's own kind (arm64 for phones):

```bash
./gradlew -p ubuntu-touch/core test jars
ubuntu-touch/package/parts.sh
cd ubuntu-touch && clickable build --arch arm64
```

`CLICKABLE_FRAMEWORK=ubuntu-sdk-20.04.1` makes the package for phones on 20.04. The Ubuntu Touch workflow makes all of them.

## Install a test build

1. From the workflow run, download `ebbflow-ubuntu-touch-arm64` and unzip it.
2. Copy the `.click` for your version, 24.04 or 20.04, to the phone.
3. Tap it in File Manager and open it with OpenStore. Or, over USB: `clickable install <file>.click`.

## Test

- `tools/look.sh` plays a script in the window and keeps pictures; it fails if the window complains.
- `tools/use.sh` makes and ticks a habit with a pointer and a keyboard, then looks in the record.
- `tools/steps.sh` runs beside a stand-in for the phone's step counter.
- `tools/old-kit.sh` plays the same scripts on 20.04's Qt 5.12, with the core of the 20.04 package.
- `tools/confined.py` runs the package inside Ubuntu Touch's own confinement.

Not covered: a real step counter, the phone's file chooser, sound, and speed and battery on a phone. Imports are tested on made-up files.

## OpenStore

Not uploaded. Before the first upload:

1. The package name is `ebbflow.asoc`. It **can't change after the first upload**.
2. Sign in at open-store.io and submit a new app under that name.
3. Upload the arm64 and amd64 packages for 24.04, and the arm64 one for 20.04.
4. Fill in the listing from `package/LISTING.md`. The workflow's `pictures-arm64` has the screenshots.

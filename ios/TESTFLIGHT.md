# From here to TestFlight

These steps need the developer's own Apple account. Nothing in this repository signs or uploads.

1. Join the Apple Developer Program (99 USD a year), if not done.
2. In Xcode, open `ios/Ebbflow.xcodeproj` and pick your team for `Ebbflow`, `EbbflowWidgets` and `EbbflowIntents`. Xcode makes the certificates and registers the ids `xyz.mdhv.ebbflow`, `.widgets` and `.intents`, HealthKit and the group `group.xyz.mdhv.ebbflow`.
3. Run it on your own iPhone first. The list below says what to look at.
4. In App Store Connect, make a new app with the id `xyz.mdhv.ebbflow`.
5. In Xcode: Product, Archive, Distribute App, TestFlight.
6. Answer the encryption question yourself. Ebbflow locks backups with standard published ciphers (ChaCha20-Poly1305, scrypt) in its own code.
7. Add yourself as an internal tester. No review is needed for that; outside testers need Apple's beta review and a public privacy page.

## Look at this on a real iPhone

- Health with your own watch and ring: does each have a line under Time, with the right name?
- One day's steps next to the Health app's own number.
- A night that crosses midnight, and one with a watch and a ring together.
- The Focus filter: turn a Focus on and off, then look at Time after the hour is over.
- A widget tap, then the same number in the app.
- Overnight: does Today fill in by itself?
- A backup into a folder, then a restore on Android.

## For App Review, later

- Health data is read, never written, never sent and never in iCloud. The app has no network code.
- Purpose text, a link to the privacy policy in the app and in the listing, and "Not a medical device" are in place or needed: the policy needs a public address and a contact.

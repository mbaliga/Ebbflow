# From here to TestFlight

These steps need the developer's own Apple account. Nothing here signs or uploads until its owner starts it.

1. Join the [Apple Developer Program](https://developer.apple.com/programs/) (99 USD a year), if not done.
2. In App Store Connect, under Apps, make a new app with the id `xyz.mdhv.ebbflow`. If the id is not offered, add it first under Certificates, Identifiers & Profiles.
3. Send a build, one of two ways:
   - **Without a Mac:** under Users and Access, Integrations, make an App Store Connect API key with the Admin role. Put four secrets in this repository: `APPLE_TEAM_ID`, `ASC_KEY_ID`, `ASC_ISSUER_ID` and `ASC_KEY_P8` (the whole file). After the merge, run **iPhone to TestFlight** under Actions. It has not been run yet, because that takes the key.
   - **With a Mac and Xcode 26:** run `ios/scripts/build.sh`, open `ios/Ebbflow.xcodeproj`, pick your team for the three targets, then Product, Archive, Distribute App.
4. Answer the encryption question yourself. Ebbflow locks backups with standard published ciphers (ChaCha20-Poly1305, scrypt) in its own code.
5. Add yourself as an internal tester. No review is needed for that; outside testers need Apple's beta review and a public privacy page.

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

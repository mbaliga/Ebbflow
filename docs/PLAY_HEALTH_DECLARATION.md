# Play Console: Health apps declaration and Data safety (draft answers)

Drafted 21 December 2026 for the first Ebbflow beta. These are suggested answers for the owner to
enter in Play Console > App content. Nothing here has been submitted.

## Health apps declaration

Health features: **Activity and fitness**, **Sleep management**, plus heart rate under the heart
category Play shows.

| Data type | Permission | Why Ebbflow needs it (user benefit) |
|---|---|---|
| Steps | READ_STEPS | Shows the person's daily step rhythm, their usual range, and when it changed. |
| Distance | READ_DISTANCE | Adds distance moved to the daily activity rhythm. |
| Active calories burned | READ_ACTIVE_CALORIES_BURNED | Adds active energy to the daily activity rhythm. |
| Exercise | READ_EXERCISE | Counts minutes of exercise per day so changes in training show on the rhythm. |
| Heart rate | READ_HEART_RATE | Shows heart rate across the day against the person's own normal. |
| Resting heart rate | READ_RESTING_HEART_RATE | Tracks the person's resting heart rate against their normal and shows when it shifts. |
| Heart rate variability | READ_HEART_RATE_VARIABILITY | Tracks HRV against the person's normal and shows when it shifts. |
| Sleep | READ_SLEEP | Shows sleep length and timing, and how sleep moves with other signals. |

Not requested: any write permission, background reading, or history beyond the 30 days Health
Connect allows by default.

## Data safety

- Data collected: **No.** Google's definition of "collected" is data sent off the device; Ebbflow has
  no internet permission and sends nothing.
- Data shared: **No.**
- Data encrypted in transit: not applicable (nothing is transmitted).
- Users can request deletion: uninstalling deletes everything; the person can also withdraw access in
  Health Connect and Usage Access.

## Other declarations

- **Usage Access (PACKAGE_USAGE_STATS):** core feature (phone use as part of the person's rhythm),
  disclosed on the Sources screen before the person opens the setting.
- **Rhythm feed permissions** (`com.bos.sphere`, `com.runout.app`, `com.asoc.bocal` and `.beta`
  `…permission.READ_RHYTHM_FEED`): custom permissions defined by the developer's own apps, requested
  in-app one app at a time from the Sources screen. Hourly usage totals only; read on the device.
- **Foreground service (connected device):** used only while recording from the EEG headset.
- **Privacy policy URL:** must point to `docs/PRIVACY.md`'s text hosted on a public page, matching the
  in-app page.
- **Target audience:** adults. **Not a medical device;** no diagnostic claims in the listing.

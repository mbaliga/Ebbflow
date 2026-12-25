# Play Console: Health apps declaration and Data safety (draft answers)

Drafted 21 December 2026, brought up to 1.0 on 23 December. These are suggested answers for the owner to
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
| Floors climbed | READ_FLOORS_CLIMBED | Adds climbing to the daily activity rhythm. |
| Respiratory rate | READ_RESPIRATORY_RATE | Shows the night's breathing rate against the person's normal. |
| Oxygen saturation | READ_OXYGEN_SATURATION | Shows blood oxygen against the person's normal. |
| Skin temperature | READ_SKIN_TEMPERATURE | Shows the night's difference from the person's own baseline. |
| Hydration | READ_HYDRATION | Counts water, so a drinking habit need not be written down twice. |
| Nutrition | READ_NUTRITION | Reads the caffeine in food records and nothing else, to compare with sleep. |
| Mindfulness | READ_MINDFULNESS | Counts mindful minutes as a habit. |
| Weight | READ_WEIGHT | Only after the person turns weight on: shows its slow change. |
| Menstruation | READ_MENSTRUATION | Only after the person turns periods on: so the cycle can explain a change in other signals. |

The first eight are asked for together from Sources. The next seven are asked for as a second step. Weight
and menstruation are each asked for alone, and only once the person has switched that measure on under
Settings > Sensitive. While the switch is off they are not read, even if the permission is still there.

Two more permissions, each asked for on its own from the Sources screen and never at first launch:

| Permission | Why Ebbflow needs it (user benefit) |
|---|---|
| READ_HEALTH_DATA_IN_BACKGROUND | Keeps the record complete on days the person does not open the app, so their normal and their changes are right. |
| READ_HEALTH_DATA_HISTORY | Fills in up to two years once, so a normal and a same-weekday comparison do not have to wait for months. |

Not requested: any write permission.

## Data safety

- Data collected: **No.** Google's definition of "collected" is data sent off the device; Ebbflow has
  no internet permission and sends nothing.
- Data shared: **No.**
- Data encrypted in transit: not applicable (nothing is transmitted).
- Users can request deletion: Settings > Delete everything wipes the record at once; uninstalling does
  too; the person can also withdraw access in Health Connect and Usage Access.

## Other declarations

- **Usage Access (PACKAGE_USAGE_STATS):** core feature (phone use as part of the person's rhythm),
  disclosed on the Sources screen before the person opens the setting. Ebbflow also reads screen on and
  off, unlocks and theme changes from the same log. Sound mode and Do Not Disturb need no permission;
  they are listed on the Sources screen and can be stopped there.
- **Rhythm feed permissions** (`com.bos.sphere`, `com.runout.app`, `com.asoc.bocal` and `.beta`
  `…permission.READ_RHYTHM_FEED`): custom permissions defined by the developer's own apps, requested
  in-app one app at a time from the Sources screen. Hourly usage totals only; read on the device.
- **`xyz.mdhv.ebbflow.permission.READ_NORMAL`:** defined by Ebbflow for the developer's own apps on the same
  phone. Ebbflow answers only apps the person switched on under Sharing, with their normal and links, never
  readings. Nothing leaves the device.
- **Notifications:** only reminders the person sets, and the recording notice.
- **Foreground service (connected device):** used only while recording from the EEG headset.
- **Privacy policy URL:** must point to `docs/PRIVACY.md`'s text hosted on a public page, matching the
  in-app page.
- **Target audience:** adults. **Not a medical device;** no diagnostic claims in the listing.

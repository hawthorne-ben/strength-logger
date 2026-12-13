# Strength Logger

Plan workouts on an Android phone and log them from a Pebble Round 2. Press once to start a set and once to finish it,
and the app records how long you lifted, how long you rested, and what to beat next time.

![The watch: ready, editing, lifting, confirming reps, resting, and past the rest target](docs/watch.png)

![The phone: home, a set under way, resting, past the rest target, and a finished workout](docs/phone.png)

*Pictures use made-up data.*

- `watch/`: the Pebble app, in C, for the `gabbro` platform (260 x 260, round)
- `android/`: the phone app, in Kotlin and Compose. It stores everything, on the phone only.

It is a personal project: there is no app store build, weights are in pounds, and workouts are not backed up.

## On the watch

Select does whatever its icon shows: start the set, finish it, then confirm the reps.

| Screen | Select | Up and Down | Back |
| --- | --- | --- | --- |
| Before a set, or resting | Start the set | Up opens the editor | Leave the app |
| Editing | Save the weight, then the reps | Change by 5 lb or 1 rep | One step back, without saving |
| Lifting | Finish the set | | Cancel the start |
| Confirming | Log the set | Correct the reps | Resume the set |

- Finishing a set starts the rest at once, so time spent confirming doesn't count.
- The rest counts down to a suggested target, then turns red and counts on until the next set starts.
- An edited weight or rep goal carries over to later sets that had the same number. A missed rep doesn't.
- Up to five finished sets are kept on the watch while the phone is out of range, and sent when it is back.
  A push from the phone carries four sets, so that is how far you can get without it.

## Build and install

The watch app needs the Pebble SDK (4.44), and the phone app needs JDK 21 and the Android SDK (36).

    cd watch && pebble build
    pebble install --phone <phone IP>      # needs the developer connection on in the Pebble app

    cd android && JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew installRelease

Install both together, since their messages have to match. The release build is signed with the local debug key, so an
update has to come from the same computer.

## Test

    cd android && ./gradlew testDebugUnitTest      # screen pictures go to app/build/screens

    cd watch && pebble install --emulator gabbro
    ~/.local/share/uv/tools/pebble-tool/bin/python test/emulator_test.py /tmp

## How the two talk

Keys are in `watch/package.json` and mirrored in `WatchProtocol.kt`.

| Message | Direction | Meaning |
| --- | --- | --- |
| `STATE_PUSH` | to watch | The active set and up to three more, when the active set was started (`STARTED_TS`, or 0), when the last set was finished and the rest target after it (`REST_START`, `REST_TARGET`), and a rising `STATE_SEQ`. Older pushes are ignored. |
| `SET_DONE` | to phone | A set was finished, with its times and `REPS_DONE`. Saved on the watch and resent until acknowledged. Also carries `WEIGHT` and `REPS` if the plan was changed and that was never confirmed. |
| `ACK` | to watch | The set is stored, so the watch can forget it. |
| `HELLO` | to phone | The watchapp opened or reconnected and wants the current state. |
| `SET_UPDATE` | to phone | Changes to the active set: `STARTED_TS` if it was started (0 takes that back), `WEIGHT` and `REPS` if the plan was edited. Resent until confirmed. |
| `UPDATE_ACK` | to watch | Repeats the values it confirms, so the watch knows if something has changed since. |

- Sets can be started and finished on either side. Rest is simply the time from finishing one set to starting the next, so it isn't stored.
- A set being confirmed is still logged if the phone moves on to another one.
- Times are 32-bit, because AppMessage has no 64-bit integers.

`COOLDOWN_MS` in `watch/src/c/main.c` is how long Select is ignored after starting or logging a set, so a bump can't do both.

## The phone app

The feature set follows what Strong and Hevy have in common:

- Sets are edited in place, next to what you did last time. Tap "Last time" to copy it. Tap a set's number to mark it as a warm-up or remove it.
- A new weight or rep count carries down to the following sets that had the same number.
- Warm-ups are left out of volume and records.
- One-rep maxes are Epley estimates, with reps capped at 12.
- A record means beating every earlier workout, so the first time doing an exercise never counts.

The rest target after a set is `60 + 2.5 * sqrt(weight * reps)` seconds, rounded to 15 and kept between 1:00 and 4:00
(`data/Phase.kt`). Warm-ups get half, and bodyweight reps count as 100 lb. It is a rule of thumb: the timer runs past it
and the rest actually taken is what gets logged. After 30 minutes it no longer counts as a rest.

Three stats are worked out in `data/Insights.kt`:

- **What to beat:** the nearest set that would count as a record, at the planned weight if up to two more reps would do it, and otherwise at a higher weight.
- **Rep maxes:** the one-rep max turned back into weights for 3, 5, 8 and 10 reps, rounded to 5 lb (2.5 lb under 50).
- **Rest between sets:** compares reps lost between back-to-back sets at the same weight after shorter and longer rests. It needs 16 such pairs, 8 on each side, and only claims a difference of at least half a rep and twice the standard error.

The look is a training logbook, set up in `ui/Theme.kt`:

- Black and white, with red only for a rest that has run past its target. Grey is planned or secondary, black is done or primary, and inverted means live (the rest timer) or a record.
- Thin rules and space instead of cards. Text instead of icons, apart from back, close and menus.
- STIX Two for names and the figure a screen is about, Geist for everything else. Both are under the [SIL Open Font License](docs/OFL.txt), and `res/font` holds Latin-only cuts.
- It follows the phone's light or dark setting.

The watch uses the same palette and set squares with Pebble's own fonts, round layout and bouncing transitions.

`ScreenTest` saves a picture of each screen in both to `app/build/screens`.

Database changes need a migration in `AppDatabase.kt` and a test in `MigrationTest.kt`.

## Not built yet

Strava upload, Google Drive backup, supersets, and a plate calculator.

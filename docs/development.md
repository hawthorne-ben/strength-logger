# Development

| Where | What |
| --- | --- |
| `watch/src/c` | The Pebble app: `main.c` draws and handles buttons, `workout.c` keeps the state, `comm.c` talks to the phone, `layout.h` has the sizes for each screen |
| `watch/test` | Its tests, on the computer or the emulator |
| `android/.../data` | The database and every rule, explained in [numbers.md](numbers.md) |
| `android/.../sync` | Strava, Google Drive and Health Connect |
| `android/.../ui` | The pages, explained in [design.md](design.md) |
| `shared` | Sums that both apps compile from the same file |

How to build is in [setup.md](setup.md).

## Tests

    cd android && ./gradlew testDebugUnitTest      # screen pictures go to app/build/screens

    cd watch && python3 test/watch_test.py         # all of it takes ten seconds. Name sections to run only those

    cd watch && pebble install --emulator emery    # on the real firmware: a minute, or longer with sections
    ~/.local/share/uv/tools/pebble-tool/bin/python test/watch_test.py --emulator emery /tmp

The first compiles the app for the computer, with `test/host/pebble.c` in place of the firmware and a clock that skips the waiting.
It can also take the phone away, kill the app halfway through saving, and press buttons at random. It runs for every platform at once, and `--on emery` before the sections runs only that one. What each screen should say is in
`test/screens.txt`, which `--update` writes again. Lines that start with `bw` are for black and white, where they differ. It knows nothing of fonts, layout or how much memory a watch has, which is what the emulator is for.

`LongTermTest` trains hundreds of made-up lifters, whose real progress is known, for half a year each, and checks how often the app is right about them.
It also runs half a year through the database, over both clock changes and a restored backup.

`SyncTest` runs the Strava and Drive code against a stand-in server, so it needs no keys.

`ScreenTest` saves a picture of each screen in both to `app/build/screens`.

## The database

Database changes need a migration in `AppDatabase.kt` and a test in `MigrationTest.kt`.

## How the two talk

Keys are in `watch/package.json` and mirrored in `WatchProtocol.kt`.

| Message | Direction | Meaning |
| --- | --- | --- |
| `STATE_PUSH` | to watch | The active set and up to three more, each with what to guess its reps left from (`BEST`), when the workout was started and how long the warm-up usually takes (`WORKOUT_START`, `USUAL_WARMUP`), when the active set was started (`STARTED_TS`, or 0), when the last set was finished and the rest target after it (`REST_START`, `REST_TARGET`), and a rising `STATE_SEQ`. Older pushes are ignored. |
| `SET_DONE` | to phone | A set was finished, with its times, `REPS_DONE`, and `REPS_LEFT` if that was answered. Saved on the watch and resent until acknowledged. Also carries `WEIGHT` and `REPS` if the plan was changed and that was never confirmed. |
| `ACK` | to watch | The set is stored, so the watch can forget it. |
| `HELLO` | to phone | The watchapp opened or reconnected and wants the current state. |
| `SET_UPDATE` | to phone | Changes to the active set: `STARTED_TS` if it was started (0 takes that back), `WEIGHT` and `REPS` if the plan was edited. Resent until confirmed. |
| `FINISH` | to phone | The workout was finished on the watch: `WORKOUT_START` says which, `COMPLETED_TS` when. Resent until a push shows it is over, or has sets to do again. |
| `UPDATE_ACK` | to watch | Repeats the values it confirms, so the watch knows if something has changed since. |

- Sets can be started and finished on either side. Rest is simply the time from finishing one set to starting the next, so it isn't stored.
- A set being confirmed is still logged if the phone moves on to another one.
- `CLIMB` marks a set as a boulder (1), a rope (2) or yoga (3). Its `REPS` are then the place of the grade in the lists in `data/Climbing.kt`, and `REPS_LEFT` the place of the answer in `Climbing.answers`: three for each of how far, by how hard. `BEST` is one more than the place of your hardest hard send. For yoga, `REPS` are the planned minutes and `REPS_LEFT` is how hard it was.
- The next climb's id is the last one's plus one, so both sides come up with the same one while apart.
- Times are 32-bit, because AppMessage has no 64-bit integers.

`COOLDOWN_MS` in `watch/src/c/main.c` is how long Select is ignored after starting or logging a set, so a bump can't do both.

## Page parts

Every page is built from the same few parts (`ui/Page.kt`). A top bar keeps Back, the title and what finishes the page. Section names stick only in lists long enough to lose track of them. The footer is the live workout if there is one, then the page's main button, then the tabs, all floating over the end of the page. Motion only shows where something went, and Android's setting to remove animations turns it off.

The look is a training logbook in black and white, set up in `ui/Theme.kt` and described in the [design guide](design.md).
The fonts, STIX Two and Geist, are under the [SIL Open Font License](OFL.txt), and `res/font` holds Latin-only cuts. It follows the phone's light or dark setting.

## Not built yet

Supersets and a plate calculator.

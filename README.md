# Caliber

Plan workouts on an Android phone and log them from a Pebble watch. Press once to start a set and once to finish it,
and the app records how long you lifted, how long you rested, and what to beat next time.

The phone also says what to do today, weighing your lifting goals against rides, climbs, runs and hikes from Strava,
the strain of the last few days, and how you slept.

![The watch: warming up, ready, editing, lifting, confirming reps, reps left, past the rest target, after a climb, and cooling down](docs/watch.png)

![The phone: Today, a workout's page, a set under way, resting, past the rest target, and a finished workout](docs/phone.png)

![Looking back: Week, strain, sleep, Lifts, an exercise's progress, and a muscle's goal](docs/phone-week.png)

*Pictures use made-up data.*

## What it does

- **Logs from the wrist.** Start and finish sets, correct weight and reps, and say how many reps you had left. It works while the phone is out of range.
- **Suggests what to do today** and gives the reason, going by the muscles furthest from their goals, what is still tired, and what other sport is due.
- **Shows if it is working:** estimated one-rep maxes, records, when to add weight, and what has stopped progressing.
- **Counts everything together:** strain, hours and goals for lifting, riding, climbing, running, hiking and yoga.
- **Keeps your data yours.** Everything is on the phone. Strava, Google Drive and sleep from Health Connect are optional.

It is a personal project: there is no app store build, weights are in pounds, and you need your own Strava and Google keys
to use those two.

## Watches

| Platform | Watch | Screen |
| --- | --- | --- |
| `gabbro` | Pebble Round 2 | 260 x 260, round, color |
| `emery` | Pebble Time 2 | 200 x 228, color |
| `flint` | Pebble 2 Duo | 144 x 168, black and white |
| `basalt` | Pebble Time, Time Steel | 144 x 168, color |
| `diorite` | Pebble 2 | 144 x 168, black and white |

All but the Round 2 have only been tried on the emulator.

## Getting started

    cd watch && pebble build && pebble install --phone <phone IP>
    cd android && JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew installRelease

[Setup](docs/setup.md) has what you need for that, and for connecting Strava and Google Drive.

## Documentation

| | |
| --- | --- |
| [Setup](docs/setup.md) | Building, connecting Strava, Google Drive and sleep, and your own templates |
| [The watch](docs/watch.md) | What every button does, layout and motion |
| [How the numbers work](docs/numbers.md) | Suggestions, goals, progress, strain, sleep and the rest, with sources |
| [Design guide](docs/design.md) | What the app is for, what goes on each page, and how to add to it |
| [Development](docs/development.md) | Where things are, tests, and how the watch and phone talk |

## Privacy and license

Nothing leaves the phone unless you connect Strava or Google Drive. See [PRIVACY.md](PRIVACY.md).

[MIT](LICENSE). The fonts are under the [SIL Open Font License](docs/OFL.txt).

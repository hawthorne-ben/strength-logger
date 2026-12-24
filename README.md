# Caliber

Plan workouts on an Android phone and log them from a Pebble watch. Press once to start a set and once to finish it,
and the app records how long you lifted, how long you rested, and what to beat next time.

The phone also says what to do today, weighing your lifting goals against rides, climbs, runs and hikes from Strava,
the strain of the last few days, and how you slept.

![The watch: warming up, ready, editing, lifting, confirming reps, reps left, past the rest target, after a climb, and cooling down](docs/watch.png)

![The phone: Today, a workout's page, a set under way, resting, past the rest target, and a finished workout](docs/phone.png)

![Looking back: Week, strain, sleep, Lifts, an exercise's progress, and a muscle's goal](docs/phone-week.png)

*Pictures use made-up data.*

- `watch/`: the Pebble app, in C, for the watches below
- `android/`: the phone app, in Kotlin and Compose. It stores everything on the phone, and can copy it to your own Strava and Google Drive.

It is a personal project: there is no app store build, weights are in pounds, and you need your own Strava and Google keys
to use those two.

| Platform | Watch | Screen |
| --- | --- | --- |
| `gabbro` | Pebble Round 2 | 260 x 260, round, color |
| `emery` | Pebble Time 2 | 200 x 228, color |
| `flint` | Pebble 2 Duo | 144 x 168, black and white |
| `basalt` | Pebble Time, Time Steel | 144 x 168, color |
| `diorite` | Pebble 2 | 144 x 168, black and white |

All but the Round 2 have only been tried on the emulator.

## On the watch

Select does whatever its icon shows: start the set, finish it, confirm the reps, then say how many more you could have done.

| Screen | Select | Up and Down | Undo |
| --- | --- | --- | --- |
| Warming up, before a set, or resting | Start the set | Up opens the editor | |
| Editing | Save the weight, then the reps | Change the number | |
| Lifting | Hold to finish the set | | Hold Down to cancel the start |
| Confirming the reps | Save the reps | Correct them | Hold Down to resume the set |
| Reps left | Log the set | Answer: 0, 1, 2, 3 or 3+ | Hold Down to go back to the reps |
| After a climb | Go on to how hard it was | Answer: Sent, or how far you got: 90%, 75%, 50% or 25% | Hold Down to correct the grade |
| How hard it was | Log the climb | Answer: Easy, Moderate or Hard | Hold Down to go back to how far |
| After yoga | Log it | Answer: Easy, Moderate or Hard | Hold Down to carry on |
| Cooling down | Hold to finish the workout | | |

- The warm-up runs from starting the workout to starting the first set. The ring, or on a rectangular screen the bar on the left, fills up to your usual warm-up, and two buzzes say you've reached it.
- The cooldown runs from finishing the last set to finishing the workout. It is only a timer, as the summary comes once the workout is over. The watch adds how long the workout has been. Adding a set turns it into a rest.
- The time of day is at the bottom, unless something there needs to be known, like a set still to sync.
- During a set, Select and Down have to be held for a second, while a disc over the icon unwinds. Letting go early does nothing.
- Back does nothing during a workout, because a bent wrist presses it. Hold it to leave the app.
- Reps left starts from a guess, so often Select is enough. It shows "?" for an exercise with no history, and there Select skips it.
- Weights change by 5 lb from 100 up, 2.5 lb from 25, and 1 lb below that. A weight that ends in .5 always changes by 2.5.
- One short tap on the wrist means a new screen, and two longer buzzes mean the rest is up. Four mean the watch can't hold any more sets until the phone is back.
- Finishing a set starts the rest at once, so time spent confirming doesn't count.
- Finishing or discarding the workout on the phone closes the app, once the phone has every set.
- The rest counts down to a suggested target, then turns red and counts on until the next set starts. On black and white the top of the screen, with the rest in it, turns white instead.
- Edits change only the set you are on, as in a pyramid one set says nothing about the next.
- Up to five finished sets are kept on the watch while the phone is out of range, and sent when it is back.
  A push from the phone carries four sets, so that is how far you can get without it.
- Climbs show a grade where a set has weight and reps. After each one the watch goes on to another at the same grade, also without the phone, so a climbing workout is finished on the phone.

## Build and install

The watch app needs the Pebble SDK (4.44), and the phone app needs JDK 21 and the Android SDK (36).

    cd watch && pebble build
    pebble install --phone <phone IP>      # needs the developer connection on in the Pebble app

    cd android && JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew installRelease

Install both together, since their messages have to match. The release build is signed with the local debug key, so an
update has to come from the same computer.

## Connecting Strava, Google Drive and sleep

All are optional. Set up the ones you want, then connect them under "Connections", at the bottom of Week.

**Sleep** comes from Health Connect and needs no setup here: turn on syncing with Health Connect in the Pebble app.

**Strava** needs a client ID and secret, and Strava only gives those to subscribers.

1. Create an app at [strava.com/settings/api](https://www.strava.com/settings/api), with `localhost` as the Authorization Callback Domain.
2. Put its keys in `android/local.properties`, which git ignores, and build again:

       strava.clientId=12345
       strava.clientSecret=...

The secret ends up inside the APK, so don't share a build that has one.

**Google Drive** needs no keys in the code. Google recognises the app by its package name and signature.

1. In the [Google Cloud console](https://console.cloud.google.com), create a project and enable the Google Drive API.
2. Set up the consent screen as External, with the scope `.../auth/drive.file`, and publish it. Left in testing, Google signs you out every 7 days.
3. Create an OAuth client of type Android, with package name `com.strengthlogger.app` and the SHA-1 from
   `keytool -list -v -keystore ~/.android/debug.keystore -storepass android`.

The console also wants links before it lets you publish. This repository works as the home page, [PRIVACY.md](PRIVACY.md)
as the privacy policy, and `github.com` as the authorised domain. Leave the logo out, since adding one means a review.

What they do:

- A workout goes to Strava about two minutes after it is finished, so sets still on the watch can arrive first. Only workouts finished after connecting are sent. Older ones have "Send to Strava" in their menu.
- On Strava they are visible to followers only and muted, so they stay out of feeds. That needs the permission to read activities too. If your own default audience is Only You, they stay that way, as apps can't widen it. Later edits in the app are not sent.
- Your other activities of the last 90 days show up on Week, and today's on Today, when you open the app (at most every 15 minutes), when you pull that page or Today down, and once a day. What this app sent itself is left out.
  Strava lets apps keep its data for [seven days](https://www.strava.com/legal/api_policy), so they are read again each time, go after a week without a connection, and are not in the Drive backup.
- A workout with only climbs goes to Strava as rock climbing, with the grades in the description, and one with only yoga as yoga. One that has lifts too goes as weight training.
- Strava only takes exercises it has a name for, listed in `sync/StravaWorkout.kt`. Your own exercises go in the description.
- Your goals, what you typed in, how you slept and what you said is a commute are your own, so those are in the backup.
- The backup is one SQLite file, `Strength Logger/strength.db`, updated after changes. You can open it with DuckDB or Python.
- Connecting on a new phone offers to restore that file. Restoring only adds what is missing.
- Without a network, both wait and try again.

## Building in your templates

Put them in `android/templates/templates.txt`, which git ignores, and they are on the phone after the next install:

    # Push day
    Bench Press: 45 x 10, 3 sets of 135 x 8, 140 x 6
    Push-Up: 2 sets of 15
    Sled Drag [Quads]: 90 x 20
    Bouldering: V2, 2 sets of V4
    Yoga: 30 min

- Use the names in `data/ExerciseLibrary.kt`. Any other name becomes an exercise of your own, filed under the muscle in brackets.
- Changes made on the phone win. A template is only updated from the file if you haven't edited it, and a deleted one stays deleted until its part of the file changes.
- "Share" under "Connections" gives you the phone's templates in the same format. They are also part of the Google Drive backup.
- `./gradlew testDebugUnitTest` checks the file. If the app can't read it, it says which line is wrong and loads none of it.

## Test

    cd android && ./gradlew testDebugUnitTest      # screen pictures go to app/build/screens

    cd watch && python3 test/watch_test.py         # all of it takes ten seconds. Name sections to run only those

    cd watch && pebble install --emulator emery    # on the real firmware: a minute, or longer with sections
    ~/.local/share/uv/tools/pebble-tool/bin/python test/watch_test.py --emulator emery /tmp

The first compiles the app for the computer, with `test/host/pebble.c` in place of the firmware and a clock that skips the waiting.
It can also take the phone away, kill the app halfway through saving, and press buttons at random. It runs for every platform at once, and `--on emery` before the sections runs only that one. What each screen should say is in
`test/screens.txt`, which `--update` writes again. Lines that start with `bw` are for black and white, where they differ. It knows nothing of fonts, layout or how much memory a watch has, which is what the emulator is for.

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

### Layout on the watch

`watch/src/c/layout.h` has the positions, sizes and fonts for three screens: round, 200 x 228 and 144 x 168. `main.c` draws all of them.
On a rectangular screen text starts at the left and the icons are in a column by the buttons. Weight and reps take a line each, and a long name takes two.
Text that doesn't fit gets the next smaller font in its list.

### Motion on the watch

It follows Pebble's own apps: things gather themselves, go fast, land a little too far and settle. Each effect is over in well under a second and follows a press or a change, so nothing moves in between (`Fx` in `watch/src/c/main.c`).

- Lines of text arrive one after the other, and the icons grow out of a dot.
- Starting a set spreads white from the Select button, and a rest that is up spreads red from the middle.
- The ring fills up to where it is when a rest starts, and goes round once after the last set. The bar does the same from the bottom up.
- On black and white, the white of a rest that is up comes down from the top.
- A set you finished gets its square on the next screen.
- A number comes from where Up or Down points, and knocks against its limit.

## The phone app

The feature set follows what Strong and Hevy have in common:

- Sets are edited in place, next to what you did last time. Tap "Last time" to copy it. Tap a set's number to do it next or remove it.
- A new weight or rep count changes only that set.
- When a machine is taken, "Do next" in the menu of a set or an exercise moves it ahead of what is left, on the watch too. What was skipped comes after it. The order says nothing about the template, which keeps its own.
- There are no warm-up sets. A light one is a set with 3+ left, which doesn't count as hard.
- Reps are what each muscle does. Two dumbbells count together, for the reps of one arm, also when you alternate. What you do one side at a time is logged as the weight and reps of one side, shown as "40 lb x 12/side", and the volume and rest target count both. That is already on for exercises like lunges and one-arm rows, and can be changed behind the muscles on an exercise's page.
- "Left" is how many more reps there could have been, or empty if you didn't say. Type over it like the other numbers: anything above 3 becomes 3+.
- One-rep maxes are Epley estimates, with reps capped at 12. On an exercise's page they count the reps left too, so 165 x 8 with 2 left is judged as 10 reps. "3+" counts as 3.
- A record means beating every earlier workout, so the first time doing an exercise never counts. Only reps actually done count. Past 12 reps, where an estimated max stops meaning much, it takes more reps than ever with at least that weight.

The app has three tabs, one for each thing you open it for:

- **Today:** the workout to do next, and why. Its name opens what is in it and what is different this time, with Start, and Edit one page further (`ui/WorkoutPage.kt`). What to do next is the template that does the most for the muscles furthest from their goals. Variations that train the same muscles take turns, and those that are mostly for muscles trained today or yesterday come last (`data/Next.kt`). Other sports with a goal are weighed against it (see below). Two alternatives are below it: another sport if one is due, and templates, mostly by how long ago you did them. The rest are a tap away, with what starts without one: a new template, an empty workout or yoga. Above it are last night's sleep and the strain so far. What you already did today is there too, also from Strava, but not commutes. During a workout, the app opens to that instead.
- **Week:** whether you are doing enough. The arrows at the top choose the week. Tapping its days goes down to what you did on them. Lifting there is the hard sets of every muscle with a goal, each counted up to its goal. How much you did of each sport and what each muscle got, next to your goals. The line of a muscle is full at its goal, and they go from the emptiest to the fullest. Between the two are strain and sleep, and twelve weeks in bars with the totals of the one you tapped, with Consistency below them, and then that week's workouts, with the rides, hikes and runs from Strava between them and a searchable list of everything but commutes behind it. What Strava has is in there for the last 90 days.
- **Lifts:** whether it is working. Every exercise you have done with its trend, where those ready for more weight or without progress come first.

**Consistency** (`data/Consistency.kt`) is whether you keep to your goals over 4 or 12 weeks of seven days up to today, which a single week can't tell.
Every week has a cell that fills up as far as the goal was reached.

- The figure is the average share of the goal, so 9.5 of 10 hard sets or 3.8 of 4 hours is 95% and not a week missed. More than the goal counts as all of it, so that a big week doesn't make up for one without.
- The muscles furthest from their goal come first. For other sports, the most days between don't count here.
- Earlier weeks are held against the goals of now.
- A week counts once all of it is after your first workout, or for rides, runs and hikes after the first activity there is. Until all of them do, it says from when.
- The time a week is next to that of the 4 weeks before, if those are known. Strava only goes back 90 days here, so there is nothing to compare 12 weeks with.

**Suggest a workout**, on Today, puts one together from single exercises for the muscles furthest from their goals in the last 7 days (`data/Suggest.kt`).
It opens as a new template to change. "Start" does it once without saving it, and "Save" keeps it.

- It takes the exercise whose hard sets do the most for what is missing, then the next, up to about 20 sets or 7 exercises. There is only one of those that could stand in for each other.
- Exercises you have done come first, then those in your templates, then the rest. The other half of the body only gets in if it is short of more.
- Muscles trained today or yesterday, or tired by a ride, are left out.
- An exercise gets the sets of last time, with more weight if you are ready for it. One you only planned gets the sets of its template, and a new one four sets without weight.

### Other sports

Goals for riding, climbing, running, hiking and yoga are behind "Show more" and "All muscles and goals" on Week: so much in 7 days, and at most so many days between.

- Lifting leads on Today, with another sport next to it. The sport comes first once its days are up, or when everything you lift is still tired (`data/Plan.kt`). A ride whose days are up but that your legs are too tired for lets a workout for the rest of you go first.
- A sport you have never done counts its days from your first workout. Rides, runs and hikes only do once there is something from Strava, as they may just be missing.
- From the day before climbing is due, workouts that would leave your lats or forearms tired come after the others.
- A ride over 800 kJ or 1,500 ft leaves the legs tired for that day, and one over 1,400 kJ or 3,000 ft for the next day too. Long and flat doesn't count. Runs of 45 minutes and hikes of 1,500 ft or two hours do (`data/Sports.kt`). They never count as hard sets.
- A ride under 10 miles, 45 minutes, 1,000 ft and 400 kJ is a commute, unless you or Strava say otherwise. Commutes count for your hours, but not as a ride you are due, and they don't tire the legs.
- Something you typed in gives way to a recording of the same thing: about as long at the same time, or just as long that day. A ride that went somewhere never replaces an indoor one.
- Strain is one number for everything you did, where 100 is about the most for a day (`data/Load.kt`). A hard set counts by how much muscle it works and how many muscles share it: 1.4 for a tibialis raise, 2 for a triceps pushdown, 3.1 for a bench press, 7 for a leg press and 8.3 for a deadlift. With 0 or 1 reps left it is 10% more and with 3 left 10% less. A set with more than 3 left counts up to half, by its weight next to the heaviest of that exercise that day. A hard boulder is 5 and a hard top rope 10. These are estimates. Everywhere but under the bars on Week it is per day, days off included, on a bar that always ends at 120 with a mark at what is usual: the average day of the four weeks before the last three. The last three days are compared to the four weeks before, once there are two weeks of workouts. It is a lot from 30% above that, after a day of 120, or two in a row of 80. Then Today offers an easy ride or a rest day, and says so in numbers. Otherwise nothing is said about it. Today shows the strain so far, also of the workout under way. Its page starts with the number you tapped, like that of sleep: the day from Today, the seven days from Week, and the three from a warning. Below are the last seven days, where tapping one shows what it came from, the averages next to each other, and the 7-day average of the last twelve weeks.
- With an FTP set, a ride's strain comes from its weighted average watts, and after a hard one the next is an easy one. Without watts or an FTP both go by how big the ride was: its measured work, or else its time and climbing.
- After more than 10 days without squats or without hinges, a workout that has them counts for 25% more (`data/Next.kt`), as a long break is what makes the legs sore.
- What nothing recorded, like an indoor ride, can be typed in, and sent to Strava the same quiet way as workouts. If something recorded it after all, it isn't counted twice.

Every page is built from the same few parts (`ui/Page.kt`). A top bar keeps Back, the title and what finishes the page. Section names stick
only in lists long enough to lose track of them. The footer is the live workout if there is one, then the page's main button, then the tabs, all floating over the end of the page.
In a workout, tapping a weight or reps selects it to type over, with a plus and a minus next to it that go by the same steps as the watch. Reps left is a list to pick from.
Motion only shows where something went, and Android's setting to remove animations turns it off.

Week charts strain, hard sets, time or volume in twelve bars of 7 days
each, counted back from today, and under it what each muscle got of that, or each sport for strain. Tapping a bar only reads it there, and "Show" turns the page to that week. Time and volume are divided over the muscles an exercise works
in the same proportions as its sets, so they add up to the whole. Time there is lifting and the rest after it. Body weight adds nothing to the volume.

**Hard sets** (`data/HardSets.kt`) are the ones with up to 3 reps left. Where that wasn't answered, every set counts except
ramp-up sets: those before the best set of that exercise, with less than 70% of its estimated max. Lighter sets after it count,
as you are tired by then. A finished workout shows the sets that don't count in grey.

A set counts as 1, 1/2 or 1/4 for each muscle the exercise works, as listed by kind of movement in `data/ExerciseLibrary.kt`, with the
studies behind it. Most exercises were never measured, so these are estimates. To change them, tap the muscles on an exercise's page. Your own
exercises take after the built-in one you say they are most like. Each muscle can have a goal for 7 days: maintain (4 hard sets), size (10), strength (6, of which 4
heavy) or both (10, of which 4 heavy). A heavy set is 6 reps or fewer with at least 80% of that day's estimated max. A muscle
that misses its goal in the last 7 days and in the 7 before turns ochre.

**Yoga** (`data/Yoga.kt`) is started from Today and timed, and then was easy, moderate or hard. An hour is 12, 24 or 36 of strain. It does nothing for
muscle goals and tires no muscles, so it is also what Today offers when you should take it easy. One done elsewhere can be typed in like a ride.

**Sleep** (`data/Sleep.kt`) is read from Health Connect whenever the app opens, up to 30 days back. Usual is 7h 30m until there are 14 nights in 30 days, and
then their median, between 7h 30m and 8h. Last night is compared with that.

Debt says how much recent short nights still matter. Under 7h 30m adds to it, over 8h pays it back, and anything between is enough. That range isn't
learned, because how much you usually sleep doesn't say how much you need. Naps are
counted in, and an eighth of what is left fades every day, so that nothing drops out at once after a week. That pace is from a model that fits
performance after short nights in several labs ([Ramakrishnan et al. 2016](https://pmc.ncbi.nlm.nih.gov/articles/PMC4678351/)), but how much debt is too much is a guess. A night that wasn't recorded counts as enough.

| | Last night | or debt | Today |
| --- | --- | --- | --- |
| Mild | 60 minutes under usual | 2 hours | Heavier workouts count for a little less |
| Short | 90 minutes under | 3 hours | Less again, rides are easy, and other sports wait until they are due |
| Severe | 150 minutes under | 5 hours | Only something easy: a ride, yoga or rest |

The sleep page starts with the number you tapped: last night from Today, and the average or the debt from Week, as they were then if it was an earlier week. Below are the last 7 nights and their averages: sleep, and going to bed and waking up with their standard deviation. That takes 5 nights. Dashed lines behind the nights are the average times, and tapping a night shows its own. Four weeks show each week's average and how it differs from the week before, and the averages of all of it from 10 nights on. It is 28 nights rather than 30 so that every day of the week counts the same. Tapping an average, or the debt, unfolds a chart of the four weeks. A line under it says so if the last 7 nights differ from the 21 before by 20 minutes or more and by more than chance, or if debt changed by an hour or more in a week. It is ochre for more debt, or for less sleep when that isn't enough. Over 30 minutes it says to aim for that,
and over an hour it is ochre. Those limits are from a study of bedtimes and heart disease in older adults ([Huang et al. 2020](https://pubmed.ncbi.nlm.nih.gov/32138974/)). Using them for waking up too is a guess.

Bedtime tonight is counted back from when you usually wake up, so that there is time for 7h 30m to 8h of sleep and for being awake as long as usual. With debt it is
up to 30 minutes earlier. After a day with 80 of strain or more it is only the early end, which is a guess: how long people sleep doesn't clearly follow how hard they trained that day
([Knufinke et al. 2018](https://pubmed.ncbi.nlm.nih.gov/28754605/), [Atoui et al. 2021](https://doi.org/10.1016/j.smrv.2021.101426)), so strain isn't turned into minutes. It goes by the last 14 days rather than 7, so that a late weekend hardly moves it, and shows once there are 7 nights in them.

A nap counts the same day. A watch lying still can look like one, so tapping a night also shows when its naps were, and any of them can be left out. Any workout can still be started. Week has the average and the debt, with the nights behind them, and a finished workout says so if it came after short sleep.

**Climbs** (`data/Climbing.kt`) have a grade, how far you got before the first fall or hang, and how hard it was. The last one sets the credit, as it is getting close to failure that
counts: 1 hard set for hard, half for moderate and none for easy, whether you sent it or not. How far only matters if it was too short for a set. A quarter of a rope takes as long as a whole
boulder, so it counts in full, and a quarter of a boulder counts half. Half for moderate is a rule of thumb. Lead counts like top rope, but is a little more strain, and on a rope that goes by how far you got.
A boulder within a grade of your best send of the last 90 days is also heavy, unless it was easy. Ropes never are, as minutes of climbing build endurance.
How hard it was starts from a guess by how far the grade is under your hardest hard send (`shared/guess_effort.c`). Climbing works the forearms, and half as much the lats, upper back, biceps and core (a quarter for the core on top rope). It stays out of everything about
lifting: volume, estimated maxes, records, progress and what is usual for you. An exercise page shows your sends by grade and the highest of each day.

**Body weight** counts in full in pull-ups, chin-ups and dips, 65% in push-ups and 60% in inverted rows, and an assisted pull-up
takes its weight off. That gives them an estimated max. Records compare at the body weight of the day, so gaining weight isn't one.
Enter it under Week, where it turns ochre after 30 days. Until then those exercises go by reps.

After a workout you can mark it as **fatigued** or **limited**. Those are left out of what is usual for you, and of what counts as no progress.

**Progress** (`data/Progress.kt`) goes by the top set of an exercise: the one with the highest estimated max, counting the reps left and
without the cap at 12 reps. The other sets of a pyramid only lead up to it. A set with 3+ left is passed over if another was as heavy and rated closer to failure. The app never changes a number by itself:

- **Ready for more:** the top set reached the planned weight and reps with 2 or more left, or with 1 left in two workouts running. The next step is about 2.5%, in steps of 5 lb (2.5 lb under 50), or twice that for a pair of dumbbells. If you said in the menu of the exercise's page that it doesn't go heavier, it is one more rep instead, with similar exercises below it. "Use it" changes that set, in the workout or on the template's page.
- **The next set:** lighter, if the last set had nothing left and a heavier one is planned. Heavier, if the last set left at least 2 more than last time at the same weight and reps.
- **No progress:** the top set gained 1% or less in the last eight weeks, going by at least five workouts over five weeks. Anything shorter mostly picks up good and bad days. Only workouts where you said how many reps were left count. If that is usually 2 or more, it says to push harder, and otherwise it offers three similar exercises you haven't done in six weeks, one of them a lesser-known one with a line on how to do it. Those also come first when you swap an exercise.
- **Stronger than usual:** a finished workout compared with the six weeks before it, where a workout counts half as much for every two weeks it is older. An exercise needs three earlier workouts, and the total needs two such exercises. A difference of 1% is called the same.
- **Rest between sets:** the middle one of your rests for an exercise over the last 30 days, and over the 60 days before that.

Warm-ups and cooldowns aren't stored, as they follow from the times of the workout and its sets. The usual warm-up is the middle one
of the last ten workouts, leaving out any under a minute, and needs three of them. A cooldown counts for 30 minutes at most, and
so does the length of a workout that was left running.

The rest target after a set is `60 + 2.5 * sqrt(weight * reps)` seconds, rounded to 15 and kept between 1:00 and 4:00
(`data/Phase.kt`). Sets at 85% or more of your estimated max get at least 3:00, so the heavy end of a pyramid isn't rushed.
Bodyweight reps count as 100 lb. It is a rule of thumb: the timer runs past it
and the rest actually taken is what gets logged. After 30 minutes it no longer counts as a rest.

Two more stats are worked out in `data/Insights.kt`:

- **What to beat:** the nearest set that would count as a record, at the planned weight if up to two more reps would do it, and otherwise at a higher weight.
- **Rep maxes:** the one-rep max turned back into weights for 3, 5, 8 and 10 reps, rounded to 5 lb (2.5 lb under 50).

The watch's guess at the reps left turns that estimate around: the reps it says are possible at the set's weight, less the
reps done. It goes by the last set of the exercise you rated today, since that one knows how tired you are, or else by your
best ever. At the same weight it takes 1.5 reps off that set, and at a lighter one it adds only a quarter of the reps the estimate promises. Both numbers were fitted to 63 sets of one person. It rounds down, so accepting guesses can't push the estimate up. Bodyweight sets go by the most reps instead,
and weighted sets of more than 12 reps get no guess. The phone sends what to judge each set against (`BEST`) and the watch
does the sum, as the weight and reps may change there. On the phone, the list for the reps left opens with the same guess under your finger.
Both compile that sum from one file, `shared/guess_reps_left.c`, which is C and Java at once, and so is `shared/guess_effort.c` for climbs.

The look is a training logbook, set up in `ui/Theme.kt`:

- Black and white, with red only for a rest that has run past its target, and ochre for what has needed attention for a while. Grey is planned or secondary, black is done or primary, and inverted means live (the rest timer) or a record.
- Thin rules and space instead of cards. Text instead of icons, apart from back, close and menus.
- STIX Two for names and the figure a screen is about, Geist for everything else. Both are under the [SIL Open Font License](docs/OFL.txt), and `res/font` holds Latin-only cuts.
- It follows the phone's light or dark setting.

The watch uses the same palette and set squares with Pebble's own fonts, round layout and bouncing transitions.

`LongTermTest` trains hundreds of made-up lifters, whose real progress is known, for half a year each, and checks how often the app is right about them.
It also runs half a year through the database, over both clock changes and a restored backup.

`SyncTest` runs the Strava and Drive code against a stand-in server, so it needs no keys.

`ScreenTest` saves a picture of each screen in both to `app/build/screens`.

Database changes need a migration in `AppDatabase.kt` and a test in `MigrationTest.kt`.

## Not built yet

Supersets and a plate calculator.

## Privacy and license

Nothing leaves the phone unless you connect Strava or Google Drive. See [PRIVACY.md](PRIVACY.md).

[MIT](LICENSE). The fonts are under the [SIL Open Font License](docs/OFL.txt).

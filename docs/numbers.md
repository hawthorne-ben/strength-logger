# How the numbers work

Every rule behind what the phone suggests and shows, and the file it is in. Files are in `android/app/src/main/java/com/strengthlogger/app/`.
Where a number is a guess or a rule of thumb, it says so. What is on each page is in the [design guide](design.md).

- [Logging](#logging)
- [What to do next](#what-to-do-next)
- [Goals and hard sets](#goals-and-hard-sets)
- [Progress](#progress)
- [Rest, warm-up and cooldown](#rest-warm-up-and-cooldown)
- [Guessing the reps left](#guessing-the-reps-left)
- [Other sports](#other-sports)
- [Climbing](#climbing)
- [Yoga](#yoga)
- [Strain](#strain)
- [Sleep](#sleep)
- [Consistency](#consistency)

## Logging

- Sets are edited in place, next to what you did last time. Tap "Last time" to copy it. Tap a set's number to do it next or remove it.
- A new weight or rep count changes only that set.
- When a machine is taken, "Do next" in the menu of a set or an exercise moves it ahead of what is left, on the watch too. What was skipped comes after it. The order says nothing about the template, which keeps its own.
- There are no warm-up sets. A light one is a set with 3+ left, which doesn't count as hard.
- Reps are what each muscle does. Two dumbbells count together, for the reps of one arm, also when you alternate. What you do one side at a time is logged as the weight and reps of one side, shown as "40 lb x 12/side", and the volume and rest target count both. That is already on for exercises like lunges and one-arm rows, and can be changed behind the muscles on an exercise's page.
- "Left" is how many more reps there could have been, or empty if you didn't say. Type over it like the other numbers: anything above 3 becomes 3+.
- One-rep maxes are Epley estimates, with reps capped at 12. On an exercise's page they count the reps left too, so 165 x 8 with 2 left is judged as 10 reps. "3+" counts as 3.
- A record means beating every earlier workout, so the first time doing an exercise never counts. Only reps actually done count. Past 12 reps, where an estimated max stops meaning much, it takes more reps than ever with at least that weight.
- In a workout, tapping a weight or reps selects it to type over, with a plus and a minus next to it that go by the same steps as the watch. Reps left is a list to pick from.

**Body weight** counts in full in pull-ups, chin-ups and dips, 65% in push-ups and 60% in inverted rows, and an assisted pull-up
takes its weight off. That gives them an estimated max. Records compare at the body weight of the day, so gaining weight isn't one.
Enter it under Lifts, where it turns ochre and moves to the top after 30 days. Until then those exercises go by reps.

After a workout you can mark it as **fatigued** or **limited**. Those are left out of what is usual for you, and of what counts as no progress.

## What to do next

What Today suggests is the template that does the most for the muscles furthest from their goals. Variations that train the same muscles take turns, and those that are mostly for muscles trained today or yesterday come last (`data/Next.kt`). Other sports with a goal are weighed against it (see [other sports](#other-sports)). The two alternatives are another sport if one is due, and templates, mostly by how long ago you did them. What you already did today is there too, also from Strava, but not commutes. During a workout, the app opens to that instead.

**Suggest a workout**, on Today, puts one together from single exercises for the muscles furthest from their goals in the last 7 days (`data/Suggest.kt`).
It opens as a new template to change. "Start" does it once without saving it, and "Save" keeps it.

- It takes the exercise whose hard sets do the most for what is missing, then the next, up to about 20 sets or 7 exercises. There is only one of those that could stand in for each other.
- Exercises you have done come first, then those in your templates, then the rest. The other half of the body only gets in if it is short of more.
- Muscles trained today or yesterday, or tired by a ride, are left out.
- An exercise gets the sets of last time, with more weight if you are ready for it. One you only planned gets the sets of its template, and a new one four sets without weight.

## Goals and hard sets

Lifting on Week is the hard sets of every muscle with a goal, each counted up to its goal, so it can be fewer than all hard sets. The line of a muscle is full at its goal, and they go from the emptiest to the fullest. What Strava has is in there for the last 90 days.

**Hard sets** (`data/HardSets.kt`) are the ones with up to 3 reps left. Where that wasn't answered, every set counts except
ramp-up sets: those before the best set of that exercise, with less than 70% of its estimated max. Lighter sets after it count,
as you are tired by then. A finished workout shows the sets that don't count in grey.

A set counts as 1, 1/2 or 1/4 for each muscle the exercise works, as listed by kind of movement in `data/ExerciseLibrary.kt`, with the
studies behind it. Most exercises were never measured, so these are estimates. To change them, tap the muscles on an exercise's page. Your own
exercises take after the built-in one you say they are most like. Each muscle can have a goal for 7 days: maintain (4 hard sets), size (10), strength (6, of which 4
heavy) or both (10, of which 4 heavy). A heavy set is 6 reps or fewer with at least 80% of that day's estimated max. A muscle
that misses its goal in the last 7 days and in the 7 before turns ochre.

Week charts strain, hard sets, time or volume in twelve bars of 7 days
each, counted back from today, and under it what each muscle got of that, or each sport for strain and time. Tapping a bar only reads it there, and "Show" turns the page to that week. Volume is divided over the muscles an exercise works
in the same proportions as its sets, so it adds up to the whole. Time is that of everything, also what is from Strava. Body weight adds nothing to the volume.

## Progress

**Progress** (`data/Progress.kt`) goes by the top set of an exercise: the one with the highest estimated max, counting the reps left and
without the cap at 12 reps. The other sets of a pyramid only lead up to it. A set with 3+ left is passed over if another was as heavy and rated closer to failure. The app never changes a number by itself:

- **Ready for more:** the top set reached the planned weight and reps with 2 or more left, or with 1 left in two workouts running. The next step is about 2.5%, in steps of 5 lb (2.5 lb under 50), or twice that for a pair of dumbbells. If you said in the menu of the exercise's page that it doesn't go heavier, it is one more rep instead, with similar exercises below it. "Use it" changes that set, in the workout or on the template's page.
- **The next set:** lighter, if the last set had nothing left and a heavier one is planned. Heavier, if the last set left at least 2 more than last time at the same weight and reps.
- **No progress:** the top set gained 1% or less in the last eight weeks, going by at least five workouts over five weeks. Anything shorter mostly picks up good and bad days. Only workouts where you said how many reps were left count. If that is usually 2 or more, it says to push harder, and otherwise it offers three similar exercises you haven't done in six weeks, one of them a lesser-known one with a line on how to do it. Those also come first when you swap an exercise.
- **Stronger than usual:** a finished workout compared with the six weeks before it, where a workout counts half as much for every two weeks it is older. An exercise needs three earlier workouts, and the total needs two such exercises. A difference of 1% is called the same.
- **Rest between sets:** the middle one of your rests for an exercise over the last 30 days, and over the 60 days before that.

Two more stats are worked out in `data/Insights.kt`:

- **What to beat:** the nearest set that would count as a record, at the planned weight if up to two more reps would do it, and otherwise at a higher weight.
- **Rep maxes:** the one-rep max turned back into weights for 3, 5, 8 and 10 reps, rounded to 5 lb (2.5 lb under 50).

## Rest, warm-up and cooldown

The rest target after a set is `60 + 2.5 * sqrt(weight * reps)` seconds, rounded to 15 and kept between 1:00 and 4:00
(`data/Phase.kt`). Sets at 85% or more of your estimated max get at least 3:00, so the heavy end of a pyramid isn't rushed.
Bodyweight reps count as 100 lb. It is a rule of thumb: the timer runs past it
and the rest actually taken is what gets logged. After 30 minutes it no longer counts as a rest.

Warm-ups and cooldowns aren't stored, as they follow from the times of the workout and its sets. The usual warm-up is the middle one
of the last ten workouts, leaving out any under a minute, and needs three of them. A cooldown counts for 30 minutes at most, and
so does the length of a workout that was left running.

## Guessing the reps left

The watch's guess at the reps left turns that estimate around: the reps it says are possible at the set's weight, less the
reps done. It goes by the last set of the exercise you rated today, since that one knows how tired you are, or else by your
best ever. At the same weight it takes 1.5 reps off that set, and at a lighter one it adds only a quarter of the reps the estimate promises. Both numbers were fitted to 63 sets of one person. It rounds down, so accepting guesses can't push the estimate up. Bodyweight sets go by the most reps instead,
and weighted sets of more than 12 reps get no guess. The phone sends what to judge each set against (`BEST`) and the watch
does the sum, as the weight and reps may change there. On the phone, the list for the reps left opens with the same guess under your finger.
Both compile that sum from one file, `shared/guess_reps_left.c`, which is C and Java at once, and so is `shared/guess_effort.c` for climbs.

## Other sports

Goals for riding, climbing, running, hiking and yoga are behind "Show more" and "All muscles and goals" on Week: so much in 7 days, and at most so many days between.

- Lifting leads on Today, with another sport next to it. The sport comes first once its days are up, or when everything you lift is still tired (`data/Plan.kt`). A ride whose days are up but that your legs are too tired for lets a workout for the rest of you go first.
- A sport you have never done counts its days from your first workout. Rides, runs and hikes only do once there is something from Strava, as they may just be missing.
- From the day before climbing is due, workouts that would leave your lats or forearms tired come after the others.
- A ride over 800 kJ or 1,500 ft leaves the legs tired for that day, and one over 1,400 kJ or 3,000 ft for the next day too. Long and flat doesn't count. Runs of 45 minutes and hikes of 1,500 ft or two hours do (`data/Sports.kt`). They never count as hard sets.
- A ride under 10 miles, 45 minutes, 1,000 ft and 400 kJ is a commute, unless you or Strava say otherwise. Commutes count for your hours, but not as a ride you are due, and they don't tire the legs.
- Something you typed in gives way to a recording of the same thing: about as long at the same time, or just as long that day. A ride that went somewhere never replaces an indoor one.
- After more than 10 days without squats or without hinges, a workout that has them counts for 25% more (`data/Next.kt`), as a long break is what makes the legs sore.
- What nothing recorded, like an indoor ride, can be typed in, and sent to Strava the same quiet way as workouts. If something recorded it after all, it isn't counted twice.

## Climbing

**Climbs** (`data/Climbing.kt`) have a grade, how far you got before the first fall or hang, and how hard it was. The last one sets the credit, as it is getting close to failure that
counts: 1 hard set for hard, half for moderate and none for easy, whether you sent it or not. How far only matters if it was too short for a set. A quarter of a rope takes as long as a whole
boulder, so it counts in full, and a quarter of a boulder counts half. Half for moderate is a rule of thumb. Lead counts like top rope, but is a little more strain, and on a rope that goes by how far you got.
A boulder within a grade of your best send of the last 90 days is also heavy, unless it was easy. Ropes never are, as minutes of climbing build endurance.
How hard it was starts from a guess by how far the grade is under your hardest hard send (`shared/guess_effort.c`). Climbing works the forearms, and half as much the lats, upper back, biceps and core (a quarter for the core on top rope). It stays out of everything about
lifting: volume, estimated maxes, records, progress and what is usual for you. An exercise page shows your sends by grade and the highest of each day.

## Yoga

**Yoga** (`data/Yoga.kt`) is started from Today and timed, and then was easy, moderate or hard. An hour is 12, 24 or 36 of strain. It does nothing for
muscle goals and tires no muscles, so it is also what Today offers when you should take it easy. One done elsewhere can be typed in like a ride.

## Strain

Strain is one number for everything you did, where 100 is about the most for a day (`data/Load.kt`).

- A hard set counts by how much muscle it works and how many muscles share it: 1.4 for a tibialis raise, 2 for a triceps pushdown, 3.1 for a bench press, 7 for a leg press and 8.3 for a deadlift. With 0 or 1 reps left it is 10% more and with 3 left 10% less. A set with more than 3 left counts up to half, by its weight next to the heaviest of that exercise that day.
- A hard boulder is 5 and a hard top rope 10. These are estimates.
- Everywhere but under the bars on Week it is per day, days off included, on a bar that always ends at 120 with a mark at what is usual: the average day of the four weeks before the last three.
- The last three days are compared to the four weeks before, once there are two weeks of workouts. It is a lot from 30% above that, after a day of 120, or two in a row of 80.
- Then Today offers an easy ride or a rest day, and says so in numbers. Otherwise nothing is said about it.
- Today shows the strain so far, also of the workout under way.
- With an FTP set, a ride's strain comes from its weighted average watts, and after a hard one the next is an easy one. Without watts or an FTP both go by how big the ride was: its measured work, or else its time and climbing.

## Sleep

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

On its page:

- The sleep page starts with the number you tapped: last night from Today, and the average or the debt from Week, as they were then if it was an earlier week. Below are the last 7 nights and their averages: sleep, and going to bed and waking up with their standard deviation. That takes 5 nights.
- Over 30 minutes of deviation it says to aim for that, and over an hour it is ochre. Those limits are from a study of bedtimes and heart disease in older adults ([Huang et al. 2020](https://pubmed.ncbi.nlm.nih.gov/32138974/)). Using them for waking up too is a guess.
- Dashed lines behind the nights are the average times, and tapping a night shows its own.
- Four weeks show each week's average and how it differs from the week before, and the averages of all of it from 10 nights on. It is 28 nights rather than 30 so that every day of the week counts the same.
- Tapping an average, or the debt, unfolds a chart of the four weeks. A line under it says so if the last 7 nights differ from the 21 before by 20 minutes or more and by more than chance, or if debt changed by an hour or more in a week. It is ochre for more debt, or for less sleep when that isn't enough.

Bedtime tonight is counted back from when you usually wake up, so that there is time for 7h 30m to 8h of sleep and for being awake as long as usual. With debt it is
up to 30 minutes earlier. After a day with 80 of strain or more it is only the early end, which is a guess: how long people sleep doesn't clearly follow how hard they trained that day
([Knufinke et al. 2018](https://pubmed.ncbi.nlm.nih.gov/28754605/), [Atoui et al. 2021](https://doi.org/10.1016/j.smrv.2021.101426)), so strain isn't turned into minutes. It goes by the last 14 days rather than 7, so that a late weekend hardly moves it, and shows once there are 7 nights in them.

A nap counts the same day. A watch lying still can look like one, so tapping a night also shows when its naps were, and any of them can be left out. Any workout can still be started. Week has the average and the debt, with the nights behind them, and a finished workout says so if it came after short sleep.

## Consistency

**Consistency** (`data/Consistency.kt`) is whether you keep to your goals over 4 or 12 weeks of seven days up to today, which a single week can't tell.
Every week has a cell that fills up as far as the goal was reached.

- The figure is the average share of the goal, so 9.5 of 10 hard sets or 3.8 of 4 hours is 95% and not a week missed. More than the goal counts as all of it, so that a big week doesn't make up for one without.
- The muscles furthest from their goal come first. For other sports, the most days between don't count here.
- Earlier weeks are held against the goals of now.
- A week counts once all of it is after your first workout, or for rides, runs and hikes after the first activity there is. Until all of them do, it says from when.
- The time a week is next to that of the 4 weeks before, if those are known. Strava only goes back 90 days here, so there is nothing to compare 12 weeks with.

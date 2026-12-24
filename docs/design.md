# Design guide

What Caliber is for, what each page is for, and where new things go. How the numbers are worked out is in
[numbers.md](numbers.md). Read this before adding to or moving anything on a screen, and change it in the same commit
if the change is meant to break a rule in it.

## What the app is for

Caliber tells you what to train today, and shows whether it is working.

It does that for one person who lifts and also rides, climbs, hikes, runs or does yoga. Those compete for the same legs, days and sleep, so
they are weighed together. Four things follow:

1. **It suggests and you decide.** There is one suggestion with its reason, and any other workout can still be started. It never changes a planned number by itself.
2. **Logging stays out of the way.** During a workout the watch is enough. The phone can do the same, but isn't needed.
3. **Every number helps with a decision.** If nothing would be done differently because of it, it stays off the main pages.
4. **It says how sure it is.** An inference is worded as one ("might be tired"), and a comparison waits until there is enough to compare with.

It isn't a social app, a coach with a program, or a dashboard of everything that can be measured.

## Pages

There are three tabs, one for each question. A new feature belongs to the question it helps answer. If it answers none of them, it probably doesn't belong in the app.

| Tab | Question | Time it covers |
| --- | --- | --- |
| Today | What should I do now? | Today |
| Week | Am I doing enough? | 7 days, then 12 weeks at the end |
| Lifts | Is it working? | Since the first workout |

Sections are listed below in the order they are on the page. Those in *italics* only show when they apply.

### Today

1. Date, last night's sleep and the strain so far, in one line
2. *Backups have stopped*
3. *What you did today*
4. The suggestion: its name, why, what is in it, and Start
5. Up to two alternatives
6. Other ways to start: suggest a workout, all templates, log something

There is one suggestion and one solid button. No charts, averages or goals: if one of those should change the day, the reason under the suggestion says so.

### Week

1. The seven days
2. Goals by sport, then by muscle
3. Strain and sleep
4. What you did
5. Looking back: twelve weeks of totals, and Consistency
6. Connections

It goes from whether it was enough, to what it cost, to what it was made of, to how it compares. What picks a week is above everything it changes: the arrows at the top change the whole page, and a bar in the chart only what is below it.

### Lifts

1. Search
2. *Body weight, when a weigh-in is due*
3. Ready for more
4. No progress
5. The rest
6. Body weight, and all exercises

What you can act on comes first.

### During a workout

1. Name, time and sets so far
2. Exercises with their sets, each with its own advice
3. Add an exercise or a climb

The timer floats over the bottom, and is the only thing on the page that is inverted and moving. Nothing about other days shows here, except last time's numbers and what to beat.

### Detail pages

All of them go in the same order: the answer, what to do about it, how it has been going, what it is made of, and settings last.

| Page | Starts with | Then |
| --- | --- | --- |
| Exercise | Estimated one-rep max, or most reps | Next time, chart, history, rep maxes, rest, muscles |
| Finished workout | How strong you were, if that is known | Figures, records, next time, exercises, how you felt |
| Strain | The number you tapped | Last 7 days, averages, 12 weeks |
| Sleep | The number you tapped | Bedtime tonight, debt, averages, nights |
| Muscle | Sets, against the goal | The exercises they came from, the goal |

**The number you tapped is the one the page starts with.** Last night on Today opens last night, and the average on Week opens the average, for the week that was showing.

## Levels

There are four levels on a page. When something new needs attention, something else moves down a level.

| Level | Used for | Looks like |
| --- | --- | --- |
| 1 | What the page is about, once per page | Large serif figure or name |
| 2 | Names, and figures in a row | Smaller serif |
| 3 | Values and rows | Sans, black |
| 4 | Labels, units, explanations, planned | Sans, grey |

**What decides the level** is how often it changes what you do, not how much work it was to build or how new it is:

- **Changes what you do today:** Today, or the top of its page.
- **Changes what you do this week:** Week, above the activities.
- **Good to know now and then:** a detail page, one tap from the number it explains.
- **Set once:** a three dot menu, or the end of a page.
- **Something is broken and only you can fix it:** Today, in ochre, until it is fixed. If it may pass by itself, wait a day.

## Numbers

- One measure has one unit and one scale everywhere. Strain is per day, on a bar that ends at 120. Only the totals chart on Week shows totals.
- Two numbers next to each other cover the same time and the same activities. If they can't, the label says what is different ("sets for goals").
- Say what a number covers in its label or heading ("last 7 days", "a day", "7-day average").
- Compare with what is usual for you, not with other people, and show no comparison until there is enough data.
- What isn't known is left out if it is a line of its own, and a dash in a table. It is never a zero, which means there was none.

## Color

Color is for state, never decoration. It never carries the meaning alone.

| Color | Means |
| --- | --- |
| Black | Done, or primary |
| Grey | Planned, or secondary |
| Inverted | Happening now, a record, the main button, or what is selected |
| Ochre | Needs attention: short sleep, high debt, high strain, a neglected muscle, no progress, a weigh-in that is due, backups that stopped |
| Red | A rest past its target, and nothing else |

Ochre goes on the number or the line itself, and is the same on every page that shows it. It is for what is off for a while or worth acting on, not for a goal that isn't reached yet. Good news stays black.

## Type and parts

STIX Two is for names and the figures a page is about, and Geist for everything else. The sizes are in `ui/Theme.kt`, and the parts below in `ui/Page.kt` and `ui/Common.kt`. Use these before making a new one.

- Thin rules and space separate things. No cards, shadows or fills. Icons are only for back, close, earlier and later, menus, and a check for what is chosen.
- **Rows open what they name.** Nearly every row does, so there are no arrows, underlines or other hints.
- **Actions** have one of three places: a line of their own (`RuledAction`, `ActionRow`), a box (`BoxButton`), or the three dot menu (`ActionMenu`). Never a word at the end of another line. One solid button at a time, for the thing to do next. Connections has one for each service.
- **Squares** mean done or not done. For an amount, use a bar.
- **Long lists** show the start, with "Show more" or "Show all" below. What is hidden is never the only sign that something is wrong.
- **Motion** shows where something went, and nothing else moves.

## Words

- Headings name the thing: "Push day", not "Push day, done".
- Don't say what is already on the screen. A short legend is better than a sentence.
- A reason is a line or two, and gives the number behind it if there is one: "71 strain a day over the last 3 days, usually 44".
- Say what happened and not how to feel about it. No praise, streaks or exclamation marks.

## The watch

It answers one question: what is the next thing to do in this workout? Each screen has one large figure, and the buttons do what the icons next to them say.
Sleep, strain, goals and history stay on the phone. Colors, squares and words are the same as on the phone, and the fonts, transitions and button layout are Pebble's.

## Adding something

1. Which of the three questions does it help answer, and what would you do differently because of it?
2. Is it already on a page? Change that before adding a second place.
3. Which level is it, and what moves down to make room? A main page shouldn't get longer every time.
4. Does it fit an existing part, scale and color?
5. How does it look with no data, too little data, and a very long name?
6. Look at pictures of the whole page in light and dark, and not only of the new part.
7. Update this guide if the order of a page changed.

Go through every page against this guide after a few features have been added. One at a time, each can be reasonable while the page as a whole gets worse.

## Known exceptions

- The Strain page shows what is usual three times: as text, as marks on the bars, and in the averages.
- Consistency hasn't been gone through against this guide.

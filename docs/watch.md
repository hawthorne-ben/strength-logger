# The watch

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

## Layout

`watch/src/c/layout.h` has the positions, sizes and fonts for three screens: round, 200 x 228 and 144 x 168. `main.c` draws all of them.
On a rectangular screen text starts at the left and the icons are in a column by the buttons. Weight and reps take a line each, and a long name takes two.
Text that doesn't fit gets the next smaller font in its list.

## Motion

It follows Pebble's own apps: things gather themselves, go fast, land a little too far and settle. Each effect is over in well under a second and follows a press or a change, so nothing moves in between (`Fx` in `watch/src/c/main.c`).

- Lines of text arrive one after the other, and the icons grow out of a dot.
- Starting a set spreads white from the Select button, and a rest that is up spreads red from the middle.
- The ring fills up to where it is when a rest starts, and goes round once after the last set. The bar does the same from the bottom up.
- On black and white, the white of a rest that is up comes down from the top.
- A set you finished gets its square on the next screen.
- A number comes from where Up or Down points, and knocks against its limit.

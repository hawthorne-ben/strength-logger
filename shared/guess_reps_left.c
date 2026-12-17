// The guess at how many reps were left in a set, for both apps. It is written so that it is C and Java at the same time:
// the watch includes it in workout.c, and the phone's build puts it in a class (build.gradle.kts). So only int and
// plain arithmetic, no #. Both have their own LEFT_MAX and LEFT_UNKNOWN.
//
// [weight] is in hundredths of a pound, 0 for bodyweight. [best] is what to judge it against, from bestFor in Insights.kt:
// the estimated max in hundredths of a pound, or minus the most reps for bodyweight, or 0 if there is nothing to go by.
//
// It is the reps that says are possible at this weight, turning the phone's Epley estimate (Stats.kt) around, less those
// done. Rounds down, so that accepting a guess can never raise the estimate it came from. Beyond 12 reps the estimate
// means nothing.
static int guess_reps_left(int weight, int best, int reps) {
  int possible;
  if (weight > 0 && best > 0 && reps <= 12) {
    // The twentieth of a rep makes up for the estimate arriving rounded.
    possible = (30 * (best - weight) + weight / 20) / weight;
  } else if (weight == 0 && best < 0) {
    possible = -best;
  } else {
    return LEFT_UNKNOWN;
  }
  int left = possible - reps;
  return left < 0 ? 0 : left > LEFT_MAX ? LEFT_MAX : left;
}

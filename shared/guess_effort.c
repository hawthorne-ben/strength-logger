// How hard a climb probably was, for both apps, in the same C and Java as guess_reps_left.c.
//
// [best] is one more than the rank of the hardest grade that was a hard send lately, or 0 if there is none: see limit in
// Climbing.kt. A step is more of a difference on a boulder than on a rope, where four of them make a number.
//
// 0 is easy, 1 moderate and 2 hard, in the order of Effort.
static int guess_effort(int boulder, int rank, int best) {
  if (best == 0) return 1;
  int below = best - 1 - rank;
  if (below <= (boulder != 0 ? 0 : 1)) return 2;
  return below <= (boulder != 0 ? 1 : 4) ? 1 : 0;
}

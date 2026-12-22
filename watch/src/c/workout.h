#pragma once
#include <pebble.h>

// Active set plus three more, so sets can still be logged while the phone is
// out of range. Must match WINDOW_SIZE in the phone's WatchProtocol.kt.
#define WINDOW_SIZE 4
// Fits in a single persist key, which keeps each queue write atomic.
#define QUEUE_SIZE 5
// Seconds. Longer than this isn't a rest. Must match MAX_REST_SEC in the phone's Phase.kt.
#define MAX_REST 1800
#define MAX_WARMUP 3600  // the same for the warm-up, and MAX_WARMUP_SEC

// A climb has no weight, and its reps are the rank of its grade: VB is 0 for a boulder, 5.5 for a rope.
// Yoga comes the same way, with minutes for reps.
typedef enum { NOT_A_CLIMB, CLIMB_BOULDER, CLIMB_ROPE, YOGA } Climb;
#define BOULDER_GRADES 14  // up to V12
#define ROPE_GRADES 25     // up to 5.14d
#define YOGA_MINUTES 240

// What is asked of a climb and of yoga, in place of the reps left. Must match Effort and Climbing.far on the phone.
typedef enum { EFFORT_EASY, EFFORT_MODERATE, EFFORT_HARD, EFFORT_COUNT } Effort;

// How far you got before the first fall or hang, which a climb is asked first.
typedef enum { FAR_SENT, FAR_90, FAR_75, FAR_50, FAR_25, FAR_COUNT } Far;

typedef struct {
  char set_id[37];
  char name[25];
  char label[13];
  int32_t weight;     // hundredths of a pound, 0 for bodyweight
  int16_t reps;
  int32_t best;       // what to guess the reps left from: hundredths of a pound, minus the reps for bodyweight, what guess_effort.c takes for a climb, or 0
  uint16_t rest_sec;  // the target once this set is done
  uint8_t climb;
} SetInfo;

// Packed so that a full queue fits in one persist key.
// How many more reps there were in a set, if that was answered.
#define LEFT_MAX 4  // stands for more than 3
#define LEFT_UNKNOWN 15

typedef struct __attribute__((packed)) {
  char set_id[37];
  uint16_t reps_done : 10;
  uint16_t reps_left : 4;
  int16_t reps;    // the plan, if changed here: both -1 if the phone already has it
  int32_t weight;
  uint32_t started_ts;
  uint16_t lifted_sec;
} DoneEvent;

void workout_load(void);

// Replaces the window if `seq` is newer than what we have. Sets that are still
// queued as done are dropped, since the phone had not seen them yet.
// Also takes over the phone's times and numbers, except where the active set was
// started or edited here and the phone has not confirmed that yet.
bool workout_apply_push(int32_t seq, const SetInfo *sets, int count,
                        const char *headline, const char *detail, time_t set_start,
                        time_t rest_start, uint16_t rest_target,
                        time_t workout_start, uint16_t usual_warmup);

// The workout was finished or discarded while the app was open, and the phone has every set.
bool workout_over(void);

const SetInfo *workout_active(void);    // NULL when there is nothing to do
const char *workout_headline(void);     // shown when there is no active set
const char *workout_detail(void);

time_t workout_set_start(void);         // when the active set was started, or 0
bool workout_start_active(void);        // ends the rest
void workout_cancel_start(void);        // the rest carries on

// Changes the active set only.
void workout_change_weight(int32_t by);
void workout_change_reps(int by);
int workout_most_reps(const SetInfo *set);  // or the highest grade

// Finishing a set takes a few steps, so the reps can be put right in between. The
// first stops the clock and starts the rest. It fails if the queue is full.
bool workout_finish_active(void);
time_t workout_finished_at(void);       // 0 unless in between
int workout_finished_reps(void);
void workout_set_finished_reps(int reps);
void workout_ask_reps_left(void);       // an optional second question, with a guess filled in
bool workout_asking_reps_left(void);    // or how far you got up a climb, or how hard it or yoga was
bool workout_asking_effort(void);       // of a climb, which is asked how far first
void workout_ask_effort(void);
int workout_answer(void);               // reps, LEFT_UNKNOWN if there is nothing to guess from, a Far or an Effort
void workout_set_answer(int answer);
Far workout_far(void);                  // the first answer about a climb
void workout_step_back(void);           // to the question before, or not finished after all

// The last queues the set as done and advances the window. A push that has moved
// on to another set does the same, so a finished set is never lost. After a climb comes
// another at the same grade, as the phone adds one too.
void workout_log_finished(void);

const DoneEvent *workout_queue_head(void);
int workout_queue_count(void);
void workout_ack(const char *set_id);

// Changes to the active set that the phone has not confirmed yet. If these are
// lost, they still arrive along with the finished set.
bool workout_start_pending(void);
bool workout_edit_pending(void);
void workout_start_acked(const char *set_id, uint32_t started_ts);
void workout_edit_acked(const char *set_id, int32_t weight, int reps);

// When the workout was started, until the first set is. Otherwise 0.
time_t workout_warmup_start(void);
uint16_t workout_usual_warmup(void);    // seconds, 0 if there is nothing to go by

// When the last set was finished, once the phone says there are no more. Otherwise 0.
time_t workout_cooldown_start(void);

// Ends the workout, after the cooldown. The phone has to agree, and until then
// workout_ended_at() is when this was asked. It forgets about it if there are sets to do again.
void workout_end(void);
time_t workout_ended_at(void);
time_t workout_start(void);

time_t workout_rest_start(void);        // 0 when not resting
uint16_t workout_rest_target(void);     // seconds

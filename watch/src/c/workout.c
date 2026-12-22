#include "workout.h"
#include "../../../shared/guess_reps_left.c"
#include "../../../shared/guess_effort.c"

#define KEY_VERSION 1
#define KEY_META 2
#define KEY_QUEUE 3
#define KEY_SET_BASE 10
#define STORAGE_VERSION 9

typedef struct {
  int32_t seq;
  int32_t set_start;
  int32_t finished_at;
  int16_t finished_reps;
  uint8_t reps_left;    // of a climb, its Far times EFFORT_COUNT plus its Effort
  uint8_t asking_left;  // 2 once it is about the effort of a climb
  bool left_guessed;  // not looked at yet
  int32_t rest_start;
  uint16_t rest_target;
  int32_t workout_start;
  uint16_t usual_warmup;
  int32_t ended_at;  // asked the phone to end the workout, or 0
  bool start_pending;
  bool edit_pending;
  uint8_t set_count;
  char headline[25];
  char detail[25];
} Meta;

_Static_assert(sizeof(SetInfo) <= PERSIST_DATA_MAX_LENGTH, "set too big");

typedef struct __attribute__((packed)) {
  uint8_t count;
  DoneEvent items[QUEUE_SIZE];
} Queue;
_Static_assert(sizeof(Queue) <= PERSIST_DATA_MAX_LENGTH, "queue must fit in one key");

static Meta s_meta;
static Queue s_queue;
static SetInfo s_sets[WINDOW_SIZE];
static bool s_ended;  // the phone has ended the workout since the app was opened

static void save_meta(void) { persist_write_data(KEY_META, &s_meta, sizeof(s_meta)); }
static void save_queue(void) { persist_write_data(KEY_QUEUE, &s_queue, sizeof(s_queue)); }
static void save_sets(void) {
  for (int i = 0; i < s_meta.set_count; i++) {
    persist_write_data(KEY_SET_BASE + i, &s_sets[i], sizeof(SetInfo));
  }
}

static void copy(char *dst, const char *src, size_t size) {
  strncpy(dst, src ? src : "", size - 1);
  dst[size - 1] = '\0';
}

static bool is_queued(const char *set_id) {
  for (int i = 0; i < s_queue.count; i++) {
    if (strcmp(s_queue.items[i].set_id, set_id) == 0) return true;
  }
  return false;
}

// The id that the phone gives the climb after this one, which is one more in hexadecimal.
// Must match Climbing.nextId there.
static void next_id(const char *set_id, char *out) {
  copy(out, set_id, 37);
  for (int i = strlen(out) - 1, digits = 0; i >= 0 && digits < 12; i--, digits++) {
    if (out[i] != 'f') {
      out[i] = out[i] == '9' ? 'a' : out[i] + 1;
      return;
    }
    out[i] = '0';
  }
}

static bool is_climb(const SetInfo *set) { return set->climb && set->climb != YOGA; }

static bool follows_queued(const char *set_id) {
  char id[37];
  for (int i = 0; i < s_queue.count; i++) {
    next_id(s_queue.items[i].set_id, id);
    if (strcmp(id, set_id) == 0) return true;
  }
  return false;
}

static void put_first(const SetInfo *set) {
  if (s_meta.set_count == WINDOW_SIZE) s_meta.set_count--;
  memmove(&s_sets[1], &s_sets[0], s_meta.set_count * sizeof(SetInfo));
  s_sets[0] = *set;
  s_meta.set_count++;
}

static void drop_first_set(void) {
  s_meta.set_count--;
  memmove(&s_sets[0], &s_sets[1], s_meta.set_count * sizeof(SetInfo));
}

void workout_load(void) {
  if (persist_read_int(KEY_VERSION) == STORAGE_VERSION) {
    persist_read_data(KEY_META, &s_meta, sizeof(s_meta));
    persist_read_data(KEY_QUEUE, &s_queue, sizeof(s_queue));
    if (s_meta.set_count > WINDOW_SIZE) s_meta.set_count = 0;
    if (s_queue.count > QUEUE_SIZE) s_queue.count = 0;
    for (int i = 0; i < s_meta.set_count; i++) {
      persist_read_data(KEY_SET_BASE + i, &s_sets[i], sizeof(SetInfo));
    }
    // The app may have died between saving the queue and saving the window.
    while (s_meta.set_count > 0 && is_queued(s_sets[0].set_id)) drop_first_set();
  } else {
    persist_write_int(KEY_VERSION, STORAGE_VERSION);
  }
}

bool workout_apply_push(int32_t seq, const SetInfo *sets, int count,
                        const char *headline, const char *detail, time_t set_start,
                        time_t rest_start, uint16_t rest_target,
                        time_t workout_start, uint16_t usual_warmup) {
  if (seq < s_meta.seq) return false;  // equal is allowed: a resend is harmless
  // Without a workout there are neither sets nor a message to show instead.
  if (count || headline[0]) s_ended = false;
  else if (s_meta.set_count || s_meta.headline[0]) s_ended = true;
  SetInfo mine = s_sets[0];
  bool had_set = s_meta.set_count > 0;
  // A climb we went on to by ourselves, which the phone adds once it hears of the one before it.
  bool ahead = had_set && is_climb(&mine) && follows_queued(mine.set_id);
  if (!ahead && workout_finished_at() && (!count || strcmp(sets[0].set_id, s_sets[0].set_id) != 0)) {
    if (s_meta.left_guessed) s_meta.reps_left = LEFT_UNKNOWN;
    workout_log_finished();
  }
  s_meta.seq = seq;
  s_meta.set_count = 0;
  for (int i = 0; i < count && i < WINDOW_SIZE; i++) {
    if (!is_queued(sets[i].set_id)) s_sets[s_meta.set_count++] = sets[i];
  }
  if (ahead && !(s_meta.set_count && strcmp(s_sets[0].set_id, mine.set_id) == 0)) put_first(&mine);
  copy(s_meta.headline, headline, sizeof(s_meta.headline));
  copy(s_meta.detail, detail, sizeof(s_meta.detail));

  bool same_set = had_set && s_meta.set_count && strcmp(mine.set_id, s_sets[0].set_id) == 0;
  s_meta.start_pending = s_meta.start_pending && same_set;
  s_meta.edit_pending = s_meta.edit_pending && same_set;
  if (!s_meta.start_pending) {
    // The start came with the first set, which may be one we have since finished.
    bool first = s_meta.set_count && strcmp(sets[0].set_id, s_sets[0].set_id) == 0;
    if (first) {
      if (!s_meta.finished_at) s_meta.set_start = set_start;  // else it is settled
    } else if (!same_set) {
      s_meta.set_start = 0;
    }
  }
  if (s_meta.edit_pending) {
    s_sets[0].weight = mine.weight;
    s_sets[0].reps = mine.reps;
  }
  if (count || workout_start != s_meta.workout_start) s_meta.ended_at = 0;
  s_meta.workout_start = workout_start;
  s_meta.usual_warmup = usual_warmup;
  // Our own rest is the newer one while a set is queued, unless the phone says it was the last.
  if (s_queue.count == 0 || !count) {
    s_meta.rest_start = rest_start;
    s_meta.rest_target = rest_target;
  }
  save_sets();
  save_meta();
  return true;
}

bool workout_over(void) { return s_ended && s_queue.count == 0; }

const SetInfo *workout_active(void) { return s_meta.set_count ? &s_sets[0] : NULL; }
const char *workout_headline(void) { return s_meta.headline; }
const char *workout_detail(void) { return s_meta.detail; }

time_t workout_set_start(void) { return s_meta.set_count ? s_meta.set_start : 0; }

static void set_start(time_t start) {
  s_meta.set_start = start;
  s_meta.start_pending = true;
  save_meta();
}

bool workout_start_active(void) {
  if (!s_meta.set_count) return false;
  set_start(time(NULL));
  return true;
}

void workout_cancel_start(void) { set_start(0); }

static void edited(void) {
  s_meta.edit_pending = true;
  save_sets();
  save_meta();
}

static int32_t clamp(int32_t value, int32_t max) { return value < 0 ? 0 : value > max ? max : value; }

int workout_most_reps(const SetInfo *set) {
  if (set->climb == YOGA) return YOGA_MINUTES;
  return set->climb == CLIMB_BOULDER ? BOULDER_GRADES - 1 : set->climb == CLIMB_ROPE ? ROPE_GRADES - 1 : 999;
}

void workout_change_weight(int32_t by) {
  if (!s_meta.set_count) return;
  s_sets[0].weight = clamp(s_sets[0].weight + by, 999900);
  edited();
}

void workout_change_reps(int by) {
  if (!s_meta.set_count) return;
  s_sets[0].reps = clamp(s_sets[0].reps + by, workout_most_reps(&s_sets[0]));
  edited();
}

bool workout_edit_pending(void) { return s_meta.edit_pending && s_meta.set_count; }

void workout_edit_acked(const char *set_id, int32_t weight, int reps) {
  if (!s_meta.set_count || strcmp(set_id, s_sets[0].set_id) != 0) return;
  if (weight != s_sets[0].weight || reps != s_sets[0].reps) return;  // changed again since
  s_meta.edit_pending = false;
  save_meta();
}

bool workout_start_pending(void) { return s_meta.start_pending && s_meta.set_count; }

void workout_start_acked(const char *set_id, uint32_t started_ts) {
  if (!s_meta.set_count || strcmp(set_id, s_sets[0].set_id) != 0) return;
  if (started_ts != (uint32_t)s_meta.set_start) return;  // pressed again since
  s_meta.start_pending = false;
  save_meta();
}

bool workout_finish_active(void) {
  if (!s_meta.set_count || s_queue.count >= QUEUE_SIZE) return false;
  s_meta.finished_at = time(NULL);
  s_meta.finished_reps = s_sets[0].reps;
  s_meta.reps_left = LEFT_UNKNOWN;
  s_meta.asking_left = 0;
  s_meta.left_guessed = false;
  save_meta();
  if (s_sets[0].climb) workout_ask_reps_left();  // the grade is what it was
  return true;
}

time_t workout_finished_at(void) { return s_meta.set_count ? s_meta.finished_at : 0; }
int workout_finished_reps(void) { return s_meta.finished_reps; }

void workout_set_finished_reps(int reps) {
  s_meta.finished_reps = clamp(reps, workout_most_reps(&s_sets[0]));
  save_meta();
}

void workout_ask_reps_left(void) {
  const SetInfo *set = &s_sets[0];
  s_meta.asking_left = 1;
  s_meta.left_guessed = true;
  s_meta.reps_left = set->climb == YOGA ? EFFORT_MODERATE
                   : set->climb ? FAR_SENT * EFFORT_COUNT + guess_effort(set->climb == CLIMB_BOULDER, s_meta.finished_reps, set->best)
                   : guess_reps_left(set->weight, set->best, s_meta.finished_reps);
  save_meta();
}

bool workout_asking_reps_left(void) { return workout_finished_at() && s_meta.asking_left; }
bool workout_asking_effort(void) { return workout_finished_at() && s_meta.asking_left == 2; }

void workout_ask_effort(void) {
  s_meta.asking_left = 2;
  s_meta.left_guessed = false;  // how far is an answer by now
  save_meta();
}

Far workout_far(void) { return s_meta.reps_left / EFFORT_COUNT; }

int workout_answer(void) {
  if (!is_climb(&s_sets[0])) return s_meta.reps_left;
  return s_meta.asking_left == 2 ? s_meta.reps_left % EFFORT_COUNT : (int)workout_far();
}

// Must match Climbing.answers on the phone.
void workout_set_answer(int answer) {
  s_meta.left_guessed = false;
  if (!is_climb(&s_sets[0])) s_meta.reps_left = clamp(answer, s_sets[0].climb == YOGA ? EFFORT_COUNT - 1 : LEFT_MAX);
  else if (s_meta.asking_left == 2) s_meta.reps_left = workout_far() * EFFORT_COUNT + clamp(answer, EFFORT_COUNT - 1);
  else s_meta.reps_left = clamp(answer, FAR_COUNT - 1) * EFFORT_COUNT + s_meta.reps_left % EFFORT_COUNT;
  save_meta();
}

void workout_step_back(void) {
  if (s_meta.asking_left == 2) {
    s_meta.asking_left = 1;
    save_meta();
    return;
  }
  s_meta.reps_left = LEFT_UNKNOWN;
  s_meta.left_guessed = false;
  if (s_meta.asking_left) s_meta.asking_left = 0;
  else s_meta.finished_at = 0;
  save_meta();
}

void workout_log_finished(void) {
  if (!workout_finished_at() || s_queue.count >= QUEUE_SIZE) return;
  int32_t lifted = s_meta.finished_at - s_meta.set_start;
  DoneEvent *event = &s_queue.items[s_queue.count++];
  memset(event, 0, sizeof(*event));
  copy(event->set_id, s_sets[0].set_id, sizeof(event->set_id));
  event->reps_done = s_meta.finished_reps;
  event->reps_left = s_meta.reps_left;
  event->weight = s_meta.edit_pending ? s_sets[0].weight : -1;
  event->reps = s_meta.edit_pending ? s_sets[0].reps : -1;
  event->started_ts = s_meta.set_start;
  event->lifted_sec = lifted < 0 ? 0 : lifted > UINT16_MAX ? UINT16_MAX : lifted;
  save_queue();  // first, so a crash after this point cannot lose the set

  s_meta.rest_start = s_meta.finished_at;
  s_meta.rest_target = s_sets[0].rest_sec;
  s_meta.set_start = s_meta.finished_at = 0;
  s_meta.start_pending = s_meta.edit_pending = false;  // sent along with the finished set
  SetInfo done = s_sets[0];
  drop_first_set();
  bool more = false;
  for (int i = 0; i < s_meta.set_count; i++) more = more || (is_climb(&s_sets[i]) && strcmp(s_sets[i].name, done.name) == 0);
  if (is_climb(&done) && !more) {
    SetInfo next = done;
    next_id(done.set_id, next.set_id);
    next.reps = event->reps_done;
    snprintf(next.label, sizeof(next.label), "Climb %d", (atoi(done.label + 6) + 1) % 1000);
    put_first(&next);
  }
  if (s_meta.set_count == 0) {
    copy(s_meta.headline, "Waiting for phone", sizeof(s_meta.headline));
    s_meta.detail[0] = '\0';
  }
  save_sets();
  save_meta();
}

const DoneEvent *workout_queue_head(void) { return s_queue.count ? &s_queue.items[0] : NULL; }
int workout_queue_count(void) { return s_queue.count; }

void workout_ack(const char *set_id) {
  for (int i = 0; i < s_queue.count; i++) {
    if (strcmp(s_queue.items[i].set_id, set_id) == 0) {
      s_queue.count--;
      memmove(&s_queue.items[i], &s_queue.items[i + 1],
              (s_queue.count - i) * sizeof(DoneEvent));
      save_queue();
      return;
    }
  }
}

time_t workout_start(void) { return s_meta.workout_start; }

time_t workout_warmup_start(void) {
  if (!s_meta.set_count || s_meta.set_start || s_meta.finished_at || s_meta.rest_start) return 0;
  return time(NULL) - s_meta.workout_start > MAX_WARMUP ? 0 : s_meta.workout_start;
}

uint16_t workout_usual_warmup(void) { return s_meta.usual_warmup; }

time_t workout_cooldown_start(void) {
  // The phone sends no target once nothing is left to rest for.
  if (s_meta.set_count || s_meta.rest_target) return 0;
  return time(NULL) - s_meta.rest_start > MAX_REST ? 0 : s_meta.rest_start;
}

void workout_end(void) {
  s_meta.ended_at = time(NULL);
  save_meta();
}

time_t workout_ended_at(void) { return s_meta.ended_at; }

time_t workout_rest_start(void) {
  if (!s_meta.set_count) return 0;
  time_t start = s_meta.finished_at ? s_meta.finished_at : s_meta.set_start ? 0 : s_meta.rest_start;
  return time(NULL) - start > MAX_REST ? 0 : start;
}

uint16_t workout_rest_target(void) { return s_meta.finished_at ? s_sets[0].rest_sec : s_meta.rest_target; }

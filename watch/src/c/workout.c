#include "workout.h"

#define KEY_VERSION 1
#define KEY_META 2
#define KEY_QUEUE 3
#define KEY_SET_BASE 10
#define STORAGE_VERSION 5

typedef struct {
  int32_t seq;
  int32_t set_start;
  int32_t finished_at;
  int16_t finished_reps;
  int32_t rest_start;
  uint16_t rest_target;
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
                        time_t rest_start, uint16_t rest_target) {
  if (seq < s_meta.seq) return false;  // equal is allowed: a resend is harmless
  if (workout_finished_at() && (!count || strcmp(sets[0].set_id, s_sets[0].set_id) != 0)) {
    workout_log_finished();
  }
  SetInfo mine = s_sets[0];
  bool had_set = s_meta.set_count > 0;
  s_meta.seq = seq;
  s_meta.set_count = 0;
  for (int i = 0; i < count && i < WINDOW_SIZE; i++) {
    if (!is_queued(sets[i].set_id)) s_sets[s_meta.set_count++] = sets[i];
  }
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
  if (s_queue.count == 0) {  // otherwise our own rest is the newer one
    s_meta.rest_start = rest_start;
    s_meta.rest_target = rest_target;
  }
  save_sets();
  save_meta();
  return true;
}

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

static bool is_warmup(const SetInfo *set) { return strncmp(set->label, "Set ", 4) != 0; }

static bool follows(const SetInfo *set) {
  return strcmp(set->name, s_sets[0].name) == 0 && is_warmup(set) == is_warmup(&s_sets[0]);
}

static void edited(void) {
  s_meta.edit_pending = true;
  save_sets();
  save_meta();
}

void workout_change_weight(int32_t by) {
  if (!s_meta.set_count) return;
  int32_t old = s_sets[0].weight, new = old + by;
  if (new < 0) new = 0;
  if (new > 999900) new = 999900;
  for (int i = s_meta.set_count - 1; i >= 0; i--) {
    if (i == 0 || (follows(&s_sets[i]) && s_sets[i].weight == old)) s_sets[i].weight = new;
  }
  edited();
}

void workout_change_reps(int by) {
  if (!s_meta.set_count) return;
  int old = s_sets[0].reps, new = old + by;
  if (new < 0) new = 0;
  if (new > 999) new = 999;
  for (int i = s_meta.set_count - 1; i >= 0; i--) {
    if (i == 0 || (follows(&s_sets[i]) && s_sets[i].reps == old)) s_sets[i].reps = new;
  }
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
  save_meta();
  return true;
}

time_t workout_finished_at(void) { return s_meta.set_count ? s_meta.finished_at : 0; }
int workout_finished_reps(void) { return s_meta.finished_reps; }

void workout_set_finished_reps(int reps) {
  s_meta.finished_reps = reps < 0 ? 0 : reps > 999 ? 999 : reps;
  save_meta();
}

void workout_resume_active(void) {
  s_meta.finished_at = 0;
  save_meta();
}

void workout_log_finished(void) {
  if (!workout_finished_at() || s_queue.count >= QUEUE_SIZE) return;
  int32_t lifted = s_meta.finished_at - s_meta.set_start;
  DoneEvent *event = &s_queue.items[s_queue.count++];
  memset(event, 0, sizeof(*event));
  copy(event->set_id, s_sets[0].set_id, sizeof(event->set_id));
  event->reps_done = s_meta.finished_reps;
  event->weight = s_meta.edit_pending ? s_sets[0].weight : -1;
  event->reps = s_meta.edit_pending ? s_sets[0].reps : -1;
  event->started_ts = s_meta.set_start;
  event->lifted_sec = lifted < 0 ? 0 : lifted > UINT16_MAX ? UINT16_MAX : lifted;
  save_queue();  // first, so a crash after this point cannot lose the set

  s_meta.rest_start = s_meta.finished_at;
  s_meta.rest_target = s_sets[0].rest_sec;
  s_meta.set_start = s_meta.finished_at = 0;
  s_meta.start_pending = s_meta.edit_pending = false;  // sent along with the finished set
  drop_first_set();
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

time_t workout_rest_start(void) {
  if (!s_meta.set_count) return 0;
  time_t start = s_meta.finished_at ? s_meta.finished_at : s_meta.set_start ? 0 : s_meta.rest_start;
  return time(NULL) - start > MAX_REST ? 0 : start;
}

uint16_t workout_rest_target(void) { return s_meta.finished_at ? s_sets[0].rest_sec : s_meta.rest_target; }

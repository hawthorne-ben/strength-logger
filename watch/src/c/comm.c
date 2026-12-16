#include "comm.h"
#include "workout.h"

enum { MSG_STATE_PUSH = 1, MSG_SET_DONE = 2, MSG_ACK = 3, MSG_HELLO = 4, MSG_SET_UPDATE = 5, MSG_UPDATE_ACK = 6, MSG_FINISH = 7 };

#define RETRY_MIN_MS 5000
#define RETRY_MAX_MS 60000

static CommChangedHandler s_on_changed;
static AppTimer *s_retry_timer;
static uint32_t s_retry_ms = RETRY_MIN_MS;
static bool s_need_hello;

static void send_next(void);

static void retry_fired(void *context) {
  s_retry_timer = NULL;
  send_next();
}

static void schedule_retry(void) {
  if (s_retry_timer) app_timer_cancel(s_retry_timer);
  s_retry_timer = app_timer_register(s_retry_ms, retry_fired, NULL);
  s_retry_ms = s_retry_ms * 2 > RETRY_MAX_MS ? RETRY_MAX_MS : s_retry_ms * 2;
}

static void write_numbers(DictionaryIterator *out, int32_t weight, int reps) {
  dict_write_int32(out, MESSAGE_KEY_WEIGHT, weight);
  dict_write_int32(out, MESSAGE_KEY_REPS, reps);
}

// Sends the oldest unacknowledged set, then changes to the active one or the end of the
// workout, or a HELLO asking for fresh state.
// Anything sent is retried until the phone answers, so the radio is silent
// whenever there is nothing outstanding.
static void send_next(void) {
  const DoneEvent *event = workout_queue_head();
  bool update = !event && (workout_start_pending() || workout_edit_pending());
  if (!event && !update && !workout_ended_at() && !s_need_hello) return;
  // While disconnected, wait for the connection handler instead of polling.
  if (!connection_service_peek_pebble_app_connection()) return;

  DictionaryIterator *out;
  if (app_message_outbox_begin(&out) == APP_MSG_OK) {
    if (event) {
      dict_write_uint8(out, MESSAGE_KEY_MSG_TYPE, MSG_SET_DONE);
      dict_write_cstring(out, MESSAGE_KEY_SET_ID, event->set_id);
      dict_write_uint32(out, MESSAGE_KEY_STARTED_TS, event->started_ts);
      dict_write_uint32(out, MESSAGE_KEY_COMPLETED_TS, event->started_ts + event->lifted_sec);
      dict_write_int32(out, MESSAGE_KEY_REPS_DONE, event->reps_done);
      if (event->reps_left != LEFT_UNKNOWN) dict_write_int32(out, MESSAGE_KEY_REPS_LEFT, event->reps_left);
      if (event->reps >= 0) write_numbers(out, event->weight, event->reps);
    } else if (update) {
      // Only what was changed here, so that nothing done on the phone is undone.
      const SetInfo *set = workout_active();
      dict_write_uint8(out, MESSAGE_KEY_MSG_TYPE, MSG_SET_UPDATE);
      dict_write_cstring(out, MESSAGE_KEY_SET_ID, set->set_id);
      if (workout_start_pending()) {
        dict_write_uint32(out, MESSAGE_KEY_STARTED_TS, workout_set_start());  // 0 cancels
      }
      if (workout_edit_pending()) write_numbers(out, set->weight, set->reps);
    } else if (workout_ended_at()) {
      dict_write_uint8(out, MESSAGE_KEY_MSG_TYPE, MSG_FINISH);
      dict_write_uint32(out, MESSAGE_KEY_WORKOUT_START, workout_start());
      dict_write_uint32(out, MESSAGE_KEY_COMPLETED_TS, workout_ended_at());
    } else {
      dict_write_uint8(out, MESSAGE_KEY_MSG_TYPE, MSG_HELLO);
    }
    app_message_outbox_send();
  }
  schedule_retry();
}

void comm_flush(void) {
  s_retry_ms = RETRY_MIN_MS;
  send_next();
}

static void settle(void) {
  if (s_retry_timer) {
    app_timer_cancel(s_retry_timer);
    s_retry_timer = NULL;
  }
  comm_flush();
}

static int32_t read_int(DictionaryIterator *iter, uint32_t key, int32_t fallback) {
  const Tuple *t = dict_find(iter, key);
  if (!t || (t->type != TUPLE_INT && t->type != TUPLE_UINT)) return fallback;
  switch (t->length) {
    case 1: return t->type == TUPLE_INT ? t->value->int8 : t->value->uint8;
    case 2: return t->type == TUPLE_INT ? t->value->int16 : t->value->uint16;
    default: return t->value->int32;
  }
}

static void read_str(DictionaryIterator *iter, uint32_t key, char *dst, size_t size) {
  const Tuple *t = dict_find(iter, key);
  dst[0] = '\0';
  if (t && t->type == TUPLE_CSTRING) {
    strncpy(dst, t->value->cstring, size - 1);
    dst[size - 1] = '\0';
  }
}

static void handle_push(DictionaryIterator *iter) {
  static SetInfo sets[WINDOW_SIZE];
  int count = read_int(iter, MESSAGE_KEY_SET_COUNT, 0);
  if (count < 0) count = 0;
  if (count > WINDOW_SIZE) count = WINDOW_SIZE;
  for (int i = 0; i < count; i++) {
    read_str(iter, MESSAGE_KEY_SET_ID + i, sets[i].set_id, sizeof(sets[i].set_id));
    read_str(iter, MESSAGE_KEY_EXERCISE_NAME + i, sets[i].name, sizeof(sets[i].name));
    read_str(iter, MESSAGE_KEY_SET_LABEL + i, sets[i].label, sizeof(sets[i].label));
    sets[i].weight = read_int(iter, MESSAGE_KEY_WEIGHT + i, 0);
    sets[i].reps = read_int(iter, MESSAGE_KEY_REPS + i, 0);
    sets[i].best = read_int(iter, MESSAGE_KEY_BEST + i, 0);
    sets[i].climb = read_int(iter, MESSAGE_KEY_CLIMB + i, 0);
    sets[i].rest_sec = read_int(iter, MESSAGE_KEY_REST_SEC + i, 0);
  }
  // With no sets left, slot 0 carries a message to show instead.
  char headline[25] = "", detail[25] = "";
  if (count == 0) {
    read_str(iter, MESSAGE_KEY_EXERCISE_NAME, headline, sizeof(headline));
    read_str(iter, MESSAGE_KEY_TARGET_TEXT, detail, sizeof(detail));
  }
  s_need_hello = false;
  int queued = workout_queue_count();
  workout_apply_push(read_int(iter, MESSAGE_KEY_STATE_SEQ, 0), sets, count, headline, detail,
                     read_int(iter, MESSAGE_KEY_STARTED_TS, 0), read_int(iter, MESSAGE_KEY_REST_START, 0),
                     read_int(iter, MESSAGE_KEY_REST_TARGET, 0), read_int(iter, MESSAGE_KEY_WORKOUT_START, 0),
                     read_int(iter, MESSAGE_KEY_USUAL_WARMUP, 0));
  if (workout_queue_count() > queued) comm_flush();  // it logged a set still being checked
}

static void inbox_received(DictionaryIterator *iter, void *context) {
  switch (read_int(iter, MESSAGE_KEY_MSG_TYPE, 0)) {
    case MSG_STATE_PUSH:
      handle_push(iter);
      if (!workout_queue_head() && !workout_start_pending() && !workout_edit_pending() && !workout_ended_at()) settle();
      break;
    case MSG_ACK: {
      char set_id[37];
      read_str(iter, MESSAGE_KEY_SET_ID, set_id, sizeof(set_id));
      workout_ack(set_id);
      settle();
      break;
    }
    case MSG_UPDATE_ACK: {  // repeats what it confirms
      char set_id[37];
      read_str(iter, MESSAGE_KEY_SET_ID, set_id, sizeof(set_id));
      if (dict_find(iter, MESSAGE_KEY_STARTED_TS)) {
        workout_start_acked(set_id, read_int(iter, MESSAGE_KEY_STARTED_TS, 0));
      }
      if (dict_find(iter, MESSAGE_KEY_REPS)) {
        workout_edit_acked(set_id, read_int(iter, MESSAGE_KEY_WEIGHT, 0), read_int(iter, MESSAGE_KEY_REPS, 0));
      }
      settle();
      break;
    }
    default:
      return;
  }
  s_on_changed();
}

static void connection_changed(bool connected) {
  if (connected) {
    s_need_hello = true;  // the phone may have edited the workout meanwhile
    comm_flush();
  }
  s_on_changed();
}

void comm_init(CommChangedHandler on_changed) {
  s_on_changed = on_changed;
  app_message_register_inbox_received(inbox_received);
  app_message_open(1024, 128);
  connection_service_subscribe((ConnectionHandlers) {
    .pebble_app_connection_handler = connection_changed,
  });
  s_need_hello = true;
  comm_flush();
}

void comm_deinit(void) {
  connection_service_unsubscribe();
  app_message_deregister_callbacks();
}

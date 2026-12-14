#include <pebble.h>
#include "comm.h"
#include "workout.h"

// Select is ignored briefly after it starts or logs a set, so a bent wrist or a bounce
// cannot start a set and finish it in one go. Less so when the next press is due soon.
#define COOLDOWN_MS 1500
#define SHORT_COOLDOWN_MS 500

// The look follows the phone app: black and white, inverted during a set, and red
// only once a rest has run past its target. Fonts, layout and motion are Pebble's.
#define COLOR_LATE GColorRed
#define RING_WIDTH 10
#define FRAME_MS 33
#define HOLD_MS 600        // to undo with Down where a press already means minus

static Window *s_window;
static Layer *s_canvas;

typedef enum { VIEW_IDLE, VIEW_READY, VIEW_LIFTING, VIEW_CHECK, VIEW_LEFT, VIEW_REST, VIEW_EDIT } ViewKind;
typedef enum { EDIT_NONE, EDIT_WEIGHT, EDIT_REPS } Edit;

// Everything on screen, so the outgoing screen can still be drawn while it leaves.
typedef struct {
  ViewKind kind;
  Edit edit;        // the number that Up and Down change, drawn inverted
  SetInfo set;
  int goal;         // planned reps, while checking how many were done
  int left;         // reps left, while asking
  bool resting;
  int clock;        // seconds, negative once a rest is past its target
  int rest_target;
  char headline[25];
  char detail[25];
} View;

static View s_view, s_old_view;

// Editing the next set. The draft is only saved by Select.
static Edit s_edit;
static SetInfo s_draft;
static AppTimer *s_slide_timer;
static int s_slide_frame;
static int s_slide_dir;  // 1 moves up to the next thing, -1 back down
static AppTimer *s_tick_timer;
static time_t s_buzzed_for;  // start of the last rest that reached its target
static uint64_t s_locked_until;
static uint64_t s_down_since;  // when Down was pressed, or 0 once a hold has been used

static uint64_t now_ms(void) {
  time_t s;
  uint16_t ms;
  time_ms(&s, &ms);
  return (uint64_t)s * 1000 + ms;
}

// Vibrations are as short as can still be felt: one for a new screen, two for the end of a rest.
static void vibrate(const uint32_t *pattern, int count) {
  vibes_enqueue_custom_pattern((VibePattern) { .durations = pattern, .num_segments = count });
}

static void tap_once(void) {
  static const uint32_t pattern[] = { 45 };
  vibrate(pattern, 1);
}

static void tap_twice(void) {
  static const uint32_t pattern[] = { 45, 110, 45 };
  vibrate(pattern, 3);
}

static void lock_input(int ms) { s_locked_until = now_ms() + ms; }

// Seconds to the rest target, negative once past it.
static int rest_left(void) {
  return (int)(workout_rest_start() + workout_rest_target() - time(NULL));
}

// ---- Clock ---------------------------------------------------------------

static void schedule_tick(void);
static void refresh(void);

static void tick(void *context) {
  s_tick_timer = NULL;
  schedule_tick();
  refresh();
}

// Repaints every second when it matters, and every 5 s in the middle of a rest
// or when something has been left running.
static void schedule_tick(void) {
  if (s_tick_timer) app_timer_cancel(s_tick_timer);
  s_tick_timer = NULL;
  int shown;
  bool fine;
  if (workout_set_start() && !workout_finished_at()) {
    shown = time(NULL) - workout_set_start();
    fine = shown < 120;
  } else if (workout_rest_start()) {
    int left = rest_left();
    if (left <= 0 && s_buzzed_for != workout_rest_start()) {
      s_buzzed_for = workout_rest_start();
      if (left > -10) {  // not for a rest that ran over while the app was closed
        tap_twice();
        light_enable_interaction();
      }
    }
    shown = -left;
    fine = left <= 10 && left > -120;
  } else {
    return;
  }
  // Land on round numbers, so a coarse clock reads 1:25, 1:20, 1:15.
  int step = fine ? 1 : 5;
  int wait = step - ((shown % step) + step) % step;
  s_tick_timer = app_timer_register(wait * 1000 - now_ms() % 1000 + 20, tick, NULL);
}

// ---- Drawing -------------------------------------------------------------

static GColor s_ground, s_ink, s_dim;
static int s_shift;  // vertical offset of the text, while sliding

static void draw_line(GContext *ctx, const char *text, const char *font_key,
                      GColor color, int y, int height, int width) {
  graphics_context_set_text_color(ctx, color);
  graphics_draw_text(ctx, text, fonts_get_system_font(font_key),
                     GRect((PBL_DISPLAY_WIDTH - width) / 2, y + s_shift, width, height),
                     GTextOverflowModeTrailingEllipsis, GTextAlignmentCenter, NULL);
}

static int text_width(const char *text, const char *font_key) {
  return graphics_text_layout_get_content_size(
      text, fonts_get_system_font(font_key), GRect(0, 0, 1000, 60),
      GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft).w;
}

// `width` keeps it clear of the icons.
static void draw_name(GContext *ctx, const char *name, int y, int width) {
  const char *fonts[] = { FONT_KEY_GOTHIC_28_BOLD, FONT_KEY_GOTHIC_24_BOLD, FONT_KEY_GOTHIC_18_BOLD };
  int i = 0;
  while (i < 2 && text_width(name, fonts[i]) > width - 4) i++;
  draw_line(ctx, name, fonts[i], s_ink, y + i * 3, 34, width);
}

typedef struct {
  const char *font;
  int y, height;          // of the text
  int box_y, box_height;  // of the highlight
  int space;
} TargetStyle;

static const TargetStyle TARGET_MAIN = { FONT_KEY_BITHAM_30_BLACK, 111, 40, 113, 34, 8 };
static const TargetStyle TARGET_WIDE = { FONT_KEY_GOTHIC_28_BOLD, 111, 34, 114, 32, 6 };
static const TargetStyle TARGET_CHECK = { FONT_KEY_BITHAM_42_BOLD, 103, 50, 108, 42, 10 };
static const TargetStyle TARGET_SMALL = { FONT_KEY_GOTHIC_24_BOLD, 147, 30, 151, 25, 6 };

static void weight_text(int32_t weight, char *out, size_t size) {
  int whole = weight / 100, part = weight % 100;
  if (part == 0) snprintf(out, size, "%d lb", whole);
  else if (part % 10 == 0) snprintf(out, size, "%d.%d lb", whole, part / 10);
  else snprintf(out, size, "%d.%02d lb", whole, part);
}

// Up to three words on a line, the `edited` one inverted. Returns the width, and only
// measures if `ctx` is NULL.
static int draw_words(GContext *ctx, const char *const parts[3], int edited, const TargetStyle *style) {
  int total = 0, widths[3];
  for (int i = 0; i < 3 && parts[i]; i++) {
    widths[i] = text_width(parts[i], style->font);
    total += widths[i] + (i ? style->space : 0);
  }
  int x = (PBL_DISPLAY_WIDTH - total) / 2;
  for (int i = 0; ctx && i < 3 && parts[i]; i++) {
    if (i == edited) {
      graphics_context_set_fill_color(ctx, s_ink);
      graphics_fill_rect(ctx, GRect(x - 5, style->box_y + s_shift, widths[i] + 10, style->box_height), 0, GCornerNone);
    }
    graphics_context_set_text_color(ctx, i == edited ? s_ground : s_ink);
    graphics_draw_text(ctx, parts[i], fonts_get_system_font(style->font),
                       GRect(x, style->y + s_shift, widths[i] + 4, style->height),
                       GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
    x += widths[i] + style->space;
  }
  return total;
}

// "135 lb x 8" or "8 reps", with the number being edited inverted.
static int draw_target(GContext *ctx, const SetInfo *set, Edit edit, const TargetStyle *style) {
  char weight[24], reps[8];
  weight_text(set->weight, weight, sizeof(weight));
  snprintf(reps, sizeof(reps), "%d", set->reps);
  bool weighted = set->weight > 0 || edit == EDIT_WEIGHT;
  const char *parts[] = { weighted ? weight : reps, weighted ? "x" : set->reps == 1 ? "rep" : "reps", weighted ? reps : NULL };
  return draw_words(ctx, parts, edit == EDIT_NONE ? -1 : edit == EDIT_WEIGHT || !weighted ? 0 : 2, style);
}

// What each button does, drawn beside it.
static void draw_icons(GContext *ctx, ViewKind kind) {
  const int x = 234, y = PBL_DISPLAY_HEIGHT / 2;
  const int ex = 218, up = y - 60, down = y + 60;
  bool waiting = kind == VIEW_READY || kind == VIEW_REST;
  graphics_context_set_fill_color(ctx, s_ink);
  graphics_context_set_stroke_color(ctx, s_ink);
  if (waiting) {
    for (int i = 0; i < 14; i++) {  // play: a triangle, column by column
      int half = 8 - i * 8 / 14;
      graphics_fill_rect(ctx, GRect(x - 6 + i, y - half, 1, half * 2 + 1), 0, GCornerNone);
    }
    graphics_fill_circle(ctx, GPoint(ex, up), 4);  // Up does something too: it edits
    return;
  }
  graphics_context_set_stroke_width(ctx, 4);
  graphics_draw_line(ctx, GPoint(x - 7, y), GPoint(x - 2, y + 6));
  graphics_draw_line(ctx, GPoint(x - 2, y + 6), GPoint(x + 8, y - 6));
  if (kind == VIEW_LIFTING) {  // Down takes the start back
    graphics_context_set_stroke_width(ctx, 3);
    graphics_draw_line(ctx, GPoint(ex - 6, down - 6), GPoint(ex + 6, down + 6));
    graphics_draw_line(ctx, GPoint(ex - 6, down + 6), GPoint(ex + 6, down - 6));
    return;
  }
  graphics_fill_rect(ctx, GRect(ex - 7, up - 1, 15, 3), 0, GCornerNone);
  graphics_fill_rect(ctx, GRect(ex - 1, up - 7, 3, 15), 0, GCornerNone);
  graphics_fill_rect(ctx, GRect(ex - 7, down - 1, 15, 3), 0, GCornerNone);
}

// The big digits have no minus sign, so it is drawn as a bar.
static void draw_clock(GContext *ctx, int seconds, int y) {
  int s = abs(seconds);
  char text[12];
  snprintf(text, sizeof(text), "%d:%02d", s / 60, s % 60);
  draw_line(ctx, text, FONT_KEY_ROBOTO_BOLD_SUBSET_49, s_ink, y, 58, 200);
  if (seconds < 0) {
    int left = (PBL_DISPLAY_WIDTH - text_width(text, FONT_KEY_ROBOTO_BOLD_SUBSET_49)) / 2;
    graphics_context_set_fill_color(ctx, s_ink);
    graphics_fill_rect(ctx, GRect(left - 22, y + 33 + s_shift, 15, 5), 0, GCornerNone);
  }
}

// A square per set of this exercise, filled once done, read from "Set 3 of 4".
static void draw_squares(GContext *ctx, const char *label, int y) {
  if (strncmp(label, "Set ", 4) != 0) return;
  const char *of = strstr(label, " of ");
  int current = atoi(label + 4), total = of ? atoi(of + 4) : 0;
  if (total < 2 || total > 8) return;
  const int size = 12, gap = 7;
  int x = (PBL_DISPLAY_WIDTH - total * size - (total - 1) * gap) / 2;
  for (int i = 1; i <= total; i++, x += size + gap) {
    GRect box = GRect(x, y + s_shift, size, size);
    graphics_context_set_fill_color(ctx, i <= current ? s_ink : s_dim);
    graphics_fill_rect(ctx, box, 0, GCornerNone);
    if (i >= current) {
      graphics_context_set_fill_color(ctx, s_ground);
      graphics_fill_rect(ctx, grect_inset(box, GEdgeInsets(i == current ? 2 : 1)), 0, GCornerNone);
    }
  }
}

static void draw_status(GContext *ctx) {
  bool connected = connection_service_peek_pebble_app_connection();
  int pending = workout_queue_count();
  char text[24];
  if (pending) snprintf(text, sizeof(text), "%d to sync", pending);
  else if (!connected) snprintf(text, sizeof(text), "No phone");
  else if (s_view.kind == VIEW_CHECK || s_view.kind == VIEW_LEFT) snprintf(text, sizeof(text), "Hold - to undo");
  else return;
  draw_line(ctx, text, FONT_KEY_GOTHIC_18, s_dim, 210, 22, 120);
}

// The rest, small, when something else is the main thing.
static void draw_rest_label(GContext *ctx, const View *view) {
  char text[24];
  int s = abs(view->clock);
  snprintf(text, sizeof(text), "Rest %s%d:%02d", view->clock < 0 ? "-" : "", s / 60, s % 60);
  draw_line(ctx, view->resting ? text : view->set.label, FONT_KEY_GOTHIC_24, s_dim, 22, 30, 130);
}

static void draw_view(GContext *ctx, GRect bounds, const View *view) {
  bool late = view->resting && view->clock <= 0;
  bool lifting = view->kind == VIEW_LIFTING;
  s_ground = late ? COLOR_LATE : lifting ? GColorWhite : GColorBlack;
  s_ink = lifting ? GColorBlack : GColorWhite;
  s_dim = late ? GColorWhite : lifting ? GColorDarkGray : GColorLightGray;
  graphics_context_set_fill_color(ctx, s_ground);
  graphics_fill_rect(ctx, bounds, 0, GCornerNone);

  if (view->kind == VIEW_IDLE) {
    draw_line(ctx, view->headline, FONT_KEY_GOTHIC_28_BOLD, s_ink, 88, 34, 220);
    draw_line(ctx, view->detail, FONT_KEY_GOTHIC_24, s_dim, 126, 30, 220);
    return;
  }

  if (view->resting && !late) {
    graphics_context_set_fill_color(ctx, GColorDarkGray);
    graphics_fill_radial(ctx, bounds, GOvalScaleModeFitCircle, RING_WIDTH, 0, TRIG_MAX_ANGLE);
    int target = view->rest_target > 0 ? view->rest_target : 1;
    int left = view->clock < target ? view->clock : target;
    graphics_context_set_fill_color(ctx, s_ink);
    graphics_fill_radial(ctx, bounds, GOvalScaleModeFitCircle, RING_WIDTH, 0,
                         (int32_t)((int64_t)TRIG_MAX_ANGLE * left / target));
  }
  draw_icons(ctx, view->kind);

  const SetInfo *set = &view->set;
  if (view->kind == VIEW_CHECK) {
    draw_rest_label(ctx, view);
    draw_name(ctx, set->name, 64, 152);
    SetInfo reps = *set;
    reps.weight = 0;
    draw_target(ctx, &reps, view->edit, &TARGET_CHECK);
    char weight[24], text[40];
    weight_text(set->weight, weight, sizeof(weight));
    if (set->reps == view->goal) snprintf(text, sizeof(text), "%s", set->weight ? weight : "");
    else if (set->weight) snprintf(text, sizeof(text), "%s, goal %d", weight, view->goal);
    else snprintf(text, sizeof(text), "Goal %d", view->goal);
    draw_line(ctx, text, FONT_KEY_GOTHIC_24, s_dim, 162, 30, 150);
  } else if (view->kind == VIEW_LEFT) {
    draw_rest_label(ctx, view);
    draw_name(ctx, set->name, 64, 152);
    char left[8], text[40], weight[24];
    if (view->left == LEFT_UNKNOWN) snprintf(left, sizeof(left), "?");
    else if (view->left == LEFT_MAX) snprintf(left, sizeof(left), "%d+", LEFT_MAX - 1);
    else snprintf(left, sizeof(left), "%d", view->left);
    draw_words(ctx, (const char *const[]) { left, "left", NULL }, 0, &TARGET_CHECK);
    weight_text(set->weight, weight, sizeof(weight));
    if (set->weight) snprintf(text, sizeof(text), "%s x %d", weight, set->reps);
    else snprintf(text, sizeof(text), "%d reps", set->reps);
    draw_line(ctx, text, FONT_KEY_GOTHIC_24, s_dim, 162, 30, 150);
  } else if (view->kind == VIEW_READY || view->kind == VIEW_EDIT) {
    draw_rest_label(ctx, view);
    draw_name(ctx, set->name, 64, 152);
    bool wide = draw_target(NULL, set, view->edit, &TARGET_MAIN) > 186;
    draw_target(ctx, set, view->edit, wide ? &TARGET_WIDE : &TARGET_MAIN);
    draw_squares(ctx, set->label, 168);
  } else {
    draw_line(ctx, lifting ? set->label : "Rest", FONT_KEY_GOTHIC_24, s_dim, 30, 30, 140);
    draw_clock(ctx, view->clock, 56);
    draw_name(ctx, set->name, 118, 182);
    draw_target(ctx, set, view->edit, &TARGET_SMALL);
    draw_squares(ctx, set->label, 187);
  }
}

static void read_view(View *view) {
  memset(view, 0, sizeof(*view));
  const SetInfo *set = workout_active();
  if (!set) {
    const char *headline = workout_headline();
    strncpy(view->headline, headline[0] ? headline : "No workout", sizeof(view->headline) - 1);
    strncpy(view->detail, headline[0] ? workout_detail() : "Start one on your phone", sizeof(view->detail) - 1);
    return;
  }
  view->set = *set;
  if (workout_rest_start()) {
    view->resting = true;
    view->clock = rest_left();
    view->rest_target = workout_rest_target();
  }
  if (workout_finished_at()) {
    view->kind = workout_asking_reps_left() ? VIEW_LEFT : VIEW_CHECK;
    view->left = workout_reps_left();
    view->edit = EDIT_REPS;
    view->goal = set->reps;
    view->set.reps = workout_finished_reps();
  } else if (workout_set_start()) {
    view->kind = VIEW_LIFTING;
    view->clock = time(NULL) - workout_set_start();
  } else if (s_edit != EDIT_NONE && strcmp(s_draft.set_id, set->set_id) == 0) {
    view->kind = VIEW_EDIT;
    view->edit = s_edit;
    view->set.weight = s_draft.weight;
    view->set.reps = s_draft.reps;
  } else {
    view->kind = view->resting ? VIEW_REST : VIEW_READY;
  }
}

// Where the text sits in each frame: the old screen gathers itself and leaves, and
// the new one arrives a little too far and settles back, as Pebble's own screens do.
static const int8_t SLIDE[] = { 2, -14, -44, 40, 12, -9, -5, -2, -1 };
#define OLD_FRAMES 3

static void canvas_update(Layer *layer, GContext *ctx) {
  bool leaving = s_slide_timer && s_slide_frame < OLD_FRAMES;
  s_shift = s_slide_timer ? SLIDE[s_slide_frame] * s_slide_dir : 0;
  draw_view(ctx, layer_get_bounds(layer), leaving ? &s_old_view : &s_view);
  if (!leaving) draw_status(ctx);
  s_shift = 0;
}

static void slide_frame(void *context) {
  s_slide_timer = NULL;
  if (++s_slide_frame < (int)ARRAY_LENGTH(SLIDE)) {
    s_slide_timer = app_timer_register(FRAME_MS, slide_frame, NULL);
  }
  layer_mark_dirty(s_canvas);
}

// Call after anything may have changed. Slides if it is a different screen.
static void refresh(void) {
  View view;
  read_view(&view);
  if (view.kind != VIEW_EDIT) s_edit = EDIT_NONE;  // the set was changed or started on the phone
  bool same_set = strcmp(view.set.set_id, s_view.set.set_id) == 0;
  // Editing without a rest looks the same apart from the icons, so it stays put.
  bool still = same_set && ((view.kind == VIEW_READY && s_view.kind == VIEW_EDIT) ||
                             (view.kind == VIEW_EDIT && s_view.kind == VIEW_READY));
  if ((view.kind != s_view.kind || !same_set) && !still) {
    bool back = same_set && (view.kind == VIEW_READY || view.kind == VIEW_REST || s_view.kind == VIEW_LEFT ||
                              (view.kind == VIEW_LIFTING && s_view.kind == VIEW_CHECK));
    s_old_view = s_view;
    s_slide_dir = back ? -1 : 1;
    s_slide_frame = 0;
    if (s_slide_timer) app_timer_cancel(s_slide_timer);
    s_slide_timer = app_timer_register(FRAME_MS, slide_frame, NULL);
  }
  s_view = view;
  layer_mark_dirty(s_canvas);
}

// ---- Input ---------------------------------------------------------------

static void changed_here(int cooldown_ms) {
  tap_once();
  lock_input(cooldown_ms);
  schedule_tick();
  comm_flush();
  refresh();
}

// As on a stove clock: set the weight, Select, set the reps, Select.
static void save_draft(void) {
  const SetInfo *set = workout_active();
  if (s_edit == EDIT_WEIGHT) {
    if (s_draft.weight != set->weight) workout_change_weight(s_draft.weight - set->weight);
    s_edit = EDIT_REPS;
    tap_once();
    comm_flush();
    refresh();
  } else {
    if (s_draft.reps != set->reps) workout_change_reps(s_draft.reps - set->reps);
    s_edit = EDIT_NONE;
    changed_here(SHORT_COOLDOWN_MS);
  }
}

// Whatever comes next: start the set, finish it, confirm the reps, then say how many
// were left. That last one starts from a guess, and isn't asked after a warm-up.
static void select_clicked(ClickRecognizerRef recognizer, void *context) {
  if (now_ms() < s_locked_until || !workout_active()) return;
  if (s_edit != EDIT_NONE) {
    save_draft();
  } else if (workout_finished_at() && !workout_asking_reps_left() && workout_finished_reps() > 0 &&
             strcmp(workout_active()->label, "Warm-up") != 0) {
    workout_ask_reps_left();
    changed_here(SHORT_COOLDOWN_MS);
  } else if (workout_finished_at()) {
    workout_log_finished();
    changed_here(COOLDOWN_MS);
  } else if (!workout_set_start()) {
    workout_start_active();
    changed_here(COOLDOWN_MS);
  } else if (workout_finish_active()) {
    changed_here(SHORT_COOLDOWN_MS);
  } else {
    // Too many sets waiting for the phone, so this one is still running.
    static const uint32_t pattern[] = { 45, 60, 45, 60, 45, 60, 45 };
    vibrate(pattern, ARRAY_LENGTH(pattern));
  }
}

static int clamp(int value, int max) { return value < 0 ? 0 : value > max ? max : value; }

// In hundredths of a pound: 5 lb from 100 up, 2.5 lb from 25, and 1 lb below that. A set
// planned in half pounds goes by 2.5 throughout. Going down from a boundary uses the
// smaller step, so that Up and Down always undo each other there.
static int weight_step(int direction) {
  int32_t weight = s_draft.weight - (direction < 0 ? 1 : 0);
  if (workout_active()->weight % 100 == 50 || s_draft.weight % 100 == 50) return 250;
  return weight >= 10000 ? 500 : weight >= 2500 ? 250 : 100;
}

static void adjust(int direction) {
  if (!workout_active()) return;
  if (workout_asking_reps_left()) {  // without a guess, the first press answers 2
    workout_set_reps_left(workout_reps_left() == LEFT_UNKNOWN ? 2 : workout_reps_left() + direction);
  } else if (workout_finished_at()) workout_set_finished_reps(workout_finished_reps() + direction);
  else if (s_edit == EDIT_WEIGHT) s_draft.weight = clamp(s_draft.weight + direction * weight_step(direction), 999900);
  else if (s_edit == EDIT_REPS) s_draft.reps = clamp(s_draft.reps + direction, 999);
  refresh();
}

static void up_clicked(ClickRecognizerRef recognizer, void *context) {
  if (workout_active() && s_edit == EDIT_NONE && !workout_set_start()) {
    s_draft = *workout_active();
    s_edit = EDIT_WEIGHT;
    tap_once();
    refresh();
  } else {
    adjust(1);
  }
}

// Also undoes: with a press while lifting, and with a hold while answering, one step each time.
static void down_clicked(ClickRecognizerRef recognizer, void *context) {
  bool held = click_recognizer_is_repeating(recognizer);
  if (!held) s_down_since = now_ms();
  if (workout_finished_at()) {
    if (!held) {
      adjust(-1);
    } else if (s_down_since && now_ms() - s_down_since >= HOLD_MS) {
      s_down_since = 0;
      workout_step_back();
      changed_here(SHORT_COOLDOWN_MS);
    }
  } else if (workout_set_start()) {
    if (held) return;
    workout_cancel_start();
    changed_here(SHORT_COOLDOWN_MS);
  } else {
    adjust(-1);
  }
}

// Easily pressed by a bent wrist, so it only leaves the app when there is no workout.
// Holding it still does, as in any app.
static void back_clicked(ClickRecognizerRef recognizer, void *context) {
  if (!workout_active()) window_stack_pop(true);
}

static void click_config(void *context) {
  window_single_click_subscribe(BUTTON_ID_SELECT, select_clicked);
  window_single_repeating_click_subscribe(BUTTON_ID_UP, 200, up_clicked);
  window_single_repeating_click_subscribe(BUTTON_ID_DOWN, 200, down_clicked);
  window_single_click_subscribe(BUTTON_ID_BACK, back_clicked);
}

// ---- Lifecycle -----------------------------------------------------------

static void state_changed(void) {
  schedule_tick();
  refresh();
}

static void window_load(Window *window) {
  Layer *root = window_get_root_layer(window);
  s_canvas = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_canvas, canvas_update);
  layer_add_child(root, s_canvas);
}

static void window_unload(Window *window) {
  if (s_slide_timer) app_timer_cancel(s_slide_timer);
  s_slide_timer = NULL;
  layer_destroy(s_canvas);
}

int main(void) {
  wakeup_cancel_all();
  workout_load();
  s_window = window_create();
  window_set_click_config_provider(s_window, click_config);
  window_set_window_handlers(s_window, (WindowHandlers) {
    .load = window_load,
    .unload = window_unload,
  });
  read_view(&s_view);  // before the window, which has its own way of arriving
  window_stack_push(s_window, true);
  comm_init(state_changed);
  schedule_tick();

  app_event_loop();

  // Leaving mid-rest: have the system reopen the app at the target.
  if (workout_rest_start() && rest_left() > 0) {
    wakeup_schedule(workout_rest_start() + workout_rest_target(), 0, true);
  }
  comm_deinit();
  window_destroy(s_window);
}

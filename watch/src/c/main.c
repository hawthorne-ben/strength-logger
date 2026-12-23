#include <pebble.h>
#include "comm.h"
#include "layout.h"
#include "workout.h"

// Select is ignored briefly after it logs a set, so a bent wrist or a bounce cannot also
// start the next one. Less so when the next press is due soon.
#define COOLDOWN_MS 1500
#define SHORT_COOLDOWN_MS 500

// The look follows the phone app: black and white, inverted during a set, and red
// only once a rest has run past its target. Without colors the top turns white instead.
// Fonts and motion are Pebble's, and layout.h has the layout.
#define COLOR_LATE PBL_IF_COLOR_ELSE(GColorRed, GColorBlack)
#define FRAME_MS 33
#define HOLD_MS 600        // to undo with Down where a press already means minus
#define LIFT_HOLD_MS 1000  // to finish a set or the workout, or take a start back, as a wrist presses buttons too
#define SELECT_ICON GPoint(LAYOUT.select_x, PBL_DISPLAY_HEIGHT / 2)
#define DOWN_ICON GPoint(LAYOUT.up_down_x, PBL_DISPLAY_HEIGHT / 2 + LAYOUT.up_down_y)

static Window *s_window;
static Layer *s_canvas;

typedef enum { VIEW_IDLE, VIEW_READY, VIEW_LIFTING, VIEW_CHECK, VIEW_LEFT, VIEW_REST, VIEW_EDIT, VIEW_WARMUP, VIEW_COOLDOWN } ViewKind;
typedef enum { EDIT_NONE, EDIT_WEIGHT, EDIT_REPS } Edit;

// Everything on screen, so the outgoing screen can still be drawn while it leaves.
typedef struct {
  ViewKind kind;
  Edit edit;        // the number that Up and Down change, drawn inverted
  SetInfo set;
  int goal;         // planned reps, while checking how many were done
  int left;         // the answer so far, while asking
  bool effort;      // whether that is how hard a climb was, after how far you got
  Far far;
  bool resting;
  int clock;        // seconds, negative once a rest is past its target
  int rest_target;
  int usual;        // seconds of warm-up, or 0
  int total;        // seconds since the workout was started, in the cooldown
  bool ending;      // waiting for the phone to end the workout
  char headline[25];
  char detail[25];
} View;

static View s_view, s_old_view;

// Editing the next set. The draft is only saved by Select.
static Edit s_edit;
static SetInfo s_draft;
static AppTimer *s_tick_timer;
static time_t s_buzzed_for;  // start of the last rest or warm-up that reached its target
static uint64_t s_locked_until;
static int s_before_down;      // the answer then, as a hold goes back without changing it
static uint64_t s_down_since;  // when Down was pressed, or 0 once a hold has been used

// A button being held during a set.
static ButtonId s_hold_button;
static uint64_t s_hold_since;
static AppTimer *s_hold_timer, *s_hold_frame_timer;  // NULL if none is
static bool s_select_used;  // this press of Select was for holding, so it isn't a click as well

static uint64_t now_ms(void) {
  time_t s;
  uint16_t ms;
  time_ms(&s, &ms);
  return (uint64_t)s * 1000 + ms;
}

// One short tap for a new screen, when a finger is on the button. The end of a rest has to be felt without looking.
static void vibrate(const uint32_t *pattern, int count) {
  vibes_enqueue_custom_pattern((VibePattern) { .durations = pattern, .num_segments = count });
}

static void tap_once(void) {
  static const uint32_t pattern[] = { 45 };
  vibrate(pattern, 1);
}

static void buzz_twice(void) {
  static const uint32_t pattern[] = { 220, 130, 220 };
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

// Repaints every second when it matters, and every 5 s in the middle of a rest, in the
// warm-up and the cooldown, or when something has been left running.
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
        buzz_twice();
        light_enable_interaction();
      }
    }
    shown = -left;
    fine = left <= 10 && left > -120;
  } else if (workout_warmup_start()) {
    shown = time(NULL) - workout_warmup_start();
    fine = false;
    int over = shown - workout_usual_warmup();
    if (workout_usual_warmup() && over >= 0 && s_buzzed_for != workout_warmup_start()) {
      s_buzzed_for = workout_warmup_start();
      if (over < 10) {
        buzz_twice();
        light_enable_interaction();
      }
    }
  } else if (workout_cooldown_start() && !workout_ended_at()) {
    shown = time(NULL) - workout_cooldown_start();
    fine = false;
  } else if (workout_active()) {  // only the time of day
    s_tick_timer = app_timer_register((60 - time(NULL) % 60) * 1000 - now_ms() % 1000 + 20, tick, NULL);
    return;
  } else {
    return;
  }
  // Land on round numbers, so a coarse clock reads 1:25, 1:20, 1:15.
  int step = fine ? 1 : 5;
  int wait = step - ((shown % step) + step) % step;
  s_tick_timer = app_timer_register(wait * 1000 - now_ms() % 1000 + 20, tick, NULL);
}

// ---- Motion --------------------------------------------------------------

// After Pebble's own apps, whose things gather themselves, go fast, land a little too far and
// settle. Each is over in well under a second and only follows a press or a change, so that nothing
// moves, or costs power, in between.
typedef enum {
  FX_SLIDE,   // one screen makes way for the next, line by line, as in the timeline
  FX_BLOOM,   // a new ground grows from the button that was pressed, or from the middle
  FX_SWEEP,   // the ring or bar fills up to where it is
  FX_ICONS,   // grow out of a dot
  FX_SQUARE,  // the set just done gets its square
  FX_HOP,     // a number comes from where Up or Down points, and knocks against its limit
  FX_LAP,     // the ring goes round once after the last set, or the bar goes up
  FX_COUNT
} Fx;

// The old screen leaves, and then come the lines of the new one, each a frame after the other.
static const int8_t SLIDE_OUT[] = { 2, -14, -44 };
static const int8_t SLIDE_IN[] = { 40, 12, -7, -4, -2, -1 };
#define OLD_FRAMES (int)ARRAY_LENGTH(SLIDE_OUT)
#define LINES 5
static const int16_t BLOOM[] = { 45, 110, 190, 262 };
static const int8_t SWEEP[] = { 1, 3, 5, 6, 7 };    // eighths
static const int8_t GROW[] = { 2, 6, 10, 9 };       // eighths
static const int8_t POP[] = { 1, 3, 2, -1 };        // pixels on each side
static const int8_t HOP[] = { 7, -3, -2, -1 };
static const int8_t KNOCK[] = { -3, -6, -2, 1 };
#define LAP_FRAMES 10   // to go round, and as many to let go again
#define LAP_BEHIND 7
static const int8_t FX_FRAMES[FX_COUNT] = {
  OLD_FRAMES + LINES - 1 + ARRAY_LENGTH(SLIDE_IN), ARRAY_LENGTH(BLOOM), ARRAY_LENGTH(SWEEP), ARRAY_LENGTH(GROW),
  ARRAY_LENGTH(POP), ARRAY_LENGTH(HOP), LAP_FRAMES + LAP_BEHIND,
};

#define FX_OVER 127
static int8_t s_fx[FX_COUNT] = { FX_OVER, FX_OVER, FX_OVER, FX_OVER, FX_OVER, FX_OVER, FX_OVER };  // the frame, below 0 while waiting
static AppTimer *s_frame_timer;
static int s_slide_dir;  // 1 moves up to the next thing, -1 back down
static int s_hop_dir;    // 1 for up
static bool s_knock;
static GColor s_bloom_from;
static GPoint s_bloom_at;

static bool playing(Fx fx) { return s_fx[fx] < FX_FRAMES[fx]; }
static bool leaving(void) { return s_fx[FX_SLIDE] < OLD_FRAMES; }

static void next_frame(void *context) {
  s_frame_timer = NULL;
  bool more = false;
  for (int fx = 0; fx < FX_COUNT; fx++) {
    if (playing(fx)) s_fx[fx]++;
    more |= playing(fx);
  }
  if (more) s_frame_timer = app_timer_register(FRAME_MS, next_frame, NULL);
  layer_mark_dirty(s_canvas);
}

static void play(Fx fx, int delay) {
  s_fx[fx] = -delay;
  if (!s_frame_timer) s_frame_timer = app_timer_register(FRAME_MS, next_frame, NULL);
}

static void stop_motion(void) {
  if (s_frame_timer) app_timer_cancel(s_frame_timer);
  s_frame_timer = NULL;
  for (int fx = 0; fx < FX_COUNT; fx++) s_fx[fx] = FX_OVER;
}

// `value` in eighths of itself, for things that grow.
static int grown(Fx fx, const int8_t *eighths, int value) {
  return !playing(fx) ? value : s_fx[fx] < 0 ? 0 : value * eighths[s_fx[fx]] / 8;
}

// ---- Drawing -------------------------------------------------------------

static GColor s_ground, s_ink, s_dim;
static int s_shift;  // vertical offset of the text, while sliding
static int s_lower;  // and for all but the first line, where there is one less to fill the screen, or a name takes two

// For what is drawn next, which is on line `n` from the top. The foremost goes first.
static void on_line(int n) {
  int frame = s_fx[FX_SLIDE];
  s_shift = n ? s_lower : 0;
  if (!playing(FX_SLIDE)) return;
  if (leaving()) {
    s_shift += SLIDE_OUT[frame] * s_slide_dir;
    return;
  }
  frame -= OLD_FRAMES + (s_slide_dir > 0 ? n : LINES - 1 - n);
  if (frame < 0) s_shift += PBL_DISPLAY_HEIGHT;  // not there yet
  else if (frame < (int)ARRAY_LENGTH(SLIDE_IN)) s_shift += SLIDE_IN[frame] * s_slide_dir;
}

static void draw_line(GContext *ctx, const char *text, GColor color, const TextStyle *style) {
  graphics_context_set_text_color(ctx, color);
  graphics_draw_text(ctx, text, fonts_get_system_font(style->font),
                     GRect(LAYOUT.left ? LAYOUT.left : (PBL_DISPLAY_WIDTH - style->width) / 2, style->y + s_shift, style->width, style->height),
                     GTextOverflowModeTrailingEllipsis, LAYOUT.left ? GTextAlignmentLeft : GTextAlignmentCenter, NULL);
}

static int text_width(const char *text, const char *font_key) {
  return graphics_text_layout_get_content_size(
      text, fonts_get_system_font(font_key), GRect(0, 0, 1000, 60),
      GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft).w;
}

// `width` keeps it clear of the icons. A long name takes two lines if the layout has room, and
// moves what is below it down.
static void draw_name(GContext *ctx, const char *name, int y, int width) {
  const char *const *fonts = LAYOUT.name_fonts;
  int i = 0;
  while (i < STYLES - 1 && fonts[i + 1] && text_width(name, fonts[i]) > width - 4) i++;
  bool wraps = LAYOUT.name_wraps && text_width(name, fonts[i]) > width;
  draw_line(ctx, name, s_ink, &(TextStyle) { fonts[i], wraps ? y : y + i * 3, 34 + (wraps ? LAYOUT.name_wraps : 0), width });
  if (wraps) s_lower += LAYOUT.name_wraps;
}

static void weight_text(int32_t weight, char *out, size_t size) {
  int whole = weight / 100, part = weight % 100;
  if (part == 0) snprintf(out, size, "%d lb", whole);
  else if (part % 10 == 0) snprintf(out, size, "%d.%d lb", whole, part / 10);
  else snprintf(out, size, "%d.%02d lb", whole, part);
}

// The unit of a lone number can be smaller, as in "8 reps".
static bool small_unit(const char *const parts[3], int i, const TargetStyle *style) {
  return style->unit_font && i == 1 && !parts[2];
}

// How wide each word is. Returns the width of all, or of the longer line if it takes two.
static int measure_words(const char *const parts[3], const TargetStyle *style, int widths[3]) {
  int total = 0, longest = 0;
  for (int i = 0; i < 3 && parts[i]; i++) {
    widths[i] = text_width(parts[i], small_unit(parts, i, style) ? style->unit_font : style->font);
    if (i == 1 && parts[2] && style->below) total = 0;
    total += widths[i] + (total ? style->space : 0);
    if (total > longest) longest = total;
  }
  return longest;
}

// Up to three words, the `edited` one inverted, in the first of `styles` that fits.
static void draw_words(GContext *ctx, const char *const parts[3], int edited, const TargetStyle *style, int width) {
  int widths[3], total;
  const TargetStyle *last = style + STYLES - 1;
  while ((total = measure_words(parts, style, widths)) > width && style < last && style[1].font) style++;
  // The highlight sticks out, so it counts too when at one end.
  int x = LAYOUT.left ? LAYOUT.left : (PBL_DISPLAY_WIDTH - total) / 2 + (edited < 0 || !parts[1] ? 0 : edited == 0 ? 3 : -2);
  if (style->below && !parts[2]) s_lower -= style->below;  // the line it leaves out
  int hop = playing(FX_HOP) && !leaving() ? (s_knock ? KNOCK : HOP)[s_fx[FX_HOP]] * s_hop_dir : 0;
  for (int i = 0; i < 3 && parts[i]; i++) {
    bool small = small_unit(parts, i, style), below = style->below && i && parts[2];
    if (below && i == 1) x = LAYOUT.left;
    int y = s_shift + (i == edited ? hop : 0) + (below ? style->below : 0);
    if (i == edited) {
      graphics_context_set_fill_color(ctx, s_ink);
      graphics_fill_rect(ctx, GRect(x - 5, style->box_y + y, widths[i] + 10, style->box_height), 0, GCornerNone);
    }
    graphics_context_set_text_color(ctx, i == edited ? s_ground : s_ink);
    graphics_draw_text(ctx, parts[i], fonts_get_system_font(small ? style->unit_font : style->font),
                       GRect(x, (small ? style->unit_y : style->y) + y, widths[i] + 4, style->height),
                       GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
    x += widths[i] + style->space;
  }
}

// Like "V4" or "5.11b", or "45 min" of yoga.
static void grade_text(Climb climb, int rank, char *out, size_t size) {
  if (climb == YOGA) {
    snprintf(out, size, "%d min", rank);
  } else if (climb == CLIMB_BOULDER) {
    if (rank == 0) snprintf(out, size, "VB");
    else snprintf(out, size, "V%d", (rank - 1) % 100);
  } else if (rank < 5) {
    snprintf(out, size, "5.%d", (rank + 5) % 10);
  } else {
    snprintf(out, size, "5.%d%c", (10 + (rank - 5) / 4) % 100, 'a' + (rank - 5) % 4);
  }
}

// "135 lb x 8", "8 reps" or a grade, with the number being edited inverted.
static void draw_target(GContext *ctx, const SetInfo *set, Edit edit, const TargetStyle *styles, int width) {
  if (set->climb) {
    char grade[8];
    grade_text(set->climb, set->reps, grade, sizeof(grade));
    draw_words(ctx, (const char *const[3]) { grade }, edit == EDIT_NONE ? -1 : 0, styles, width);
    return;
  }
  char weight[24], reps[8];
  weight_text(set->weight, weight, sizeof(weight));
  snprintf(reps, sizeof(reps), "%d", set->reps);
  bool weighted = set->weight > 0 || edit == EDIT_WEIGHT;
  const char *parts[] = { weighted ? weight : reps, weighted ? "x" : set->reps == 1 ? "rep" : "reps", weighted ? reps : NULL };
  draw_words(ctx, parts, edit == EDIT_NONE ? -1 : edit == EDIT_WEIGHT || !weighted ? 0 : 2, styles, width);
}

// What each button does, drawn beside it.
static void draw_icons(GContext *ctx, ViewKind kind, bool choosing) {
  const int x = SELECT_ICON.x, y = SELECT_ICON.y;
  const int ex = DOWN_ICON.x, up = y - LAYOUT.up_down_y, down = DOWN_ICON.y;
  bool waiting = kind == VIEW_READY || kind == VIEW_REST || kind == VIEW_WARMUP;
  #define G(value) (leaving() ? (value) : grown(FX_ICONS, GROW, value))
  if (!G(8)) return;
  graphics_context_set_fill_color(ctx, s_ink);
  graphics_context_set_stroke_color(ctx, s_ink);
  if (waiting) {
    const int wide = G(14), high = G(8);
    for (int i = 0; i < wide; i++) {  // play: a triangle, column by column
      int half = high - i * high / wide;
      graphics_fill_rect(ctx, GRect(x - G(6) + i, y - half, 1, half * 2 + 1), 0, GCornerNone);
    }
    graphics_fill_circle(ctx, GPoint(ex, up), G(4));  // Up does something too: it edits
    return;
  }
  graphics_context_set_stroke_width(ctx, 4);
  graphics_draw_line(ctx, GPoint(x - G(7), y), GPoint(x - G(2), y + G(6)));
  graphics_draw_line(ctx, GPoint(x - G(2), y + G(6)), GPoint(x + G(8), y - G(6)));
  if (kind == VIEW_COOLDOWN) return;
  if (kind == VIEW_LIFTING) {  // Down takes the start back
    graphics_context_set_stroke_width(ctx, 3);
    graphics_draw_line(ctx, GPoint(ex - G(6), down - G(6)), GPoint(ex + G(6), down + G(6)));
    graphics_draw_line(ctx, GPoint(ex - G(6), down + G(6)), GPoint(ex + G(6), down - G(6)));
    return;
  }
  if (choosing) {  // from a list, so the one above and the one below
    graphics_context_set_stroke_width(ctx, 3);
    graphics_draw_line(ctx, GPoint(ex - G(6), up + G(3)), GPoint(ex, up - G(3)));
    graphics_draw_line(ctx, GPoint(ex, up - G(3)), GPoint(ex + G(6), up + G(3)));
    graphics_draw_line(ctx, GPoint(ex - G(6), down - G(3)), GPoint(ex, down + G(3)));
    graphics_draw_line(ctx, GPoint(ex, down + G(3)), GPoint(ex + G(6), down - G(3)));
    return;
  }
  graphics_fill_rect(ctx, GRect(ex - G(7), up - 1, G(7) * 2 + 1, 3), 0, GCornerNone);
  graphics_fill_rect(ctx, GRect(ex - 1, up - G(7), 3, G(7) * 2 + 1), 0, GCornerNone);
  graphics_fill_rect(ctx, GRect(ex - G(7), down - 1, G(7) * 2 + 1, 3), 0, GCornerNone);
  #undef G
}

// A disc over the icon of the button being held, which unwinds until the hold counts. It
// inverts what is under it, so the icon turns back as it is uncovered.
static void draw_hold(GContext *ctx) {
  uint64_t held = now_ms() - s_hold_since;
  if (held >= LIFT_HOLD_MS) return;
  int32_t angle = TRIG_MAX_ANGLE - (int32_t)(TRIG_MAX_ANGLE * held / LIFT_HOLD_MS);
  int32_t hand_x = sin_lookup(angle) / 64, hand_y = -cos_lookup(angle) / 64;
  const int radius = LAYOUT.hold_radius;
  GPoint center = s_hold_button == BUTTON_ID_SELECT ? SELECT_ICON : DOWN_ICON;
  GBitmap *screen = graphics_capture_frame_buffer(ctx);
  if (!screen) return;
  for (int dy = -radius - 1; dy <= radius + 1; dy++) {
    GBitmapDataRowInfo row = gbitmap_get_data_row_info(screen, center.y + dy);
    for (int dx = -radius - 1; dx <= radius + 1; dx++) {
      int x = center.x + dx;
      if (x < row.min_x || x > row.max_x) continue;
      int covered = 0;  // of four points in the pixel, which smooths the edges
      for (int i = 0; i < 4; i++) {
        int px = dx * 4 + (i & 1 ? 1 : -1), py = dy * 4 + (i & 2 ? 1 : -1);
        if (px * px + py * py > radius * radius * 16) continue;
        bool right = px > 0, before_hand = hand_x * py - hand_y * px <= 0;
        if (angle <= TRIG_MAX_ANGLE / 2 ? right && before_hand : right || before_hand) covered++;
      }
      if (PBL_IF_BW_ELSE(true, false)) {
        if (covered >= 2) row.data[x / 8] ^= 1 << (x % 8);
        continue;
      }
      GColor8 *pixel = (GColor8 *)&row.data[x];
      pixel->r = (pixel->r * (4 - covered) + (3 - pixel->r) * covered + 2) / 4;
      pixel->g = (pixel->g * (4 - covered) + (3 - pixel->g) * covered + 2) / 4;
      pixel->b = (pixel->b * (4 - covered) + (3 - pixel->b) * covered + 2) / 4;
    }
  }
  graphics_release_frame_buffer(ctx, screen);
}

// Black and white have no color for a rest that is late, so the part with the rest in it, at the
// top, is inverted from edge to edge. It comes down from the top.
static void draw_late(GContext *ctx, const View *view) {
  bool timed = view->kind == VIEW_REST;
  int height = timed ? LAYOUT.late_clock : LAYOUT.late_label;
  if (playing(FX_BLOOM) && !leaving()) height = s_fx[FX_BLOOM] < 0 ? 0 : height * (s_fx[FX_BLOOM] + 1) / FX_FRAMES[FX_BLOOM];
  GBitmap *screen = graphics_capture_frame_buffer(ctx);
  if (!screen) return;
  for (int y = 0; y < height; y++) {
    uint8_t *row = gbitmap_get_data_row_info(screen, y).data;
    for (int i = 0; i < PBL_DISPLAY_WIDTH / 8; i++) row[i] ^= 0xFF;
  }
  graphics_release_frame_buffer(ctx, screen);
}

// The big digits have no minus sign, so it is drawn as a bar.
static void draw_clock(GContext *ctx, int seconds, int y) {
  int s = abs(seconds);
  char text[12];
  snprintf(text, sizeof(text), "%d:%02d", s / 60, s % 60);
  const ClockStyle *style = LAYOUT.clocks;
  if (style[1].font && text_width(text, style->font) > LAYOUT.clock_width) style++;
  const int minus = seconds < 0 ? style->minus * 3 / 2 : 0, width = text_width(text, style->font);
  // In a column of text it hangs out to the left, where the bar was, so that the digits stay put.
  const int left = LAYOUT.left ? LAYOUT.left - minus : (PBL_DISPLAY_WIDTH - width - minus) / 2;
  y += style->y + s_shift;
  graphics_context_set_text_color(ctx, s_ink);
  graphics_draw_text(ctx, text, fonts_get_system_font(style->font), GRect(left + minus, y, width + 4, 58),
                     GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
  if (minus) {
    graphics_context_set_fill_color(ctx, s_ink);
    graphics_fill_rect(ctx, GRect(left, y + style->minus_y, style->minus, 5), 0, GCornerNone);
  }
}

// Read from "Set 3 of 4". 0 if there are no squares to draw.
static int squares(const char *label) {
  const char *of = strncmp(label, "Set ", 4) == 0 ? strstr(label, " of ") : NULL;
  int total = of ? atoi(of + 4) : 0;
  return total < 2 || total > 8 ? 0 : total;
}

// A square per set of this exercise, filled once done.
static void draw_squares(GContext *ctx, const char *label, int y) {
  int current = atoi(label + 4), total = squares(label);
  if (!total) return;
  const int size = LAYOUT.square, gap = LAYOUT.square_gap;
  int x = LAYOUT.left ? LAYOUT.left : (PBL_DISPLAY_WIDTH - total * size - (total - 1) * gap) / 2;
  for (int i = 1; i <= total; i++, x += size + gap) {
    bool just_done = i == current - 1 && playing(FX_SQUARE) && !leaving();
    int more = just_done && s_fx[FX_SQUARE] >= 0 ? POP[s_fx[FX_SQUARE]] : 0;
    GRect box = GRect(x - more, y - more + s_shift, size + 2 * more, size + 2 * more);
    graphics_context_set_fill_color(ctx, i <= current ? s_ink : s_dim);
    graphics_fill_rect(ctx, box, 0, GCornerNone);
    if (i >= current || (just_done && s_fx[FX_SQUARE] < 0)) {
      graphics_context_set_fill_color(ctx, s_ground);
      graphics_fill_rect(ctx, grect_inset(box, GEdgeInsets(i == current ? 2 : 1)), 0, GCornerNone);
    }
  }
}

// At the bottom: what needs to be known, or else the time of day, as the watchface is out of sight.
static void draw_status(GContext *ctx, const View *view) {
  bool connected = connection_service_peek_pebble_app_connection();
  int pending = workout_queue_count();
  char text[24];
  if (pending) snprintf(text, sizeof(text), "%d to sync", pending);
  else if (connected && view->ending) snprintf(text, sizeof(text), "Finishing");
  else if (!connected) snprintf(text, sizeof(text), "No phone");
  else if (view->kind == VIEW_LEFT && view->set.climb) snprintf(text, sizeof(text), "Hold down to undo");
  else if (view->kind == VIEW_CHECK || view->kind == VIEW_LEFT) snprintf(text, sizeof(text), "Hold - to undo");
  else if (view->kind == VIEW_IDLE) return;
  else {
    clock_copy_time_string(text, sizeof(text));
    draw_line(ctx, text, s_dim, &LAYOUT.time);
    return;
  }
  draw_line(ctx, text, s_dim, &LAYOUT.status);
}

// The rest, small, when something else is the main thing.
static void draw_rest_label(GContext *ctx, const View *view) {
  char text[24];
  int s = abs(view->clock);
  snprintf(text, sizeof(text), "Rest %s%d:%02d", view->clock < 0 ? "-" : "", s / 60, s % 60);
  draw_line(ctx, view->resting ? text : view->set.label, s_dim, &LAYOUT.label);
}

static bool is_late(const View *view) { return view->resting && view->clock <= 0; }

static GColor ground_of(const View *view) {
  return is_late(view) ? COLOR_LATE : view->kind == VIEW_LIFTING ? GColorWhite : GColorBlack;
}

// Part of the ring, from the top and clockwise, or of the bar on the left, from the bottom up.
static void draw_part(GContext *ctx, GRect bounds, GColor color, int from, int to) {
  graphics_context_set_fill_color(ctx, color);
  if (PBL_IF_ROUND_ELSE(true, false)) {
    graphics_fill_radial(ctx, bounds, GOvalScaleModeFitCircle, LAYOUT.progress, from, to);
  } else {
    int bottom = bounds.size.h - bounds.size.h * from / TRIG_MAX_ANGLE, top = bounds.size.h - bounds.size.h * to / TRIG_MAX_ANGLE;
    graphics_fill_rect(ctx, GRect(0, top, LAYOUT.progress, bottom - top), 0, GCornerNone);
  }
}

// Over a darker one, if there are grays. Both in seconds.
static void draw_progress(GContext *ctx, GRect bounds, int part, int whole) {
  if (whole < 1) whole = 1;
  if (part > whole) part = whole;
  if (PBL_IF_COLOR_ELSE(true, false)) draw_part(ctx, bounds, GColorDarkGray, 0, TRIG_MAX_ANGLE);
  int angle = (int)((int64_t)TRIG_MAX_ANGLE * part / whole);
  draw_part(ctx, bounds, s_ink, 0, leaving() ? angle : grown(FX_SWEEP, SWEEP, angle));
}

static void draw_view(GContext *ctx, GRect bounds, const View *view) {
  bool late = is_late(view);
  bool lifting = view->kind == VIEW_LIFTING;
  s_ground = ground_of(view);
  s_ink = lifting ? GColorBlack : GColorWhite;
  s_dim = late ? GColorWhite : PBL_IF_BW_ELSE(true, false) ? s_ink : lifting ? GColorDarkGray : GColorLightGray;
  bool blooming = playing(FX_BLOOM) && !leaving() && s_fx[FX_BLOOM] >= 0;
  graphics_context_set_fill_color(ctx, blooming ? s_bloom_from : s_ground);
  graphics_fill_rect(ctx, bounds, 0, GCornerNone);
  if (blooming) {
    graphics_context_set_fill_color(ctx, s_ground);
    graphics_fill_circle(ctx, s_bloom_at, BLOOM[s_fx[FX_BLOOM]]);
  }

  s_lower = 0;
  if (view->kind == VIEW_IDLE) {
    on_line(1);
    TextStyle headline = LAYOUT.idle.headline;
    if (!view->detail[0]) headline.y = LAYOUT.idle.alone_y;
    draw_line(ctx, view->headline, s_ink, &headline);
    on_line(2);
    draw_line(ctx, view->detail, s_dim, &LAYOUT.idle.detail);
    return;
  }

  if (view->resting && !late) {
    draw_progress(ctx, bounds, view->clock, view->rest_target);
  }
  if (view->kind == VIEW_WARMUP && view->usual) {  // fills up, as the clock counts up
    draw_progress(ctx, bounds, view->clock, view->usual);
  }
  if (view->kind == VIEW_COOLDOWN && playing(FX_LAP) && !leaving() && s_fx[FX_LAP] >= 0) {
    int head = s_fx[FX_LAP] + 1, tail = head - LAP_BEHIND;
    draw_part(ctx, bounds, s_ink, TRIG_MAX_ANGLE * (tail < 0 ? 0 : tail) / LAP_FRAMES,
              TRIG_MAX_ANGLE * (head > LAP_FRAMES ? LAP_FRAMES : head) / LAP_FRAMES);
  }
  if (!view->ending) draw_icons(ctx, view->kind, view->kind == VIEW_LEFT && view->set.climb);

  const SetInfo *set = &view->set;
  if (view->kind == VIEW_CHECK) {
    s_lower = set->climb || (!set->weight && set->reps == view->goal) ? LAYOUT.ask.lower : 0;
    on_line(0);
    draw_rest_label(ctx, view);
    on_line(1);
    draw_name(ctx, set->name, LAYOUT.ask.name_y, LAYOUT.ask.name_width);
    on_line(2);
    SetInfo reps = *set;
    reps.weight = 0;
    draw_target(ctx, &reps, view->edit, LAYOUT.ask.numbers, LAYOUT.ask.target_width);
    char weight[24], text[40];
    weight_text(set->weight, weight, sizeof(weight));
    if (set->climb) text[0] = '\0';
    else if (set->reps == view->goal) snprintf(text, sizeof(text), "%s", set->weight ? weight : "");
    else if (set->weight) snprintf(text, sizeof(text), "%s, goal %d", weight, view->goal);
    else snprintf(text, sizeof(text), "Goal %d", view->goal);
    on_line(3);
    draw_line(ctx, text, s_dim, &LAYOUT.ask.note);
  } else if (view->kind == VIEW_LEFT && set->climb) {
    static const char *const EFFORTS[] = { "Easy", "Moderate", "Hard" };
    static const char *const FARS[] = { "Sent", "90%", "75%", "50%", "25%" };
    bool yoga = set->climb == YOGA;
    s_lower = yoga ? LAYOUT.ask.lower : 0;
    on_line(0);
    draw_rest_label(ctx, view);
    on_line(1);
    draw_name(ctx, set->name, LAYOUT.ask.name_y, LAYOUT.ask.name_width);
    bool effort = yoga || view->effort;
    const char *answer = effort ? EFFORTS[view->left < EFFORT_COUNT ? view->left : EFFORT_MODERATE] : FARS[view->left < FAR_COUNT ? view->left : FAR_SENT];
    on_line(2);
    draw_words(ctx, (const char *const[3]) { answer }, 0, effort ? LAYOUT.ask.words : LAYOUT.ask.numbers, LAYOUT.ask.target_width);
    char grade[8], text[20];
    if (!yoga) grade_text(set->climb, set->reps, grade, sizeof(grade));
    if (yoga) text[0] = '\0';  // what was planned says nothing about how long it was
    else if (effort && view->far != FAR_SENT && view->far < FAR_COUNT) snprintf(text, sizeof(text), "%s to %s", grade, FARS[view->far]);
    else snprintf(text, sizeof(text), "%s", grade);
    on_line(3);
    draw_line(ctx, text, s_dim, &LAYOUT.ask.note);
  } else if (view->kind == VIEW_LEFT) {
    on_line(0);
    draw_rest_label(ctx, view);
    on_line(1);
    draw_name(ctx, set->name, LAYOUT.ask.name_y, LAYOUT.ask.name_width);
    char left[8], text[40], weight[24];
    if (view->left == LEFT_UNKNOWN) snprintf(left, sizeof(left), "?");
    else if (view->left == LEFT_MAX) snprintf(left, sizeof(left), "%d+", LEFT_MAX - 1);
    else snprintf(left, sizeof(left), "%d", view->left);
    on_line(2);
    draw_words(ctx, (const char *const[]) { left, "left", NULL }, 0, LAYOUT.ask.numbers, LAYOUT.ask.target_width);
    weight_text(set->weight, weight, sizeof(weight));
    if (set->weight) snprintf(text, sizeof(text), "%s x %d", weight, set->reps);
    else snprintf(text, sizeof(text), "%d reps", set->reps);
    on_line(3);
    draw_line(ctx, text, s_dim, &LAYOUT.ask.note);
  } else if (view->kind == VIEW_READY || view->kind == VIEW_EDIT) {
    s_lower = squares(set->label) ? 0 : LAYOUT.ready.lower;
    on_line(0);
    draw_rest_label(ctx, view);
    on_line(1);
    draw_name(ctx, set->name, LAYOUT.ready.name_y, LAYOUT.ready.name_width);
    on_line(2);
    draw_target(ctx, set, view->edit, LAYOUT.ready.targets, LAYOUT.ready.target_width);
    on_line(3);
    draw_squares(ctx, set->label, LAYOUT.ready.squares_y);
  } else if (view->kind == VIEW_COOLDOWN) {
    on_line(0);
    draw_line(ctx, "Cooldown", s_dim, &LAYOUT.label);
    on_line(1);
    draw_clock(ctx, view->clock, view->total ? LAYOUT.cooldown.clock_y : LAYOUT.cooldown.alone_y);
    if (view->total) {
      int minutes = view->total / 60;
      char text[24];
      if (minutes < 60) snprintf(text, sizeof(text), "Workout %dm", minutes);
      else snprintf(text, sizeof(text), "Workout %dh %dm", minutes / 60, minutes % 60);
      on_line(2);
      draw_line(ctx, text, s_ink, &LAYOUT.cooldown.total);
    }
  } else if (view->kind == VIEW_WARMUP) {
    s_lower = view->usual ? 0 : LAYOUT.timed.lower;
    on_line(0);
    draw_line(ctx, "Warm-up", s_dim, &LAYOUT.label);
    on_line(1);
    draw_clock(ctx, view->clock, LAYOUT.timed.clock_y);
    on_line(2);
    draw_name(ctx, set->name, LAYOUT.timed.name_y, LAYOUT.timed.name_width);
    on_line(3);
    draw_target(ctx, set, view->edit, LAYOUT.timed.targets, LAYOUT.timed.target_width);
    if (view->usual) {
      char text[24];
      snprintf(text, sizeof(text), "Usually %d:%02d", view->usual / 60, view->usual % 60);
      draw_line(ctx, text, s_dim, &LAYOUT.timed.usual);
    }
  } else {
    s_lower = squares(set->label) ? 0 : LAYOUT.timed.lower;
    on_line(0);
    draw_line(ctx, lifting ? set->label : "Rest", s_dim, &LAYOUT.label);
    on_line(1);
    draw_clock(ctx, view->clock, LAYOUT.timed.clock_y);
    on_line(2);
    draw_name(ctx, set->name, LAYOUT.timed.name_y, LAYOUT.timed.name_width);
    on_line(3);
    draw_target(ctx, set, view->edit, LAYOUT.timed.targets, LAYOUT.timed.target_width);
    draw_squares(ctx, set->label, LAYOUT.timed.squares_y);
  }
}

static void read_view(View *view) {
  memset(view, 0, sizeof(*view));
  const SetInfo *set = workout_active();
  if (!set) {
    const char *headline = workout_headline();
    strncpy(view->headline, headline[0] ? headline : "No workout", sizeof(view->headline) - 1);
    strncpy(view->detail, headline[0] ? workout_detail() : "Start one on your phone", sizeof(view->detail) - 1);
    if (headline[0] && workout_cooldown_start()) {
      view->kind = VIEW_COOLDOWN;
      view->ending = workout_ended_at() != 0;
      view->clock = (view->ending ? workout_ended_at() : time(NULL)) - workout_cooldown_start();
      if (view->clock < 0) view->clock = 0;
      if (workout_start()) view->total = view->clock + workout_cooldown_start() - workout_start();
    }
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
    view->left = workout_answer();
    view->effort = workout_asking_effort();
    view->far = workout_far();
    view->edit = EDIT_REPS;
    view->goal = set->reps;
    view->set.reps = workout_finished_reps();
  } else if (workout_set_start()) {
    view->kind = VIEW_LIFTING;
    view->clock = time(NULL) - workout_set_start();
    if (view->clock < 0) view->clock = 0;  // started on the phone, whose clock is a little ahead
  } else if (s_edit != EDIT_NONE && strcmp(s_draft.set_id, set->set_id) == 0) {
    view->kind = VIEW_EDIT;
    view->edit = s_edit;
    view->set.weight = s_draft.weight;
    view->set.reps = s_draft.reps;
  } else if (workout_warmup_start()) {
    view->kind = VIEW_WARMUP;
    view->clock = time(NULL) - workout_warmup_start();
    if (view->clock < 0) view->clock = 0;
    view->usual = workout_usual_warmup();
  } else {
    view->kind = view->resting ? VIEW_REST : VIEW_READY;
  }
}

static void canvas_update(Layer *layer, GContext *ctx) {
  const View *view = leaving() ? &s_old_view : &s_view;
  draw_view(ctx, layer_get_bounds(layer), view);
  s_lower = 0;
  on_line(LINES - 1);
  draw_status(ctx, view);
  if (PBL_IF_BW_ELSE(is_late(view), false)) draw_late(ctx, view);
  if (!leaving() && s_hold_timer) draw_hold(ctx);
}

// Which icons there are beside the buttons.
static int icons_of(const View *view) {
  if (view->ending) return 0;
  switch (view->kind) {
    case VIEW_IDLE: return 0;
    case VIEW_READY: case VIEW_REST: case VIEW_WARMUP: return 1;
    case VIEW_LIFTING: return 2;
    case VIEW_COOLDOWN: return 3;
    case VIEW_LEFT: return view->set.climb ? 4 : 5;
    default: return 5;
  }
}

// What moves on the way from one to the other.
static void animate(const View *from, const View *to, bool slides, bool same_set, bool back) {
  const int delay = slides ? OLD_FRAMES : 0;
  if (slides) {
    s_old_view = *from;
    s_slide_dir = back ? -1 : 1;
    play(FX_SLIDE, 0);
  }
  if (ground_of(from).argb != ground_of(to).argb || is_late(from) != is_late(to)) {
    s_bloom_from = ground_of(from);
    bool by_button = from->kind == VIEW_LIFTING || to->kind == VIEW_LIFTING;
    s_bloom_at = !by_button ? GPoint(PBL_DISPLAY_WIDTH / 2, PBL_DISPLAY_HEIGHT / 2) : from->kind == VIEW_LIFTING && back && to->kind != VIEW_CHECK ? DOWN_ICON : SELECT_ICON;
    play(FX_BLOOM, delay);
  }
  if (icons_of(from) != icons_of(to)) play(FX_ICONS, delay);
  if ((to->resting && !from->resting) || (to->kind == VIEW_WARMUP && from->kind != VIEW_WARMUP)) play(FX_SWEEP, delay);
  if (to->kind == VIEW_REST && !same_set && strcmp(from->set.name, to->set.name) == 0) play(FX_SQUARE, FX_FRAMES[FX_SLIDE]);
  if (to->kind == VIEW_COOLDOWN && from->kind != VIEW_COOLDOWN) play(FX_LAP, delay);
}

// The number just changed, or couldn't any further.
static void hop(int direction, bool changed) {
  s_hop_dir = direction;
  s_knock = !changed;
  play(FX_HOP, 0);
}

static void stop_hold(void) {
  if (s_hold_timer) app_timer_cancel(s_hold_timer);
  if (s_hold_frame_timer) app_timer_cancel(s_hold_frame_timer);
  s_hold_timer = s_hold_frame_timer = NULL;
  layer_mark_dirty(s_canvas);
}

// Call after anything may have changed. Slides if it is a different screen.
static void refresh(void) {
  View view;
  read_view(&view);
  if (view.kind != VIEW_EDIT) s_edit = EDIT_NONE;  // the set was changed or started on the phone
  bool same_set = strcmp(view.set.set_id, s_view.set.set_id) == 0;
  if (s_hold_timer && (view.kind != s_view.kind || !same_set)) stop_hold();  // so was this one
  // Editing without a rest looks the same apart from the icons, so it stays put.
  bool still = same_set && ((view.kind == VIEW_READY && s_view.kind == VIEW_EDIT) ||
                             (view.kind == VIEW_EDIT && s_view.kind == VIEW_READY));
  bool slides = (view.kind != s_view.kind || !same_set || view.effort != s_view.effort) && !still;
  bool back = same_set && (view.kind == VIEW_READY || view.kind == VIEW_REST || view.kind == VIEW_WARMUP || (s_view.kind == VIEW_LEFT && !view.effort) ||
                            (view.kind == VIEW_LIFTING && s_view.kind == VIEW_CHECK));
  animate(&s_view, &view, slides, same_set, back);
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
    hop(1, true);
    refresh();
  } else {
    if (s_draft.reps != set->reps) workout_change_reps(s_draft.reps - set->reps);
    s_edit = EDIT_NONE;
    changed_here(SHORT_COOLDOWN_MS);
  }
}

static bool lifting(void) { return workout_set_start() && !workout_finished_at(); }
static bool cooling_down(void) { return s_view.kind == VIEW_COOLDOWN && !s_view.ending; }

static void hold_frame(void *context) {
  s_hold_frame_timer = app_timer_register(FRAME_MS, hold_frame, NULL);
  layer_mark_dirty(s_canvas);
}

static void hold_done(void *context) {
  s_hold_timer = NULL;
  stop_hold();
  if (cooling_down()) {
    workout_end();
    changed_here(SHORT_COOLDOWN_MS);
    return;
  }
  if (!lifting()) return;
  if (s_hold_button == BUTTON_ID_DOWN) {
    workout_cancel_start();
    changed_here(SHORT_COOLDOWN_MS);
  } else if (workout_finish_active()) {
    changed_here(SHORT_COOLDOWN_MS);
  } else {
    // Too many sets waiting for the phone, so this one is still running.
    static const uint32_t pattern[] = { 45, 60, 45, 60, 45, 60, 45 };
    vibrate(pattern, ARRAY_LENGTH(pattern));
  }
}

// During a set, Select and Down only count once held, and so does Select in the cooldown.
// Only a press made by then does, not one that is still down from before it.
static void button_down(ClickRecognizerRef recognizer, void *context) {
  ButtonId button = click_recognizer_get_button_id(recognizer);
  bool holds = lifting() || (cooling_down() && button == BUTTON_ID_SELECT);
  if (button == BUTTON_ID_SELECT) s_select_used = holds;
  if (!holds || s_hold_timer) return;
  s_hold_button = button;
  s_hold_since = now_ms();
  s_hold_timer = app_timer_register(LIFT_HOLD_MS, hold_done, NULL);
  hold_frame(NULL);
}

static void button_up(ClickRecognizerRef recognizer, void *context) {
  if (s_hold_timer && click_recognizer_get_button_id(recognizer) == s_hold_button) stop_hold();
}

// Something like a notification is in front, and may take the release of the button.
static void focus_changed(bool in_focus) {
  if (!in_focus && s_hold_timer) stop_hold();
}

// Whatever comes next: start the set, confirm the reps, then say how many were left. That
// last one starts from a guess. Finishing takes a hold.
static void select_clicked(ClickRecognizerRef recognizer, void *context) {
  if (s_select_used || now_ms() < s_locked_until || !workout_active()) return;
  if (s_edit != EDIT_NONE) {
    save_draft();
  } else if (workout_finished_at() && !workout_asking_reps_left() && (workout_finished_reps() > 0 || workout_active()->climb)) {
    workout_ask_reps_left();
    changed_here(SHORT_COOLDOWN_MS);
  } else if (workout_asking_reps_left() && workout_active()->climb && workout_active()->climb != YOGA && !workout_asking_effort()) {
    workout_ask_effort();
    changed_here(SHORT_COOLDOWN_MS);
  } else if (workout_finished_at()) {
    workout_log_finished();
    changed_here(COOLDOWN_MS);
  } else if (!workout_set_start()) {
    workout_start_active();
    changed_here(SHORT_COOLDOWN_MS);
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
    int before = workout_answer();
    int by = workout_active()->climb ? -direction : direction;  // those are a list, read from the top
    workout_set_answer(before == LEFT_UNKNOWN ? 2 : before + by);
    hop(by, workout_answer() != before);
  } else if (workout_finished_at()) {
    int before = workout_finished_reps();
    workout_set_finished_reps(before + direction);
    hop(direction, workout_finished_reps() != before);
  } else if (s_edit != EDIT_NONE) {
    SetInfo before = s_draft;
    if (s_edit == EDIT_WEIGHT) s_draft.weight = clamp(s_draft.weight + direction * weight_step(direction), 999900);
    else s_draft.reps = clamp(s_draft.reps + (s_draft.climb == YOGA ? 5 * direction : direction), workout_most_reps(&s_draft));
    hop(direction, s_draft.weight != before.weight || s_draft.reps != before.reps);
  }
  refresh();
}

static void up_clicked(ClickRecognizerRef recognizer, void *context) {
  if (workout_active() && s_edit == EDIT_NONE && !workout_set_start()) {
    s_draft = *workout_active();
    s_edit = s_draft.climb ? EDIT_REPS : EDIT_WEIGHT;  // of a climb, that is the grade, and of yoga the minutes
    tap_once();
    refresh();
  } else {
    adjust(1);
  }
}

// Also undoes when held, one step each time. During a set that is up to button_down.
static void down_clicked(ClickRecognizerRef recognizer, void *context) {
  bool held = click_recognizer_is_repeating(recognizer);
  if (!held) {
    s_down_since = now_ms();
    s_before_down = workout_answer();
  }
  if (workout_finished_at()) {
    if (!held) {
      adjust(-1);
    } else if (s_down_since && now_ms() - s_down_since >= HOLD_MS) {
      s_down_since = 0;
      if (workout_asking_effort()) workout_set_answer(s_before_down);
      workout_step_back();
      changed_here(SHORT_COOLDOWN_MS);
    }
  } else if (!workout_set_start()) {
    adjust(-1);
  }
}

// Easily pressed by a bent wrist, so it only leaves the app when there is no workout.
// Holding it still does, as in any app.
static void back_clicked(ClickRecognizerRef recognizer, void *context) {
  if (!workout_active() && !cooling_down()) window_stack_pop(true);
}

static void click_config(void *context) {
  window_single_click_subscribe(BUTTON_ID_SELECT, select_clicked);
  window_single_repeating_click_subscribe(BUTTON_ID_UP, 200, up_clicked);
  window_single_repeating_click_subscribe(BUTTON_ID_DOWN, 200, down_clicked);
  window_single_click_subscribe(BUTTON_ID_BACK, back_clicked);
  window_raw_click_subscribe(BUTTON_ID_SELECT, button_down, button_up, NULL);
  window_raw_click_subscribe(BUTTON_ID_DOWN, button_down, button_up, NULL);
}

// ---- Lifecycle -----------------------------------------------------------

static void state_changed(void) {
  if (workout_over()) {
    exit_reason_set(APP_EXIT_ACTION_PERFORMED_SUCCESSFULLY);  // back to the watchface
    window_stack_pop_all(true);
    return;
  }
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
  stop_motion();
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
  app_focus_service_subscribe(focus_changed);
  schedule_tick();

  app_event_loop();

  // Leaving mid-rest: have the system reopen the app at the target.
  if (workout_active() && workout_rest_start() && rest_left() > 0) {
    wakeup_schedule(workout_rest_start() + workout_rest_target(), 0, true);
  }
  comm_deinit();
  window_destroy(s_window);
}

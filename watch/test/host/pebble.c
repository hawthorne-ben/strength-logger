// Stands in for the watch's firmware, so the app runs on a computer, with a clock that only
// moves when the test says so. Takes a command per line and answers with what the app did,
// then "ok" and the time:
//   run MS | down BUTTON | up BUTTON | msg HEX | connected 0|1 | focus 0|1 | screen | die N | quit
// What the app stores is in the file WATCH_STORE, so it is still there the next time.
#include "pebble.h"
#include <fcntl.h>
#include <math.h>
#include <sys/mman.h>
#include <unistd.h>

#define CHECK(ok, ...) do { if (!(ok)) { fprintf(stderr, "Misuse of the Pebble API: " __VA_ARGS__); fputc('\n', stderr); abort(); } } while (0)

static uint64_t s_now;
static int s_die_after;  // writes to storage, or 0

// ---- Time ----------------------------------------------------------------

struct AppTimer { uint64_t at; uint32_t order; AppTimerCallback callback; void *context; AppTimer *next; };
static AppTimer *s_timers;

time_t host_time(time_t *out) {
  time_t now = s_now / 1000;
  if (out) *out = now;
  return now;
}

uint16_t time_ms(time_t *s, uint16_t *ms) {
  if (s) *s = s_now / 1000;
  if (ms) *ms = s_now % 1000;
  return s_now % 1000;
}

void clock_copy_time_string(char *out, uint8_t size) {
  time_t now = host_time(NULL);
  strftime(out, size, "%H:%M", gmtime(&now));  // the same everywhere
}

AppTimer *app_timer_register(uint32_t ms, AppTimerCallback callback, void *context) {
  static uint32_t order;
  CHECK(ms < 24 * 3600 * 1000, "a timer of %u ms", ms);
  AppTimer *timer = malloc(sizeof(*timer));
  *timer = (AppTimer) { s_now + (ms ? ms : 1), order++, callback, context, s_timers };
  return s_timers = timer;
}

static bool unlink_timer(AppTimer *timer) {
  for (AppTimer **p = &s_timers; *p; p = &(*p)->next) {
    if (*p == timer) {
      *p = timer->next;
      return true;
    }
  }
  return false;
}

void app_timer_cancel(AppTimer *timer) {
  CHECK(unlink_timer(timer), "cancelled a timer that had fired or been cancelled");
  free(timer);
}

// ---- Storage -------------------------------------------------------------

#define KEYS 32
typedef struct { int32_t size; uint8_t data[PERSIST_DATA_MAX_LENGTH]; } Slot;
static Slot *s_store;

static Slot *slot(uint32_t key) {
  CHECK(key < KEYS, "key %u, which the test has no room for", key);
  return &s_store[key];
}

int persist_write_data(uint32_t key, const void *data, size_t size) {
  CHECK(size <= PERSIST_DATA_MAX_LENGTH, "%zu bytes in a key", size);
  memcpy(slot(key)->data, data, size);
  slot(key)->size = size;
  if (s_die_after && --s_die_after == 0) _exit(0);
  return size;
}

int persist_read_data(uint32_t key, void *out, size_t size) {
  const Slot *from = slot(key);
  if (!from->size) return -1;
  size_t read = size < (size_t)from->size ? size : (size_t)from->size;
  memcpy(out, from->data, read);
  return read;
}

int persist_write_int(uint32_t key, int32_t value) { return persist_write_data(key, &value, sizeof(value)); }

int32_t persist_read_int(uint32_t key) {
  int32_t value = 0;
  persist_read_data(key, &value, sizeof(value));
  return value;
}

// ---- Messages ------------------------------------------------------------

static AppMessageInboxReceived s_received;
static void (*s_connection_changed)(bool);
static bool s_connected;
static uint32_t s_inbox_size;
static DictionaryIterator s_outbox;

static void print_hex(const uint8_t *data, size_t size) {
  for (size_t i = 0; i < size; i++) printf("%02x", data[i]);
  putchar('\n');
}

Tuple *dict_find(const DictionaryIterator *iter, uint32_t key) {
  size_t at = 1;
  for (int i = 0; i < iter->data[0]; i++) {
    Tuple *t = (Tuple *)&iter->data[at];
    if (t->key == key) return t;
    at += sizeof(Tuple) + t->length;
  }
  return NULL;
}

static int write_tuple(DictionaryIterator *iter, uint32_t key, TupleType type, const void *value, uint16_t length) {
  CHECK(iter->size + sizeof(Tuple) + length <= iter->capacity, "a message over %zu bytes", iter->capacity);
  Tuple head = { .key = key, .type = type, .length = length };
  memcpy(iter->data + iter->size, &head, sizeof(head));
  memcpy(iter->data + iter->size + sizeof(head), value, length);
  iter->size += sizeof(head) + length;
  iter->data[0]++;
  return 0;
}

int dict_write_uint8(DictionaryIterator *iter, uint32_t key, uint8_t value) { return write_tuple(iter, key, TUPLE_UINT, &value, 1); }
int dict_write_uint32(DictionaryIterator *iter, uint32_t key, uint32_t value) { return write_tuple(iter, key, TUPLE_UINT, &value, 4); }
int dict_write_int32(DictionaryIterator *iter, uint32_t key, int32_t value) { return write_tuple(iter, key, TUPLE_INT, &value, 4); }
int dict_write_cstring(DictionaryIterator *iter, uint32_t key, const char *value) { return write_tuple(iter, key, TUPLE_CSTRING, value, strlen(value) + 1); }

void app_message_register_inbox_received(AppMessageInboxReceived handler) { s_received = handler; }
void app_message_deregister_callbacks(void) { s_received = NULL; }

AppMessageResult app_message_open(uint32_t inbox, uint32_t outbox) {
  s_inbox_size = inbox;
  s_outbox = (DictionaryIterator) { malloc(outbox), 0, outbox };
  return APP_MSG_OK;
}

AppMessageResult app_message_outbox_begin(DictionaryIterator **iter) {
  CHECK(s_outbox.data, "sent a message before app_message_open");
  s_outbox.size = 1;
  s_outbox.data[0] = 0;
  *iter = &s_outbox;
  return APP_MSG_OK;
}

AppMessageResult app_message_outbox_send(void) {
  printf("sent ");
  print_hex(s_outbox.data, s_outbox.size);
  return APP_MSG_OK;
}

void connection_service_subscribe(ConnectionHandlers handlers) { s_connection_changed = handlers.pebble_app_connection_handler; }
void connection_service_unsubscribe(void) { s_connection_changed = NULL; }
bool connection_service_peek_pebble_app_connection(void) { return s_connected; }

static void receive(const char *hex) {
  size_t size = strlen(hex) / 2;
  CHECK(size <= s_inbox_size, "a push of %zu bytes doesn't fit the inbox of %u", size, s_inbox_size);
  uint8_t *data = malloc(size);
  for (size_t i = 0; i < size; i++) {
    unsigned byte = 0;
    sscanf(hex + 2 * i, "%2x", &byte);
    data[i] = byte;
  }
  DictionaryIterator iter = { data, size, size };
  if (s_received) s_received(&iter, NULL);
  free(data);
}

// ---- Drawing -------------------------------------------------------------

// Text and the ring, or the bar in its place, are written down. Shapes only go into the frame buffer, without care for
// looks, as what the screen looks like is for the emulator.
struct GContext { GColor text, fill, stroke; bool captured; };
#define ROW_BYTES PBL_IF_BW_ELSE((PBL_DISPLAY_WIDTH + 31) / 32 * 4, PBL_DISPLAY_WIDTH)
struct GBitmap { uint8_t pixels[PBL_DISPLAY_HEIGHT][ROW_BYTES]; };
static GBitmap s_screen;
static FILE *s_describe;  // NULL unless asked for
static GColor s_ground;
static int s_ring;  // percent, or -1

// On black and white, eight pixels to a byte, from the lowest bit.
static void set_pixel(int x, int y, GColor color) {
  uint8_t *row = s_screen.pixels[y];
  if (PBL_IF_COLOR_ELSE(true, false)) row[x] = color.argb;
  else if (color.argb == GColorWhite.argb) row[x / 8] |= 1 << (x % 8);
  else row[x / 8] &= ~(1 << (x % 8));
}

// Whether the top of the screen is inverted, in the corner without a bar.
static bool top_inverted(void) {
  const int x = PBL_DISPLAY_WIDTH - 1;
  if (PBL_IF_COLOR_ELSE(true, false)) return false;
  return (s_screen.pixels[0][x / 8] >> (x % 8) & 1) != (s_ground.argb == GColorWhite.argb);
}

static const char *color_name(GColor c) {
  return c.argb == GColorBlack.argb ? "black" : c.argb == GColorWhite.argb ? "white" : c.argb == GColorRed.argb ? "red" : "other";
}

GRect grect_inset(GRect r, GEdgeInsets by) { return GRect(r.origin.x + by.top, r.origin.y + by.top, r.size.w - 2 * by.top, r.size.h - 2 * by.top); }
GFont fonts_get_system_font(const char *key) { return key; }

GSize graphics_text_layout_get_content_size(const char *text, GFont font, GRect box, GTextOverflowMode overflow, GTextAlignment alignment) {
  (void)box, (void)overflow, (void)alignment;
  return (GSize) { (int16_t)(strlen(text) * atoi(font) * 9 / 20), (int16_t)atoi(font) };  // about right
}

void graphics_draw_text(GContext *ctx, const char *text, GFont font, GRect box, GTextOverflowMode overflow, GTextAlignment alignment, void *attributes) {
  (void)font, (void)box, (void)overflow, (void)alignment, (void)attributes;
  if (!s_describe || !text[0]) return;
  CHECK(ctx->text.argb != s_ground.argb || ctx->fill.argb != s_ground.argb, "\"%s\" can't be seen", text);
  fprintf(s_describe, ctx->text.argb == s_ground.argb ? " | [%s]" : " | %s", text);
}

void graphics_context_set_text_color(GContext *ctx, GColor color) { ctx->text = color; }
void graphics_context_set_fill_color(GContext *ctx, GColor color) { ctx->fill = color; }
void graphics_context_set_stroke_color(GContext *ctx, GColor color) { ctx->stroke = color; }
void graphics_context_set_stroke_width(GContext *ctx, uint8_t width) { (void)ctx, (void)width; }

void graphics_fill_rect(GContext *ctx, GRect r, uint16_t radius, GCornerMask corners) {
  (void)radius, (void)corners;
  CHECK(PBL_IF_COLOR_ELSE(true, false) || ctx->fill.argb == GColorBlack.argb || ctx->fill.argb == GColorWhite.argb, "a gray or color on black and white");
  if (PBL_IF_ROUND_ELSE(false, true) && r.origin.x == 0 && r.size.w < 20 && r.origin.y + r.size.h == PBL_DISPLAY_HEIGHT) s_ring = r.size.h * 100 / PBL_DISPLAY_HEIGHT;
  if (r.size.w == PBL_DISPLAY_WIDTH && r.size.h == PBL_DISPLAY_HEIGHT) s_ground = ctx->fill;
  for (int y = r.origin.y < 0 ? 0 : r.origin.y; y < r.origin.y + r.size.h && y < PBL_DISPLAY_HEIGHT; y++) {
    for (int x = r.origin.x < 0 ? 0 : r.origin.x; x < r.origin.x + r.size.w && x < PBL_DISPLAY_WIDTH; x++) set_pixel(x, y, ctx->fill);
  }
}

void graphics_fill_circle(GContext *ctx, GPoint c, uint16_t radius) {
  if (radius > 40) s_ground = ctx->fill;  // it grows into the new ground
  graphics_fill_rect(ctx, GRect(c.x - radius, c.y - radius, radius * 2, radius * 2), 0, GCornerNone);
}
void graphics_draw_line(GContext *ctx, GPoint from, GPoint to) { (void)ctx, (void)from, (void)to; }

void graphics_fill_radial(GContext *ctx, GRect rect, GOvalScaleMode mode, uint16_t thickness, int32_t from, int32_t to) {
  (void)ctx, (void)rect, (void)mode, (void)thickness;
  CHECK(from >= 0 && to >= from && to <= TRIG_MAX_ANGLE, "a ring from %d to %d", from, to);
  s_ring = (int)((int64_t)to * 100 / TRIG_MAX_ANGLE);
}

GBitmap *graphics_capture_frame_buffer(GContext *ctx) {
  CHECK(!ctx->captured, "captured the screen twice");
  ctx->captured = true;
  return &s_screen;
}

bool graphics_release_frame_buffer(GContext *ctx, GBitmap *screen) {
  CHECK(ctx->captured && screen == &s_screen, "released a screen that wasn't captured");
  ctx->captured = false;
  return true;
}

GBitmapDataRowInfo gbitmap_get_data_row_info(const GBitmap *bitmap, uint16_t y) {
  CHECK(y < PBL_DISPLAY_HEIGHT, "row %d", y);
  if (PBL_IF_ROUND_ELSE(false, true)) return (GBitmapDataRowInfo) { (uint8_t *)bitmap->pixels[y], 0, PBL_DISPLAY_WIDTH - 1 };
  double r = PBL_DISPLAY_WIDTH / 2.0, dy = y + 0.5 - r;
  int half = (int)sqrt(r * r - dy * dy);
  return (GBitmapDataRowInfo) { (uint8_t *)bitmap->pixels[y], (int16_t)(r - half), (int16_t)(r + half - 1) };
}

int32_t sin_lookup(int32_t angle) { return (int32_t)(sin(angle * 2 * M_PI / TRIG_MAX_ANGLE) * 0xffff); }
int32_t cos_lookup(int32_t angle) { return (int32_t)(cos(angle * 2 * M_PI / TRIG_MAX_ANGLE) * 0xffff); }

// ---- Windows and buttons -------------------------------------------------

struct Layer { LayerUpdateProc update; Layer *child; };
struct Window { WindowHandlers handlers; void (*click_config)(void *); Layer root; };
struct Click {
  ButtonId button;
  ClickHandler click, raw_down, raw_up;
  uint16_t interval;  // 0 if it doesn't repeat
  bool repeating, pressed;
  AppTimer *timer;
};
static Window *s_window;
static bool s_dirty;
static struct Click s_clicks[NUM_BUTTONS];
static const char *const BUTTONS[] = { "back", "up", "select", "down" };

Window *window_create(void) { return calloc(1, sizeof(Window)); }
void window_destroy(Window *window) { free(window); }
void window_set_window_handlers(Window *window, WindowHandlers handlers) { window->handlers = handlers; }
void window_set_click_config_provider(Window *window, void (*provider)(void *)) { window->click_config = provider; }
Layer *window_get_root_layer(const Window *window) { return (Layer *)&window->root; }

void window_stack_push(Window *window, bool animated) {
  (void)animated;
  s_window = window;
  if (window->handlers.load) window->handlers.load(window);
  window->click_config(NULL);
  s_dirty = true;
}

Window *window_stack_pop(bool animated) {
  (void)animated;
  Window *window = s_window;
  s_window = NULL;
  if (window && window->handlers.unload) window->handlers.unload(window);
  return window;
}

void window_stack_pop_all(bool animated) { window_stack_pop(animated); }
Layer *layer_create(GRect frame) { (void)frame; return calloc(1, sizeof(Layer)); }
void layer_destroy(Layer *layer) { free(layer); }
GRect layer_get_bounds(const Layer *layer) { (void)layer; return GRect(0, 0, PBL_DISPLAY_WIDTH, PBL_DISPLAY_HEIGHT); }
void layer_set_update_proc(Layer *layer, LayerUpdateProc proc) { layer->update = proc; }
void layer_add_child(Layer *parent, Layer *child) { parent->child = child; }
void layer_mark_dirty(Layer *layer) { (void)layer; s_dirty = true; }

static void draw(void) {
  if (!s_window) return;
  GContext ctx = { GColorBlack, GColorWhite, GColorBlack, false };
  Layer *layer = s_window->root.child;
  s_ring = -1;
  s_dirty = false;
  layer->update(layer, &ctx);
  CHECK(!ctx.captured, "kept the screen");
}

void window_single_click_subscribe(ButtonId button, ClickHandler handler) { s_clicks[button].click = handler; }

void window_single_repeating_click_subscribe(ButtonId button, uint16_t interval, ClickHandler handler) {
  s_clicks[button].click = handler;
  s_clicks[button].interval = interval;
}

void window_raw_click_subscribe(ButtonId button, ClickHandler down, ClickHandler up, void *context) {
  (void)context;
  s_clicks[button].raw_down = down;
  s_clicks[button].raw_up = up;
}

ButtonId click_recognizer_get_button_id(ClickRecognizerRef recognizer) { return recognizer->button; }
bool click_recognizer_is_repeating(ClickRecognizerRef recognizer) { return recognizer->repeating; }

static void repeat(void *context) {
  struct Click *c = context;
  c->repeating = true;
  c->timer = app_timer_register(c->interval, repeat, c);
  c->click(c, NULL);
}

// As in the firmware: a click that can repeat counts when the button goes down, and others when it comes up.
static void button(const char *name, bool down) {
  int i = 0;
  while (i < NUM_BUTTONS && strcmp(BUTTONS[i], name) != 0) i++;
  CHECK(i < NUM_BUTTONS, "no button %s", name);
  struct Click *c = &s_clicks[i];
  c->button = i;
  if (down) {
    c->pressed = true;
    c->repeating = false;
    if (c->raw_down) c->raw_down(c, NULL);
    if (c->interval) {
      c->timer = app_timer_register(400, repeat, c);
      c->click(c, NULL);
    }
  } else if (c->pressed) {
    c->pressed = false;
    if (c->timer) app_timer_cancel(c->timer);
    c->timer = NULL;
    if (c->raw_up) c->raw_up(c, NULL);
    if (!c->interval && c->click) c->click(c, NULL);
  }
}

// ---- The rest ------------------------------------------------------------

static void (*s_focus_changed)(bool);

void vibes_enqueue_custom_pattern(VibePattern pattern) {
  printf("vibe");
  for (uint32_t i = 0; i < pattern.num_segments; i++) printf(" %u", pattern.durations[i]);
  putchar('\n');
}
void light_enable_interaction(void) { puts("light"); }
void wakeup_cancel_all(void) { puts("wakeup 0"); }
int32_t wakeup_schedule(time_t at, int32_t cookie, bool notify) {
  (void)cookie, (void)notify;
  CHECK(at > host_time(NULL), "a wakeup in the past");
  printf("wakeup %ld\n", (long)at);
  return 1;
}
void exit_reason_set(AppExitReason reason) { (void)reason; }
void app_focus_service_subscribe(void (*handler)(bool)) { s_focus_changed = handler; }

static void run(uint64_t ms) {
  uint64_t end = s_now + ms;
  while (s_window) {
    if (s_dirty) draw();
    AppTimer *next = NULL;
    for (AppTimer *t = s_timers; t; t = t->next) {
      if (t->at <= end && (!next || t->at < next->at || (t->at == next->at && t->order < next->order))) next = t;
    }
    if (!next) break;
    if (next->at > s_now) s_now = next->at;
    unlink_timer(next);
    AppTimer fired = *next;
    free(next);
    fired.callback(fired.context);
  }
  s_now = end;
}

void app_event_loop(void) {
  static char line[8192];
  while (true) {
    if (s_window && s_dirty) draw();
    if (!s_window) {  // it closed itself
      printf("time %llu\n", (unsigned long long)s_now);
      break;
    }
    printf("ok %llu\n", (unsigned long long)s_now);
    fflush(stdout);
    if (!fgets(line, sizeof(line), stdin)) break;
    line[strcspn(line, "\n")] = '\0';
    char *arg = strchr(line, ' ');
    if (arg) *arg++ = '\0';
    if (!strcmp(line, "run")) run(strtoull(arg, NULL, 10));
    else if (!strcmp(line, "down")) button(arg, true);
    else if (!strcmp(line, "up")) button(arg, false);
    else if (!strcmp(line, "msg")) receive(arg);
    else if (!strcmp(line, "die")) s_die_after = atoi(arg);
    else if (!strcmp(line, "focus")) s_focus_changed(atoi(arg));
    else if (!strcmp(line, "connected")) {
      s_connected = atoi(arg);
      if (s_connection_changed) s_connection_changed(s_connected);
    } else if (!strcmp(line, "screen")) {
      char *text;
      size_t size;
      s_describe = open_memstream(&text, &size);
      draw();
      fclose(s_describe);
      s_describe = NULL;
      printf("screen %s", color_name(s_ground));
      if (top_inverted()) printf(", top inverted");
      if (s_ring >= 0) printf(", ring %d%%", s_ring);
      puts(text);
      free(text);
    } else if (!strcmp(line, "quit")) break;
    else CHECK(false, "no command %s", line);
  }
}

__attribute__((constructor)) static void start(void) {
  s_now = strtoull(getenv("WATCH_NOW"), NULL, 10);
  s_connected = atoi(getenv("WATCH_CONNECTED"));
  int file = open(getenv("WATCH_STORE"), O_RDWR | O_CREAT, 0600);
  CHECK(file >= 0 && ftruncate(file, KEYS * sizeof(Slot)) == 0, "no storage");
  s_store = mmap(NULL, KEYS * sizeof(Slot), PROT_READ | PROT_WRITE, MAP_SHARED, file, 0);
  close(file);
}

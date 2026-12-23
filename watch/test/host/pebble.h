// The part of the Pebble API that the app uses, for running it on a computer. See pebble.c.
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

time_t host_time(time_t *out);
#define time host_time
uint16_t time_ms(time_t *s, uint16_t *ms);
void clock_copy_time_string(char *out, uint8_t size);

// PBL_DISPLAY_WIDTH and PBL_DISPLAY_HEIGHT, and PBL_ROUND and PBL_BW if it is, come from host.py.
#ifdef PBL_ROUND
#define PBL_IF_ROUND_ELSE(yes, no) (yes)
#else
#define PBL_IF_ROUND_ELSE(yes, no) (no)
#endif
#ifdef PBL_BW
#define PBL_IF_BW_ELSE(yes, no) (yes)
#define PBL_IF_COLOR_ELSE(yes, no) (no)
#else
#define PBL_IF_BW_ELSE(yes, no) (no)
#define PBL_IF_COLOR_ELSE(yes, no) (yes)
#endif
#define ARRAY_LENGTH(a) (sizeof(a) / sizeof((a)[0]))

// Storage
#define PERSIST_DATA_MAX_LENGTH 256
int persist_write_data(uint32_t key, const void *data, size_t size);
int persist_read_data(uint32_t key, void *out, size_t size);
int persist_write_int(uint32_t key, int32_t value);
int32_t persist_read_int(uint32_t key);

// Timers
typedef struct AppTimer AppTimer;
typedef void (*AppTimerCallback)(void *);
AppTimer *app_timer_register(uint32_t ms, AppTimerCallback callback, void *context);
void app_timer_cancel(AppTimer *timer);

// Messages, laid out as they are on the watch
typedef enum { TUPLE_BYTE_ARRAY, TUPLE_CSTRING, TUPLE_UINT, TUPLE_INT } TupleType;
typedef struct __attribute__((packed)) {
  uint32_t key;
  uint8_t type;
  uint16_t length;
  union __attribute__((packed)) {
    uint8_t data[4];
    char cstring[4];
    uint8_t uint8;
    uint16_t uint16;
    uint32_t uint32;
    int8_t int8;
    int16_t int16;
    int32_t int32;
  } value[];
} Tuple;
typedef struct { uint8_t *data; size_t size, capacity; } DictionaryIterator;
typedef enum { APP_MSG_OK = 0, APP_MSG_BUSY = 64 } AppMessageResult;
Tuple *dict_find(const DictionaryIterator *iter, uint32_t key);
int dict_write_uint8(DictionaryIterator *iter, uint32_t key, uint8_t value);
int dict_write_uint32(DictionaryIterator *iter, uint32_t key, uint32_t value);
int dict_write_int32(DictionaryIterator *iter, uint32_t key, int32_t value);
int dict_write_cstring(DictionaryIterator *iter, uint32_t key, const char *value);
typedef void (*AppMessageInboxReceived)(DictionaryIterator *, void *);
void app_message_register_inbox_received(AppMessageInboxReceived handler);
void app_message_deregister_callbacks(void);
AppMessageResult app_message_open(uint32_t inbox, uint32_t outbox);
AppMessageResult app_message_outbox_begin(DictionaryIterator **iter);
AppMessageResult app_message_outbox_send(void);
typedef struct { void (*pebble_app_connection_handler)(bool); } ConnectionHandlers;
void connection_service_subscribe(ConnectionHandlers handlers);
void connection_service_unsubscribe(void);
bool connection_service_peek_pebble_app_connection(void);

// Drawing
typedef union { uint8_t argb; struct { uint8_t b : 2, g : 2, r : 2, a : 2; }; } GColor8;
typedef GColor8 GColor;
#define GColorBlack ((GColor8) { .argb = 0xC0 })
#define GColorDarkGray ((GColor8) { .argb = 0xD5 })
#define GColorLightGray ((GColor8) { .argb = 0xEA })
#define GColorRed ((GColor8) { .argb = 0xF0 })
#define GColorWhite ((GColor8) { .argb = 0xFF })
typedef struct { int16_t x, y; } GPoint;
typedef struct { int16_t w, h; } GSize;
typedef struct { GPoint origin; GSize size; } GRect;
typedef struct { int top; } GEdgeInsets;
#define GPoint(x, y) ((GPoint) { (int16_t)(x), (int16_t)(y) })
#define GRect(x, y, w, h) ((GRect) { { (int16_t)(x), (int16_t)(y) }, { (int16_t)(w), (int16_t)(h) } })
#define GEdgeInsets(all) ((GEdgeInsets) { all })
GRect grect_inset(GRect rect, GEdgeInsets by);
typedef struct GContext GContext;
typedef struct GBitmap GBitmap;
typedef struct { uint8_t *data; int16_t min_x, max_x; } GBitmapDataRowInfo;
typedef const char *GFont;
typedef enum { GTextOverflowModeTrailingEllipsis } GTextOverflowMode;
typedef enum { GTextAlignmentLeft, GTextAlignmentCenter } GTextAlignment;
typedef enum { GCornerNone } GCornerMask;
typedef enum { GOvalScaleModeFitCircle } GOvalScaleMode;
#define FONT_KEY_GOTHIC_18 "18"
#define FONT_KEY_GOTHIC_18_BOLD "18"
#define FONT_KEY_GOTHIC_24 "24"
#define FONT_KEY_GOTHIC_24_BOLD "24"
#define FONT_KEY_GOTHIC_28_BOLD "28"
#define FONT_KEY_BITHAM_30_BLACK "30"
#define FONT_KEY_BITHAM_34_MEDIUM_NUMBERS "34"
#define FONT_KEY_BITHAM_42_BOLD "42"
#define FONT_KEY_ROBOTO_BOLD_SUBSET_49 "49"
GFont fonts_get_system_font(const char *key);
GSize graphics_text_layout_get_content_size(const char *text, GFont font, GRect box, GTextOverflowMode overflow, GTextAlignment alignment);
void graphics_draw_text(GContext *ctx, const char *text, GFont font, GRect box, GTextOverflowMode overflow, GTextAlignment alignment, void *attributes);
void graphics_context_set_text_color(GContext *ctx, GColor color);
void graphics_context_set_fill_color(GContext *ctx, GColor color);
void graphics_context_set_stroke_color(GContext *ctx, GColor color);
void graphics_context_set_stroke_width(GContext *ctx, uint8_t width);
void graphics_fill_rect(GContext *ctx, GRect rect, uint16_t radius, GCornerMask corners);
void graphics_fill_circle(GContext *ctx, GPoint center, uint16_t radius);
void graphics_draw_line(GContext *ctx, GPoint from, GPoint to);
void graphics_fill_radial(GContext *ctx, GRect rect, GOvalScaleMode mode, uint16_t thickness, int32_t from, int32_t to);
GBitmap *graphics_capture_frame_buffer(GContext *ctx);
bool graphics_release_frame_buffer(GContext *ctx, GBitmap *screen);
GBitmapDataRowInfo gbitmap_get_data_row_info(const GBitmap *bitmap, uint16_t y);
#define TRIG_MAX_ANGLE 0x10000
int32_t sin_lookup(int32_t angle);
int32_t cos_lookup(int32_t angle);

// Windows and buttons
typedef struct Window Window;
typedef struct Layer Layer;
typedef void (*LayerUpdateProc)(Layer *, GContext *);
typedef struct { void (*load)(Window *), (*appear)(Window *), (*disappear)(Window *), (*unload)(Window *); } WindowHandlers;
Window *window_create(void);
void window_destroy(Window *window);
void window_set_window_handlers(Window *window, WindowHandlers handlers);
void window_set_click_config_provider(Window *window, void (*provider)(void *));
Layer *window_get_root_layer(const Window *window);
void window_stack_push(Window *window, bool animated);
Window *window_stack_pop(bool animated);
void window_stack_pop_all(bool animated);
Layer *layer_create(GRect frame);
void layer_destroy(Layer *layer);
GRect layer_get_bounds(const Layer *layer);
void layer_set_update_proc(Layer *layer, LayerUpdateProc proc);
void layer_add_child(Layer *parent, Layer *child);
void layer_mark_dirty(Layer *layer);
typedef enum { BUTTON_ID_BACK, BUTTON_ID_UP, BUTTON_ID_SELECT, BUTTON_ID_DOWN, NUM_BUTTONS } ButtonId;
typedef const struct Click *ClickRecognizerRef;
typedef void (*ClickHandler)(ClickRecognizerRef, void *);
void window_single_click_subscribe(ButtonId button, ClickHandler handler);
void window_single_repeating_click_subscribe(ButtonId button, uint16_t interval, ClickHandler handler);
void window_raw_click_subscribe(ButtonId button, ClickHandler down, ClickHandler up, void *context);
ButtonId click_recognizer_get_button_id(ClickRecognizerRef recognizer);
bool click_recognizer_is_repeating(ClickRecognizerRef recognizer);

// The rest
typedef struct { const uint32_t *durations; uint32_t num_segments; } VibePattern;
void vibes_enqueue_custom_pattern(VibePattern pattern);
void light_enable_interaction(void);
void wakeup_cancel_all(void);
int32_t wakeup_schedule(time_t at, int32_t cookie, bool notify_if_missed);
typedef enum { APP_EXIT_NOT_SPECIFIED, APP_EXIT_ACTION_PERFORMED_SUCCESSFULLY } AppExitReason;
void exit_reason_set(AppExitReason reason);
void app_focus_service_subscribe(void (*handler)(bool));
void app_event_loop(void);

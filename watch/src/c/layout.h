#pragma once
#include <pebble.h>

// Where everything goes, in pixels. On a round screen text is in the middle and progress is a ring.
// On a rectangular one text starts at the left, next to a bar for progress, and the icons are in a
// column by the buttons. main.c draws both from this.

typedef struct {
  const char *font;
  int y, height, width;
} TextStyle;

typedef struct {
  const char *font;
  int y, height;          // of the text
  int box_y, box_height;  // of the highlight
  int space;
  int below;              // how much lower the words after a weight are, or 0 if they are next to it
  const char *unit_font;  // for the word after a lone number, or NULL if it is the same
  int unit_y;
} TargetStyle;

typedef struct {
  const char *font;
  int y;                  // from where the clock is
  int minus, minus_y;     // the bar that stands for a minus sign
} ClockStyle;

// Styles in a list go from the largest to the smallest. The first that fits is used, or else the last.
#define STYLES 3

typedef struct {
  int left;               // where text starts, or 0 if it is centered
  int progress;           // width of the ring or the bar
  int select_x, up_down_x, up_down_y;  // the icons, with Up and Down this far from the middle
  int hold_radius;
  int square, square_gap;
  int late_label, late_clock;  // on black and white, how much of the top turns white once a rest is late
  const char *name_fonts[STYLES];
  int name_wraps;         // what a second line of a name adds, or 0 if there is only ever one
  ClockStyle clocks[2];
  int clock_width;
  TextStyle label, time, status;

  struct { int alone_y; TextStyle headline, detail; } idle;
  // `lower` is how far things move down to fill the screen when there is one less.
  struct { int name_y, name_width, target_width, lower; TargetStyle numbers[STYLES], words[STYLES]; TextStyle note; } ask;
  struct { int name_y, name_width, target_width, lower, squares_y; TargetStyle targets[STYLES]; } ready;
  struct { int clock_y, name_y, name_width, target_width, lower, squares_y; TargetStyle targets[STYLES]; TextStyle usual; } timed;
  struct { int clock_y, alone_y; TextStyle total; } cooldown;
} Layout;

#if defined(PBL_ROUND)  // 260 x 260

static const Layout LAYOUT = {
  .progress = 10,
  .select_x = 234, .up_down_x = 218, .up_down_y = 60,
  .hold_radius = 20,
  .square = 12, .square_gap = 7,
  .name_fonts = { FONT_KEY_GOTHIC_28_BOLD, FONT_KEY_GOTHIC_24_BOLD, FONT_KEY_GOTHIC_18_BOLD },
  .clocks = { { FONT_KEY_ROBOTO_BOLD_SUBSET_49, 0, 15, 33 } },
  .clock_width = 260,
  .label = { FONT_KEY_GOTHIC_24, 22, 30, 140 },
  .time = { FONT_KEY_GOTHIC_24, 204, 30, 120 },
  .status = { FONT_KEY_GOTHIC_18, 210, 22, 120 },
  .idle = { 111, { FONT_KEY_GOTHIC_28_BOLD, 93, 34, 220 }, { FONT_KEY_GOTHIC_24, 131, 30, 220 } },
  .ask = {
    .name_y = 64, .name_width = 152, .target_width = 186, .lower = 17,
    .numbers = { { FONT_KEY_BITHAM_42_BOLD, 103, 50, 108, 42, 10 } },
    .words = { { FONT_KEY_BITHAM_30_BLACK, 111, 40, 113, 34, 8 } },
    .note = { FONT_KEY_GOTHIC_24, 162, 30, 150 },
  },
  .ready = {
    .name_y = 67, .name_width = 152, .target_width = 186, .lower = 18, .squares_y = 171,
    .targets = { { FONT_KEY_BITHAM_30_BLACK, 114, 40, 116, 34, 8 }, { FONT_KEY_GOTHIC_28_BOLD, 114, 34, 117, 32, 6 } },
  },
  .timed = {
    .clock_y = 51, .name_y = 110, .name_width = 182, .target_width = 186, .lower = 11, .squares_y = 180,
    .targets = { { FONT_KEY_GOTHIC_24_BOLD, 139, 30, 143, 25, 6 } },
    .usual = { FONT_KEY_GOTHIC_18, 173, 22, 150 },
  },
  .cooldown = { 80, 98, { FONT_KEY_GOTHIC_24_BOLD, 141, 30, 182 } },
};

#elif PBL_DISPLAY_WIDTH >= 200  // 200 x 228

static const Layout LAYOUT = {
  .left = 20,
  .progress = 8,
  .select_x = 183, .up_down_x = 183, .up_down_y = 76,
  .hold_radius = 16,
  .square = 12, .square_gap = 6,
  .name_fonts = { FONT_KEY_GOTHIC_28_BOLD, FONT_KEY_GOTHIC_24_BOLD },
  .name_wraps = 20,
  .clocks = { { FONT_KEY_ROBOTO_BOLD_SUBSET_49, 0, 11, 33 } },
  .clock_width = 160,
  .label = { FONT_KEY_GOTHIC_24, 2, 30, 148 },
  .time = { FONT_KEY_GOTHIC_24, 198, 30, 148 },
  .status = { FONT_KEY_GOTHIC_18, 203, 22, 148 },
  .idle = { 94, { FONT_KEY_GOTHIC_28_BOLD, 78, 34, 176 }, { FONT_KEY_GOTHIC_24, 112, 60, 176 } },
  .ask = {
    .name_y = 30, .name_width = 146, .target_width = 148,
    .numbers = {
      { FONT_KEY_BITHAM_42_BOLD, 63, 50, 68, 42, 10, 0, FONT_KEY_GOTHIC_28_BOLD, 77 },
      { FONT_KEY_BITHAM_30_BLACK, 69, 40, 71, 34, 8 },
    },
    .words = { { FONT_KEY_BITHAM_30_BLACK, 67, 40, 69, 34, 8 }, { FONT_KEY_GOTHIC_28_BOLD, 69, 34, 72, 32, 6 } },
    .note = { FONT_KEY_GOTHIC_24, 114, 30, 148 },
  },
  .ready = {
    .name_y = 30, .name_width = 146, .target_width = 140, .squares_y = 156,
    .targets = {
      { FONT_KEY_BITHAM_42_BOLD, 59, 50, 64, 42, 10, 44, FONT_KEY_GOTHIC_28_BOLD, 73 },
      { FONT_KEY_BITHAM_30_BLACK, 65, 40, 67, 34, 8, 38 },
      { FONT_KEY_GOTHIC_28_BOLD, 67, 34, 70, 32, 6, 36 },
    },
  },
  .timed = {
    .clock_y = 24, .name_y = 84, .name_width = 146, .target_width = 148, .squares_y = 156,
    .targets = { { FONT_KEY_GOTHIC_28_BOLD, 115, 34, 118, 32, 6 } },
    .usual = { FONT_KEY_GOTHIC_18, 150, 22, 148 },
  },
  .cooldown = { 68, 80, { FONT_KEY_GOTHIC_28_BOLD, 128, 34, 176 } },
};

#else  // 144 x 168

static const Layout LAYOUT = {
  .left = 14,
  .progress = 6,
  .select_x = 130, .up_down_x = 130, .up_down_y = 52,
  .hold_radius = 16,
  .square = 9, .square_gap = 4,
  .late_label = 23, .late_clock = 63,
  .name_fonts = { FONT_KEY_GOTHIC_24_BOLD, FONT_KEY_GOTHIC_18_BOLD },
  .name_wraps = 12,
  .clocks = { { FONT_KEY_ROBOTO_BOLD_SUBSET_49, 0, 7, 33 }, { FONT_KEY_BITHAM_34_MEDIUM_NUMBERS, 9, 7, 19 } },
  .clock_width = 110,
  .label = { FONT_KEY_GOTHIC_18, -1, 22, 106 },
  .time = { FONT_KEY_GOTHIC_18, 143, 22, 106 },
  .status = { FONT_KEY_GOTHIC_18, 143, 22, 106 },
  .idle = { 54, { FONT_KEY_GOTHIC_24_BOLD, 54, 56, 126 }, { FONT_KEY_GOTHIC_18, 82, 44, 126 } },
  .ask = {
    .name_y = 17, .name_width = 106, .target_width = 106,
    .numbers = {
      { FONT_KEY_BITHAM_42_BOLD, 43, 50, 48, 42, 9, 0, FONT_KEY_GOTHIC_24_BOLD, 60 },
      { FONT_KEY_BITHAM_30_BLACK, 48, 40, 50, 34, 8 },
      { FONT_KEY_GOTHIC_28_BOLD, 50, 34, 53, 32, 6 },
    },
    .words = { { FONT_KEY_BITHAM_30_BLACK, 48, 40, 50, 34, 8 }, { FONT_KEY_GOTHIC_28_BOLD, 50, 34, 53, 32, 6 } },
    .note = { FONT_KEY_GOTHIC_18, 94, 22, 106 },
  },
  .ready = {
    .name_y = 17, .name_width = 106, .target_width = 106, .squares_y = 120,
    .targets = {
      { FONT_KEY_BITHAM_30_BLACK, 45, 40, 47, 34, 8, 33 },
      { FONT_KEY_GOTHIC_28_BOLD, 45, 34, 48, 32, 6, 32 },
    },
  },
  .timed = {
    .clock_y = 10, .name_y = 61, .name_width = 106, .target_width = 112, .squares_y = 117,
    .targets = { { FONT_KEY_GOTHIC_24_BOLD, 84, 30, 88, 25, 6 }, { FONT_KEY_GOTHIC_18_BOLD, 88, 22, 90, 20, 5 } },
    .usual = { FONT_KEY_GOTHIC_18, 110, 22, 106 },
  },
  .cooldown = { 46, 56, { FONT_KEY_GOTHIC_24_BOLD, 98, 30, 126 } },
};

#endif

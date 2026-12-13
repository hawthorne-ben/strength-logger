#pragma once
#include <pebble.h>

typedef void (*CommChangedHandler)(void);

void comm_init(CommChangedHandler on_changed);
void comm_deinit(void);
void comm_flush(void);  // send whatever the phone hasn't confirmed yet

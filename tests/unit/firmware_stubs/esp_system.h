#pragma once

#include "esp_ota_ops.h"

inline void esp_restart() { firmware_ota_stub::restart_calls++; }

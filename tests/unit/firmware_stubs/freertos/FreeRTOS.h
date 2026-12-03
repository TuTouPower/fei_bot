#pragma once

using portMUX_TYPE = int;
inline constexpr portMUX_TYPE portMUX_INITIALIZER_UNLOCKED = 0;
inline void taskENTER_CRITICAL(portMUX_TYPE *) {}
inline void taskEXIT_CRITICAL(portMUX_TYPE *) {}

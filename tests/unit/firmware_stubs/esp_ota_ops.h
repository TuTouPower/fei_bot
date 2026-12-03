#pragma once

#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

using esp_err_t = int;
inline constexpr esp_err_t ESP_OK = 0;
inline constexpr esp_err_t ESP_FAIL = -1;
inline constexpr esp_err_t ESP_ERR_OTA_BASE = 0x1500;
inline constexpr esp_err_t ESP_ERR_OTA_VALIDATE_FAILED = ESP_ERR_OTA_BASE + 0x03;
inline constexpr esp_err_t ESP_ERR_OTA_ROLLBACK_INVALID_STATE = ESP_ERR_OTA_BASE + 0x06;
inline constexpr std::size_t OTA_WITH_SEQUENTIAL_WRITES = 0xfffffffeU;

enum esp_partition_type_t { ESP_PARTITION_TYPE_APP = 0x00, ESP_PARTITION_TYPE_DATA = 0x01 };
enum esp_partition_subtype_t {
  ESP_PARTITION_SUBTYPE_APP_OTA_0 = 0x10,
  ESP_PARTITION_SUBTYPE_APP_OTA_1 = 0x11,
};

enum esp_ota_img_states_t {
  ESP_OTA_IMG_NEW = 0x0,
  ESP_OTA_IMG_PENDING_VERIFY = 0x1,
  ESP_OTA_IMG_VALID = 0x2,
  ESP_OTA_IMG_INVALID = 0x3,
  ESP_OTA_IMG_ABORTED = 0x4,
  ESP_OTA_IMG_UNDEFINED = 0xFFFFFFFF,
};

struct esp_partition_t {
  esp_partition_type_t type;
  esp_partition_subtype_t subtype;
  uint32_t address;
  uint32_t size;
  char label[17];
};

using esp_ota_handle_t = uint32_t;

namespace firmware_ota_stub {
inline esp_partition_t part0{ESP_PARTITION_TYPE_APP, ESP_PARTITION_SUBTYPE_APP_OTA_0, 0x10000,
                             0x300000, "app0"};
inline esp_partition_t part1{ESP_PARTITION_TYPE_APP, ESP_PARTITION_SUBTYPE_APP_OTA_1, 0x310000,
                             0x300000, "app1"};
inline int running_slot = 0;
inline int boot_slot = 0;
inline esp_ota_img_states_t states[2] = {ESP_OTA_IMG_VALID, ESP_OTA_IMG_UNDEFINED};
inline int last_invalid_slot = -1;
inline std::vector<uint8_t> written_image;
inline bool ota_open = false;
inline bool force_end_fail = false;
inline int mark_valid_calls = 0;
inline int mark_invalid_rollback_calls = 0;
inline int abort_calls = 0;
inline int restart_calls = 0;

inline void reset() {
  running_slot = 0;
  boot_slot = 0;
  states[0] = ESP_OTA_IMG_VALID;
  states[1] = ESP_OTA_IMG_UNDEFINED;
  last_invalid_slot = -1;
  written_image.clear();
  ota_open = false;
  force_end_fail = false;
  mark_valid_calls = 0;
  mark_invalid_rollback_calls = 0;
  abort_calls = 0;
  restart_calls = 0;
}
}  // namespace firmware_ota_stub

inline const esp_partition_t *esp_ota_get_running_partition() {
  return firmware_ota_stub::running_slot == 0 ? &firmware_ota_stub::part0
                                              : &firmware_ota_stub::part1;
}

inline const esp_partition_t *esp_ota_get_next_update_partition(const esp_partition_t *start_from) {
  const int cur =
      start_from ? (start_from->subtype == ESP_PARTITION_SUBTYPE_APP_OTA_0 ? 0 : 1)
                 : firmware_ota_stub::running_slot;
  return cur == 0 ? &firmware_ota_stub::part1 : &firmware_ota_stub::part0;
}

inline const esp_partition_t *esp_ota_get_last_invalid_partition() {
  if (firmware_ota_stub::last_invalid_slot == 0) return &firmware_ota_stub::part0;
  if (firmware_ota_stub::last_invalid_slot == 1) return &firmware_ota_stub::part1;
  return nullptr;
}

inline esp_err_t esp_ota_get_state_partition(const esp_partition_t *partition,
                                             esp_ota_img_states_t *out) {
  if (!partition || !out) return ESP_FAIL;
  const int slot = partition->subtype == ESP_PARTITION_SUBTYPE_APP_OTA_0 ? 0 : 1;
  *out = firmware_ota_stub::states[slot];
  return ESP_OK;
}

inline bool esp_ota_check_rollback_is_possible() {
  const int other = firmware_ota_stub::running_slot == 0 ? 1 : 0;
  return firmware_ota_stub::states[other] == ESP_OTA_IMG_VALID;
}

inline esp_err_t esp_ota_begin(const esp_partition_t *, std::size_t, esp_ota_handle_t *out) {
  if (firmware_ota_stub::states[firmware_ota_stub::running_slot] == ESP_OTA_IMG_PENDING_VERIFY) {
    return ESP_ERR_OTA_ROLLBACK_INVALID_STATE;
  }
  firmware_ota_stub::written_image.clear();
  firmware_ota_stub::ota_open = true;
  if (out) *out = 1;
  return ESP_OK;
}

inline esp_err_t esp_ota_write(esp_ota_handle_t, const void *data, std::size_t size) {
  if (!firmware_ota_stub::ota_open || !data) return ESP_FAIL;
  const auto *bytes = static_cast<const uint8_t *>(data);
  firmware_ota_stub::written_image.insert(firmware_ota_stub::written_image.end(), bytes, bytes + size);
  return ESP_OK;
}

inline esp_err_t esp_ota_end(esp_ota_handle_t) {
  if (!firmware_ota_stub::ota_open) return ESP_FAIL;
  firmware_ota_stub::ota_open = false;
  return firmware_ota_stub::force_end_fail ? ESP_ERR_OTA_VALIDATE_FAILED : ESP_OK;
}

inline esp_err_t esp_ota_abort(esp_ota_handle_t) {
  firmware_ota_stub::ota_open = false;
  firmware_ota_stub::abort_calls++;
  return ESP_OK;
}

inline esp_err_t esp_ota_set_boot_partition(const esp_partition_t *part) {
  if (!part) return ESP_FAIL;
  const int slot = part->subtype == ESP_PARTITION_SUBTYPE_APP_OTA_0 ? 0 : 1;
  firmware_ota_stub::boot_slot = slot;
  firmware_ota_stub::states[slot] = ESP_OTA_IMG_PENDING_VERIFY;
  return ESP_OK;
}

inline esp_err_t esp_ota_mark_app_valid_cancel_rollback() {
  firmware_ota_stub::states[firmware_ota_stub::running_slot] = ESP_OTA_IMG_VALID;
  firmware_ota_stub::mark_valid_calls++;
  return ESP_OK;
}

inline esp_err_t esp_ota_mark_app_invalid_rollback_and_reboot() {
  firmware_ota_stub::states[firmware_ota_stub::running_slot] = ESP_OTA_IMG_ABORTED;
  firmware_ota_stub::last_invalid_slot = firmware_ota_stub::running_slot;
  firmware_ota_stub::boot_slot = firmware_ota_stub::running_slot == 0 ? 1 : 0;
  firmware_ota_stub::mark_invalid_rollback_calls++;
  return ESP_OK;
}

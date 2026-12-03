#pragma once

#include <string>

namespace ps2::disc {

// Opens a CHD v5 disc image (.chd) directly with random-access LRU hunk decoding,
// avoiding unpacking multi-gigabyte ISOs on handheld storage.
bool open_chd(const std::string &path);

}  // namespace ps2::disc

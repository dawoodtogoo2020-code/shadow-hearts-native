#include "disc_chd.hpp"
#include "ps2/disc.hpp"
#include "ps2/os.hpp"
#include "chdunpack/codecs.hpp"

#include <algorithm>
#include <cctype>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace ps2::disc {

namespace {

constexpr std::size_t kCdRaw = 2352;
constexpr std::size_t kCdSubcode = 96;
constexpr std::size_t kCdFrame = kCdRaw + kCdSubcode;
constexpr std::size_t kCdPad = 4;
constexpr std::size_t kCacheSlots = 32;
constexpr std::size_t kReadAheadSlots = 4;
constexpr std::size_t kReadAheadBytes = 512u << 10;

enum : std::uint8_t { kTypeNone = 4, kTypeSelf = 5, kTypeParent = 6 };

std::uint64_t be(const std::uint8_t *p, int n) {
    std::uint64_t v = 0;
    for (int i = 0; i < n; ++i) v = (v << 8) | p[i];
    return v;
}

bool all_zero(const std::uint8_t *p, std::size_t n) {
    for (std::size_t i = 0; i < n; ++i)
        if (p[i]) return false;
    return true;
}

int seek64(std::FILE *f, std::uint64_t off) {
#ifdef _WIN32
    return _fseeki64(f, static_cast<long long>(off), SEEK_SET);
#else
    return fseeko(f, static_cast<off_t>(off), SEEK_SET);
#endif
}

struct ChdTrack {
    std::uint64_t number = 0, frames = 0, pregap = 0, start = 0;
    std::string kind, pgtype;
    bool is_data() const { return kind != "AUDIO"; }
};

struct ChdReaderState {
    std::FILE *file = nullptr;
    std::mutex lock;
    std::uint8_t codecs[4][4] = {};
    std::uint64_t logical = 0, map_offset = 0, meta_offset = 0, hunks = 0;
    std::uint32_t hunk_bytes = 0, unit_bytes = 0;
    bool compressed = false;
    bool cd = false;
    std::size_t frames_per_hunk = 0;
    std::vector<ChdTrack> tracks;
    ChdTrack data_track;
    std::uint64_t data_start_frame = 0;
    std::uint64_t iso_size = 0;

    std::vector<std::uint8_t> types;
    std::vector<std::uint32_t> lengths;
    std::vector<std::uint64_t> offsets;

    struct CacheSlot {
        std::size_t hunk = static_cast<std::size_t>(-1);
        std::uint64_t stamp = 0;
        std::vector<std::uint8_t> data;
    };
    CacheSlot cache[kCacheSlots];
    std::uint64_t clock = 0;
    std::vector<std::uint8_t> comp_buf;
    std::vector<std::uint8_t> tmp_buf;

    struct ReadAhead {
        std::uint64_t offset;
        std::size_t bytes;
        std::vector<std::uint8_t> data;
        bool ready = false;
    };
    std::mutex read_ahead_lock;
    std::condition_variable read_ahead_wake;
    std::deque<std::shared_ptr<ReadAhead>> read_ahead;
    bool stopping = false;
    std::thread worker;

    ~ChdReaderState() {
        if (worker.joinable()) {
            {
                std::lock_guard<std::mutex> guard(read_ahead_lock);
                stopping = true;
            }
            read_ahead_wake.notify_one();
            worker.join();
        }
        if (file) std::fclose(file);
    }

    void start_read_ahead() {
        worker = std::thread([this] {
            std::unique_lock<std::mutex> guard(read_ahead_lock);
            for (;;) {
                if (stopping) break;
                const auto pending = std::find_if(read_ahead.begin(), read_ahead.end(),
                                                  [](const auto &read) { return !read->ready; });
                if (pending == read_ahead.end()) {
                    read_ahead_wake.wait(guard);
                    continue;
                }
                const auto read = *pending;
                guard.unlock();
                read->data.resize(read->bytes);
                read->data.resize(read_bytes(read->offset, read->data.data(), read->bytes));
                guard.lock();
                read->ready = true;
            }
        });
    }

    auto find_read_ahead(std::uint64_t offset, std::size_t bytes) {
        return std::find_if(read_ahead.begin(), read_ahead.end(), [&](const auto &read) {
            return read->offset == offset && read->bytes == bytes;
        });
    }

    bool ready(std::uint64_t offset, std::size_t bytes) {
        if (!bytes || bytes > kReadAheadBytes || offset >= iso_size) return true;
        std::lock_guard<std::mutex> guard(read_ahead_lock);
        if (const auto it = find_read_ahead(offset, bytes); it != read_ahead.end()) return (*it)->ready;
        if (read_ahead.size() >= kReadAheadSlots) {
            const auto finished = std::find_if(read_ahead.begin(), read_ahead.end(),
                                               [](const auto &read) { return read->ready; });
            if (finished == read_ahead.end()) return true;
            read_ahead.erase(finished);
        }
        read_ahead.push_back(std::make_shared<ReadAhead>(ReadAhead{offset, bytes, {}, false}));
        read_ahead_wake.notify_one();
        return false;
    }

    std::size_t read(std::uint64_t offset, void *out, std::size_t bytes) {
        if (worker.joinable()) {
            std::lock_guard<std::mutex> guard(read_ahead_lock);
            if (const auto it = find_read_ahead(offset, bytes); it != read_ahead.end() && (*it)->ready) {
                const auto &data = (*it)->data;
                if (!data.empty()) std::memcpy(out, data.data(), data.size());
                return data.size();
            }
        }
        return read_bytes(offset, out, bytes);
    }

    std::size_t read_file_at(std::uint64_t off, void *dst, std::size_t n) {
        if (seek64(file, off) != 0) return 0;
        return std::fread(dst, 1, n, file);
    }

    std::size_t out_hunk_bytes() const { return cd ? frames_per_hunk * kCdRaw : hunk_bytes; }

    bool init(const std::string &path) {
        file = os::open(path, "rb");
        if (!file) return false;
        std::uint8_t head[124];
        if (read_file_at(0, head, 124) < 124) return false;
        if (std::memcmp(head, "MComprHD", 8) != 0) return false;
        if (be(head + 8, 4) != 124 || be(head + 12, 4) != 5) return false;
        for (int i = 0; i < 4; ++i) std::memcpy(codecs[i], head + 16 + 4 * i, 4);
        logical = be(head + 32, 8);
        map_offset = be(head + 40, 8);
        meta_offset = be(head + 48, 8);
        hunk_bytes = static_cast<std::uint32_t>(be(head + 56, 4));
        unit_bytes = static_cast<std::uint32_t>(be(head + 60, 4));
        if (!all_zero(head + 104, 20)) return false;
        if (hunk_bytes == 0 || unit_bytes == 0 || hunk_bytes % unit_bytes != 0) return false;
        hunks = (logical + hunk_bytes - 1) / hunk_bytes;
        compressed = !all_zero(codecs[0], 4);

        // Read track metadata if CD
        std::uint64_t off = meta_offset, start = 0;
        for (int seen = 0; off && seen < 10000; ++seen) {
            std::uint8_t h[16];
            if (read_file_at(off, h, 16) < 16) break;
            const std::uint64_t len = be(h + 5, 3), nxt = be(h + 8, 8);
            std::vector<std::uint8_t> data(len);
            if (len && read_file_at(off + 16, data.data(), len) != len) data.clear();
            if (std::memcmp(h, "CHT2", 4) == 0 || std::memcmp(h, "CHTR", 4) == 0) {
                std::string text(data.begin(), data.end());
                while (!text.empty() && (text.back() == '\0' || text.back() == '.' || text.back() == ' ' || text.back() == '\n'))
                    text.pop_back();
                std::map<std::string, std::string> fields;
                std::size_t i = 0;
                while (i < text.size()) {
                    while (i < text.size() && std::isspace(static_cast<unsigned char>(text[i]))) ++i;
                    std::size_t j = i;
                    while (j < text.size() && !std::isspace(static_cast<unsigned char>(text[j]))) ++j;
                    const std::string word = text.substr(i, j - i);
                    const std::size_t colon = word.find(':');
                    if (colon != std::string::npos) fields[word.substr(0, colon)] = word.substr(colon + 1);
                    i = j;
                }
                auto num = [&](const char *k) -> std::uint64_t {
                    auto it = fields.find(k);
                    return it == fields.end() ? 0 : std::strtoull(it->second.c_str(), nullptr, 10);
                };
                ChdTrack t;
                t.frames = num("FRAMES");
                t.number = num("TRACK");
                t.kind = fields.count("TYPE") ? fields["TYPE"] : "";
                t.pregap = num("PREGAP");
                t.pgtype = fields.count("PGTYPE") ? fields["PGTYPE"] : "";
                t.start = start;
                tracks.push_back(t);
                start += (t.frames + kCdPad - 1) / kCdPad * kCdPad;
            }
            off = nxt;
        }
        cd = !tracks.empty();
        if (cd) {
            if (unit_bytes != kCdFrame) return false;
            frames_per_hunk = hunk_bytes / kCdFrame;
            bool found = false;
            for (const auto &t : tracks) {
                if (t.is_data()) {
                    data_track = t;
                    const std::uint64_t skip = (t.pgtype == "V") ? t.pregap : 0;
                    data_start_frame = t.start + skip;
                    iso_size = (t.frames - skip) * kSector;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        } else {
            iso_size = logical;
        }

        // Read hunk map
        const std::size_t n = static_cast<std::size_t>(hunks);
        types.assign(n, 0);
        lengths.assign(n, 0);
        offsets.assign(n, 0);
        if (!compressed) {
            std::vector<std::uint8_t> raw(4 * n);
            if (n && read_file_at(map_offset, raw.data(), raw.size()) < raw.size()) return false;
            for (std::size_t i = 0; i < n; ++i) {
                types[i] = kTypeNone;
                lengths[i] = hunk_bytes;
                offsets[i] = be(raw.data() + 4 * i, 4) * hunk_bytes;
            }
        } else {
            std::uint8_t mh[16];
            if (read_file_at(map_offset, mh, 16) < 16) return false;
            const std::uint64_t mapbytes = be(mh, 4), first = be(mh + 4, 6);
            const int length_bits = mh[12], self_bits = mh[13];
            std::vector<std::uint8_t> blob(mapbytes);
            if (mapbytes && read_file_at(map_offset + 16, blob.data(), mapbytes) < mapbytes) return false;
            try {
                BitsMsb bits(blob.data(), blob.size());
                HuffTree tree(16, 8);
                tree.import_rle(bits);
                std::uint8_t lastcomp = 0;
                std::size_t rep = 0;
                for (std::size_t h = 0; h < n; ++h) {
                    if (rep) {
                        types[h] = lastcomp;
                        --rep;
                        continue;
                    }
                    const int v = tree.decode(bits);
                    if (v == 7) {
                        types[h] = lastcomp;
                        rep = 2 + static_cast<std::size_t>(tree.decode(bits));
                    } else if (v == 8) {
                        types[h] = lastcomp;
                        rep = 2 + 16 + (static_cast<std::size_t>(tree.decode(bits)) << 4);
                        rep += static_cast<std::size_t>(tree.decode(bits));
                    } else {
                        types[h] = lastcomp = static_cast<std::uint8_t>(v);
                    }
                }
                std::uint64_t cur = first, last_self = 0;
                for (std::size_t h = 0; h < n; ++h) {
                    const std::uint8_t t = types[h];
                    if (t <= 3) {
                        const std::uint32_t ln = bits.read(length_bits);
                        lengths[h] = ln;
                        offsets[h] = cur;
                        cur += ln;
                        bits.pos += 16;
                    } else if (t == kTypeNone) {
                        lengths[h] = hunk_bytes;
                        offsets[h] = cur;
                        cur += hunk_bytes;
                        bits.pos += 16;
                    } else if (t == kTypeSelf) {
                        last_self = bits.read(self_bits);
                        offsets[h] = last_self;
                    } else if (t == 9 || t == 10) {
                        if (t == 10) ++last_self;
                        types[h] = kTypeSelf;
                        offsets[h] = last_self;
                    } else {
                        return false;
                    }
                }
                if (bits.overflow()) return false;
            } catch (...) {
                return false;
            }
        }
        return true;
    }

    std::size_t codec_decode(const std::uint8_t *tag, const std::uint8_t *in, std::size_t n, std::uint8_t *out, std::size_t size) {
        if (!std::memcmp(tag, "zlib", 4)) return inflate_raw(in, n, out, size);
        if (!std::memcmp(tag, "lzma", 4)) return lzma_raw(in, n, out, size);
        if (!std::memcmp(tag, "zstd", 4)) return zstd_decode(in, n, out, size);
        if (!std::memcmp(tag, "huff", 4)) {
            BitsMsb bits(in, n);
            HuffTree hf(256, 16);
            hf.import_huffman(bits);
            hf.decode_bytes(in, n, bits.pos, out, size);
            return size;
        }
        if (!std::memcmp(tag, "flac", 4)) {
            if (n == 0 || (in[0] != 'L' && in[0] != 'B')) return 0;
            return flac_decode(in + 1, n - 1, size / 4, in[0] == 'B', out, size);
        }
        return 0;
    }

    void cut_frames(const std::uint8_t *src, std::uint8_t *out) {
        for (std::size_t f = 0; f < frames_per_hunk; ++f) std::memcpy(out + f * kCdRaw, src + f * kCdFrame, kCdRaw);
    }

    bool decode_hunk_into(std::size_t h, std::uint8_t *out, int depth = 0) {
        if (h >= hunks || depth > 8) return false;
        const std::size_t hs = out_hunk_bytes();
        const std::uint8_t t = types[h];
        if (t == kTypeSelf) {
            std::size_t target = static_cast<std::size_t>(offsets[h]);
            for (int hops = 0; hops < 64 && target < hunks && types[target] == kTypeSelf; ++hops)
                target = static_cast<std::size_t>(offsets[target]);
            return decode_hunk_into(target, out, depth + 1);
        }
        if (t == kTypeNone) {
            if (offsets[h] == 0) {
                std::memset(out, 0, hs);
                return true;
            }
            comp_buf.resize(hunk_bytes);
            if (read_file_at(offsets[h], comp_buf.data(), hunk_bytes) < hunk_bytes) return false;
            if (cd) cut_frames(comp_buf.data(), out);
            else std::memcpy(out, comp_buf.data(), hs);
            return true;
        }
        if (t > 3) return false;
        const std::uint8_t *tag = codecs[t];
        const std::size_t len = lengths[h];
        comp_buf.resize(len);
        if (len && read_file_at(offsets[h], comp_buf.data(), len) < len) return false;
        try {
            if (!std::memcmp(tag, "cdzl", 4) || !std::memcmp(tag, "cdlz", 4) || !std::memcmp(tag, "cdfl", 4) || !std::memcmp(tag, "cdzs", 4)) {
                if (!cd) return false;
                const std::size_t frames = frames_per_hunk, size = frames * kCdRaw;
                if (!std::memcmp(tag, "cdfl", 4)) {
                    flac_decode(comp_buf.data(), len, size / 4, true, out, size);
                    return true;
                }
                const std::size_t eccb = (frames + 7) / 8, cl = hunk_bytes < 65536 ? 2 : 3;
                if (len < eccb + cl) return false;
                const std::size_t baselen = static_cast<std::size_t>(be(comp_buf.data() + eccb, static_cast<int>(cl)));
                const std::size_t avail = len - eccb - cl;
                const char *name = !std::memcmp(tag, "cdzl", 4) ? "zlib" : !std::memcmp(tag, "cdlz", 4) ? "lzma" : "zstd";
                if (codec_decode(reinterpret_cast<const std::uint8_t *>(name), comp_buf.data() + eccb + cl, std::min(baselen, avail), out, size) != size)
                    return false;
                static const std::uint8_t sync[12] = {0, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 0};
                for (std::size_t f = 0; f < frames; ++f)
                    if (comp_buf[f >> 3] & (1u << (f & 7))) std::memcpy(out + f * kCdRaw, sync, 12);
                return true;
            }
            if (!cd) {
                return codec_decode(tag, comp_buf.data(), len, out, hunk_bytes) == hunk_bytes;
            } else {
                tmp_buf.resize(hunk_bytes);
                if (codec_decode(tag, comp_buf.data(), len, tmp_buf.data(), hunk_bytes) != hunk_bytes) return false;
                cut_frames(tmp_buf.data(), out);
                return true;
            }
        } catch (...) {
            return false;
        }
    }

    const std::uint8_t *get_hunk(std::size_t h) {
        for (auto &slot : cache) {
            if (slot.hunk == h) {
                slot.stamp = ++clock;
                return slot.data.data();
            }
        }
        CacheSlot *victim = &cache[0];
        for (auto &slot : cache)
            if (slot.stamp < victim->stamp) victim = &slot;
        victim->data.resize(out_hunk_bytes());
        if (!decode_hunk_into(h, victim->data.data())) {
            victim->hunk = static_cast<std::size_t>(-1);
            return nullptr;
        }
        victim->hunk = h;
        victim->stamp = ++clock;
        return victim->data.data();
    }

    std::size_t read_bytes(std::uint64_t offset, void *out, std::size_t bytes) {
        std::lock_guard<std::mutex> guard(lock);
        if (offset >= iso_size) return 0;
        const std::size_t to_read = static_cast<std::size_t>(std::min<std::uint64_t>(bytes, iso_size - offset));
        std::uint8_t *dst = static_cast<std::uint8_t *>(out);
        std::size_t done = 0;
        if (!cd) {
            while (done < to_read) {
                const std::uint64_t cur = offset + done;
                const std::size_t h = static_cast<std::size_t>(cur / hunk_bytes);
                const std::size_t in_h = static_cast<std::size_t>(cur % hunk_bytes);
                const std::size_t chunk = std::min(to_read - done, static_cast<std::size_t>(hunk_bytes - in_h));
                const std::uint8_t *src = get_hunk(h);
                if (!src) break;
                std::memcpy(dst + done, src + in_h, chunk);
                done += chunk;
            }
        } else {
            while (done < to_read) {
                const std::uint64_t cur = offset + done;
                const std::uint64_t sec = cur / kSector;
                const std::size_t in_sec = static_cast<std::size_t>(cur % kSector);
                const std::size_t chunk = std::min(to_read - done, kSector - in_sec);
                const std::uint64_t frame = data_start_frame + sec;
                const std::size_t h = static_cast<std::size_t>(frame / frames_per_hunk);
                const std::size_t in_h = static_cast<std::size_t>(frame % frames_per_hunk);
                const std::uint8_t *src = get_hunk(h);
                if (!src) break;
                const std::uint8_t *raw_sec = src + in_h * kCdRaw;
                const std::uint8_t *user = (data_track.kind == "MODE1" || data_track.kind == "MODE2_FORM1")
                                               ? raw_sec
                                               : ((data_track.kind == "MODE2" || data_track.kind == "MODE2_FORM_MIX")
                                                      ? raw_sec + 8
                                                      : (raw_sec[15] == 1 ? raw_sec + 16 : raw_sec + 24));
                std::memcpy(dst + done, user + in_sec, chunk);
                done += chunk;
            }
        }
        return done;
    }
};

}  // namespace

bool open_chd(const std::string &path) {
    if (path.size() < 4) return false;
    std::string ext = path.substr(path.size() - 4);
    for (char &c : ext) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    if (ext != ".chd") return false;
    auto state = std::make_shared<ChdReaderState>();
    if (!state->init(path)) return false;
    std::fprintf(stderr, "[disc] streaming CHD v5 directly: %s (%llu bytes, %s)\n",
                 path.c_str(), static_cast<unsigned long long>(state->iso_size), state->cd ? "CD" : "DVD");
    Probe probe;
    if (os::env("PS2_CHD_READ_AHEAD") == "1") {
        state->start_read_ahead();
        probe = [state](std::uint64_t offset, std::size_t bytes) { return state->ready(offset, bytes); };
    }
    return open(path, state->iso_size, [state](std::uint64_t offset, void *out, std::size_t bytes) {
        return state->read(offset, out, bytes);
    }, std::move(probe));
}

}  // namespace ps2::disc

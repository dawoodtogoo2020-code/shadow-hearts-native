#include "ps2/disc.hpp"
#include "ps2/generated.hpp"
#include "ps2/os.hpp"
#include "ps2/system.hpp"
#include "ps2/video.hpp"
#include "big_stack_thread.hpp"
#include "stretch.hpp"

#include <aaudio/AAudio.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <bit>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <filesystem>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <unistd.h>
#include <vector>

void register_generated_code();
void register_generated_vu();

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "ShadowHearts", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "ShadowHearts", __VA_ARGS__)

namespace {

using SteadyClock = std::chrono::steady_clock;

std::atomic<bool> g_started{false};
std::atomic<bool> g_stopping{false};
std::atomic<bool> g_paused{false};
std::atomic<int> g_fps_mode{0};  // 0=60Hz accurate, 1=Unlocked, 2=30Hz
std::atomic<std::uint32_t> g_pending_w{0};
std::atomic<std::uint32_t> g_pending_h{0};
std::atomic<bool> g_resize_pending{false};
std::atomic<double> g_measured_fps{0.0};
std::atomic<double> g_measured_peak_ms{0.0};

std::atomic<std::uint16_t> g_pad_buttons{0};
std::atomic<std::uint8_t> g_pad_lx{0x80};
std::atomic<std::uint8_t> g_pad_ly{0x80};
std::atomic<std::uint8_t> g_pad_rx{0x80};
std::atomic<std::uint8_t> g_pad_ry{0x80};

std::string g_last_error;
ANativeWindow *g_window = nullptr;
AAudioStream *g_audio_stream = nullptr;
std::unique_ptr<ps2sound::SoundPipe> g_sound_pipe;
SteadyClock::time_point g_t0;

std::thread g_render_thread;
std::thread g_log_thread;
std::unique_ptr<ps2::host::BigStackThread> g_emu_thread;

double elapsed_seconds() {
    return std::chrono::duration<double>(SteadyClock::now() - g_t0).count();
}

void start_log_redirect(const std::string &log_path) {
    static std::atomic<bool> redirected{false};
    if (redirected.exchange(true)) return;
    int fds[2];
    if (pipe(fds) != 0) return;
    dup2(fds[1], STDERR_FILENO);
    dup2(fds[1], STDOUT_FILENO);
    close(fds[1]);
    setvbuf(stderr, nullptr, _IOLBF, 0);
    setvbuf(stdout, nullptr, _IOLBF, 0);

    int read_fd = fds[0];
    g_log_thread = std::thread([read_fd, log_path]() {
        FILE *f = std::fopen(log_path.c_str(), "wb");
        char buf[2048];
        std::string line;
        for (;;) {
            ssize_t n = read(read_fd, buf, sizeof(buf));
            if (n <= 0) break;
            if (f) {
                std::fwrite(buf, 1, static_cast<std::size_t>(n), f);
                std::fflush(f);
            }
            for (ssize_t i = 0; i < n; ++i) {
                if (buf[i] == '\n') {
                    if (!line.empty()) LOGI("%s", line.c_str());
                    line.clear();
                } else if (buf[i] != '\r') {
                    line.push_back(buf[i]);
                    if (line.size() > 768) {
                        LOGI("%s", line.c_str());
                        line.clear();
                    }
                }
            }
        }
        if (!line.empty()) LOGI("%s", line.c_str());
        if (f) std::fclose(f);
        close(read_fd);
    });
    g_log_thread.detach();
}

void configure_pipeline_cache(const std::string &data_dir) {
    const std::string path = data_dir + "/pipelines.txt";
    // The Vulkan pipelines used from boot through the opening train battle, in first-use order.
    // The renderer appends keys it encounters later.
    if (std::FILE *file = std::fopen(path.c_str(), "wx")) {
        std::fputs("0000f802\n00087035\n0000f002\n00087835\n00097c35\n00037c35\n"
                   "00087315\n00087a35\n00097a35\n00037a35\n0040fa19\n"
                   "00087815\n00001815\n00002815\n00004815\n00087015\n00007015\n"
                   "00087115\n00087215\n00087235\n00097a15\n00037a15\n", file);
        std::fclose(file);
    }
    setenv("PS2_HW_PIPELINES", path.c_str(), 1);
}

aaudio_data_callback_result_t aaudio_callback(
    AAudioStream * /*stream*/, void * /*userData*/, void *audioData, int32_t numFrames) {
    auto *out = static_cast<std::int16_t *>(audioData);
    if (!g_sound_pipe || g_paused.load(std::memory_order_relaxed) || g_stopping.load(std::memory_order_relaxed)) {
        std::memset(out, 0, static_cast<std::size_t>(numFrames) * 2 * sizeof(std::int16_t));
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }
    g_sound_pipe->render(out, static_cast<std::size_t>(numFrames), elapsed_seconds(), nullptr);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void aaudio_error_callback(AAudioStream * /*stream*/, void * /*userData*/, aaudio_result_t error) {
    LOGE("AAudio stream error: %s", AAudio_convertResultToText(error));
}

bool start_audio(bool stable) {
    ps2sound::PipeConfig cfg;
    cfg.stretch = true;
    cfg.max_ratio = 5.0;
    cfg.target_ms = stable ? 100.0 : 65.0;
    cfg.pace_ms = 85.0;
    cfg.pace_stretch_ms = 130.0;
    cfg.restart_ms = stable ? 90.0 : 50.0;
    g_sound_pipe = std::make_unique<ps2sound::SoundPipe>(cfg);

    AAudioStreamBuilder *builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK || !builder) {
        LOGE("AAudio_createStreamBuilder failed");
        return false;
    }
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSampleRate(builder, ps2sound::kRate);
    AAudioStreamBuilder_setChannelCount(builder, 2);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setDataCallback(builder, aaudio_callback, nullptr);
    AAudioStreamBuilder_setErrorCallback(builder, aaudio_error_callback, nullptr);

    aaudio_result_t res = AAudioStreamBuilder_openStream(builder, &g_audio_stream);
    AAudioStreamBuilder_delete(builder);
    if (res != AAUDIO_OK || !g_audio_stream) {
        LOGE("AAudioStreamBuilder_openStream failed: %s", AAudio_convertResultToText(res));
        return false;
    }

    int32_t burst = AAudioStream_getFramesPerBurst(g_audio_stream);
    if (burst > 0) {
        AAudioStream_setBufferSizeInFrames(g_audio_stream, burst * (stable ? 4 : 3));
    }

    res = AAudioStream_requestStart(g_audio_stream);
    if (res != AAUDIO_OK) {
        LOGE("AAudioStream_requestStart failed: %s", AAudio_convertResultToText(res));
        AAudioStream_close(g_audio_stream);
        g_audio_stream = nullptr;
        return false;
    }

    ps2::set_audio_sink([](const std::int16_t *samples, std::size_t frames) {
        if (g_sound_pipe && !g_stopping.load(std::memory_order_relaxed)) {
            g_sound_pipe->push(samples, frames, elapsed_seconds());
        }
    });
    LOGI("AAudio started: %d Hz stereo, burst=%d", AAudioStream_getSampleRate(g_audio_stream), burst);
    return true;
}

void stop_audio() {
    ps2::set_audio_sink({});
    if (g_audio_stream) {
        AAudioStream_requestStop(g_audio_stream);
        AAudioStream_close(g_audio_stream);
        g_audio_stream = nullptr;
    }
}

void update_hor_plus_aspect(float aspect, bool hor_plus) {
    ps2::g_options.custom_aspect = aspect;
    ps2::g_options.widescreen = (aspect > 1.55f);
    if (hor_plus && aspect > 4.0f / 3.0f) {
        const float ratio = (4.0f / 3.0f) / aspect;
        const float clamped = std::clamp(ratio, 0.45f, 1.35f);
        ps2::g_aspect_hor_plus_bits.store(std::bit_cast<std::uint32_t>(clamped), std::memory_order_relaxed);
    } else {
        ps2::g_aspect_hor_plus_bits.store(0x3F800000u, std::memory_order_relaxed);
    }
}

void push_pad_state() {
    ps2::set_pad_buttons(g_pad_buttons.load(std::memory_order_relaxed), 0);
    ps2::set_pad_axis(0, g_pad_rx.load(std::memory_order_relaxed), 0);
    ps2::set_pad_axis(1, g_pad_ry.load(std::memory_order_relaxed), 0);
    ps2::set_pad_axis(2, g_pad_lx.load(std::memory_order_relaxed), 0);
    ps2::set_pad_axis(3, g_pad_ly.load(std::memory_order_relaxed), 0);
}

struct StartConfig {
    std::string disc_path;
    std::string data_dir;
    int scale = 1;
    float aspect = 4.0f / 3.0f;
    bool hor_plus = false;
    std::uint32_t video_opts = 4;  // Catmull-Rom + CAS Sharp
    int sharp_2d = 2;
    bool edge_clamp = true;
    int fps_mode = 0;
    bool stable_audio = false;
    bool hw_gs = false;
    bool fast_textures = false;
    bool tex_overrides = false;
    std::uint32_t width = 1240;
    std::uint32_t height = 1080;
};

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeStart(
    JNIEnv *env, jclass /*clazz*/,
    jstring jDiscPath, jstring jDataDir,
    jint scale, jfloat aspect, jboolean horPlus,
    jint videoOpts, jint sharp2d, jboolean edgeClamp,
    jint fpsMode, jboolean stableAudio, jboolean hwGs, jboolean fastTextures, jboolean texOverrides,
    jobject surface, jint width, jint height) {

    if (g_started.exchange(true)) {
        LOGI("nativeStart called while already started");
        return JNI_TRUE;
    }
    g_stopping.store(false);
    g_paused.store(false);
    g_measured_fps.store(0.0, std::memory_order_relaxed);
    g_measured_peak_ms.store(0.0, std::memory_order_relaxed);
    g_t0 = SteadyClock::now();

    const char *cDisc = env->GetStringUTFChars(jDiscPath, nullptr);
    const char *cData = env->GetStringUTFChars(jDataDir, nullptr);
    StartConfig cfg;
    cfg.disc_path = cDisc ? cDisc : "";
    cfg.data_dir = cData ? cData : "";
    cfg.scale = std::clamp<int>(scale, 1, 4);
    cfg.aspect = aspect;
    cfg.hor_plus = (horPlus == JNI_TRUE);
    cfg.video_opts = static_cast<std::uint32_t>(videoOpts);
    cfg.sharp_2d = std::clamp<int>(sharp2d, 0, 2);
    cfg.edge_clamp = (edgeClamp == JNI_TRUE);
    cfg.fps_mode = fpsMode;
    cfg.stable_audio = (stableAudio == JNI_TRUE);
    cfg.hw_gs = (hwGs == JNI_TRUE);
    cfg.fast_textures = (fastTextures == JNI_TRUE);
    cfg.tex_overrides = (texOverrides == JNI_TRUE);
    cfg.width = width > 0 ? static_cast<std::uint32_t>(width) : 1240u;
    cfg.height = height > 0 ? static_cast<std::uint32_t>(height) : 1080u;
    env->ReleaseStringUTFChars(jDiscPath, cDisc);
    env->ReleaseStringUTFChars(jDataDir, cData);

    std::error_code ec;
    std::filesystem::create_directories(cfg.data_dir, ec);
    start_log_redirect(cfg.data_dir + "/shadowhearts.log");

    LOGI("Shadow Hearts Native starting: disc=%s scale=%dx aspect=%.3f horPlus=%d fpsMode=%d hwGs=%d tex=%d size=%ux%u",
         cfg.disc_path.c_str(), cfg.scale, cfg.aspect, cfg.hor_plus ? 1 : 0, cfg.fps_mode,
         cfg.hw_gs ? 1 : 0, cfg.tex_overrides ? 1 : 0, cfg.width, cfg.height);

    g_window = ANativeWindow_fromSurface(env, surface);
    if (!g_window) {
        g_last_error = "ANativeWindow_fromSurface failed";
        LOGE("%s", g_last_error.c_str());
        g_started.store(false);
        return JNI_FALSE;
    }

    // Configure environment before ps2::read_switches() and ps2::init_graphics()
    setenv("PS2_GPU_BACKEND", "vulkan", 1);
    setenv("PS2_CHD_READ_AHEAD", "1", 1);
    // This Shadow Hearts VU1 entry differed from the interpreter's final MAC/status flags.
    setenv("PS2_VU1_INTERPRET_KEY", "89AFD9C283C79E7B", 1);
    setenv("PS2_GPU_SUBMIT_THREAD", "0", 1);  // Avoid Android Vulkan swapchain lock contention on Adreno
    setenv("PS2_GPU_TRUSTED", "1", 1);        // Strip Naga bounds checks in gs.wgsl per-pixel loop
    setenv("PS2_GPU_STRIPS", "2", 1);         // 16-thread strip workgroups (avoid Adreno register spill)
    setenv("PS2_FRAME_LATENCY", "3", 1);      // Triple-buffered queue cuts acquire wait to ~0.15ms
    setenv("PS2_SCALE", std::to_string(cfg.hw_gs ? 1 : cfg.scale).c_str(), 1);
    setenv("PS2_SHARP_2D", std::to_string(cfg.sharp_2d).c_str(), 1);
    setenv("PS2_SCALE_EDGES", cfg.edge_clamp ? "1" : "0", 1);
    setenv("PS2_GPU_HW", cfg.hw_gs ? "1" : "0", 1);
    if (cfg.hw_gs) {
        setenv("PS2_GPU_HW_SWITCH_MIN", "1", 1);
        setenv("PS2_GPU_HW_INDEP", "0", 1);
        setenv("PS2_GPU_HW_CACHE", "0", 1);
        setenv("PS2_GPU_HW_CAP_MB", "128", 1);
        setenv("PS2_GPU_HW_ROUND", "0", 1);
        setenv("PS2_GPU_HW_RELAX_MASK", "1", 1);
        setenv("PS2_GPU_HW_SHARE", "1", 1);
        setenv("PS2_GPU_HW_FILTER", cfg.fast_textures ? "nearest" : "original", 1);
        configure_pipeline_cache(cfg.data_dir);
    } else {
        unsetenv("PS2_GPU_HW_SWITCH_MIN");
        unsetenv("PS2_GPU_HW_INDEP");
        unsetenv("PS2_GPU_HW_CACHE");
        unsetenv("PS2_GPU_HW_CAP_MB");
        unsetenv("PS2_GPU_HW_ROUND");
        unsetenv("PS2_GPU_HW_RELAX_MASK");
        unsetenv("PS2_GPU_HW_SHARE");
        unsetenv("PS2_GPU_HW_FILTER");
        unsetenv("PS2_HW_PIPELINES");
    }
    setenv("PS2_RECORD", "0", 1);
    if (cfg.fps_mode == 1) {
        setenv("PS2_NO_LIMIT", "1", 1);
    } else {
        unsetenv("PS2_NO_LIMIT");
    }
    if (cfg.tex_overrides) {
        std::string tex_dir = cfg.data_dir + "/textures";
        std::filesystem::create_directories(tex_dir, ec);
        setenv("PS2_TEX_OVERRIDES", tex_dir.c_str(), 1);
    } else {
        unsetenv("PS2_TEX_OVERRIDES");
    }

    // Optional per-device tuning overrides from <dataDir>/switches.txt (KEY=VALUE per line)
    if (std::FILE *sf = std::fopen((cfg.data_dir + "/switches.txt").c_str(), "r")) {
        char line[256];
        while (std::fgets(line, sizeof(line), sf)) {
            char *s = line;
            while (*s == ' ' || *s == '\t') ++s;
            if (*s == '#' || *s == '\0' || *s == '\n' || *s == '\r') continue;
            char *eq = std::strchr(s, '=');
            if (!eq) continue;
            *eq = '\0';
            char *val = eq + 1;
            std::size_t vlen = std::strlen(val);
            while (vlen > 0 && (val[vlen - 1] == '\n' || val[vlen - 1] == '\r' || val[vlen - 1] == ' ')) val[--vlen] = '\0';
            if (vlen == 0) unsetenv(s);
            else setenv(s, val, 1);
            std::fprintf(stderr, "[switches] %s=%s\n", s, val);
        }
        std::fclose(sf);
    }

    if (const char *nl = std::getenv("PS2_NO_LIMIT"); nl && std::strcmp(nl, "1") == 0) {
        cfg.fps_mode = 1;
    }
    g_fps_mode.store(cfg.fps_mode);
    ps2::read_switches();

    ps2::g_options.pal = false;  // Shadow Hearts USA is NTSC
    ps2::g_options.rate_forced = true;
    ps2::g_options.disc_path = cfg.disc_path;
    ps2::g_options.memcard_path = cfg.data_dir + "/shadowhearts.ps2";
    ps2::g_options.quick_dir = cfg.data_dir;
    ps2::g_options.game_dir = cfg.data_dir;
    ps2::g_options.auto_record = false;
    update_hor_plus_aspect(cfg.aspect, cfg.hor_plus);

    if (!ps2::disc::open(cfg.disc_path)) {
        g_last_error = "Failed to open disc image: " + cfg.disc_path;
        LOGE("%s", g_last_error.c_str());
        ANativeWindow_release(g_window);
        g_window = nullptr;
        g_started.store(false);
        return JNI_FALSE;
    }

    std::string boot_program;
    std::vector<std::uint8_t> disc_elf;
    std::string why;
    if (!ps2::disc::read_boot_elf(boot_program, disc_elf, why)) {
        g_last_error = "Failed to read boot ELF from disc: " + why;
        LOGE("%s", g_last_error.c_str());
        ANativeWindow_release(g_window);
        g_window = nullptr;
        g_started.store(false);
        return JNI_FALSE;
    }
    LOGI("Boot ELF loaded from disc: %s (%zu bytes)", boot_program.c_str(), disc_elf.size());
    ps2::g_options.disc_program = true;
    ps2::g_options.program_path = boot_program;

    register_generated_code();
    register_generated_vu();
    start_audio(cfg.stable_audio);

    // Synchronize graphics init + surface attach on the dedicated render thread
    std::mutex init_mtx;
    std::condition_variable init_cv;
    bool init_done = false;
    bool init_ok = false;

    g_render_thread = std::thread([cfg, boot_program, elf = std::move(disc_elf), &init_mtx, &init_cv, &init_done, &init_ok]() mutable {
        ps2::init_graphics();
        ps2::set_video_options(cfg.video_opts);
        if (!cfg.hw_gs) ps2::set_video_scale(static_cast<std::uint32_t>(cfg.scale));

        ps2::WindowTarget target{};
        target.kind = ps2::WindowTarget::Android;
        target.surface = g_window;
        target.width = cfg.width;
        target.height = cfg.height;
        const bool attached = ps2::attach_window(target);
        if (!attached) {
            g_last_error = "Vulkan/WebGPU failed to attach to Android surface";
            LOGE("%s", g_last_error.c_str());
            {
                std::lock_guard<std::mutex> lk(init_mtx);
                init_ok = false;
                init_done = true;
            }
            init_cv.notify_one();
            return;
        }
        LOGI("WebGPU Vulkan surface attached (%ux%u)", cfg.width, cfg.height);

        ps2::start_render_thread();
        ps2::start_vu_thread();
        std::thread(ps2::run_vu_thread).detach();

        // Pace + vblank hook
        const bool log_performance = std::getenv("PS2_PRESENT_LOG") != nullptr;
        ps2::g_options.on_vblank = [log_performance, previous = SteadyClock::time_point{},
                                   window_start = SteadyClock::time_point{}, log_time = SteadyClock::now(),
                                   next_frame = SteadyClock::time_point{}, frames = 0u, peak_ms = 0.0]() mutable {
            push_pad_state();
            ps2::post_present();

            // Measure intervals between vblanks. Pausing to use the quick menu is not a gameplay hitch.
            if (g_paused.load(std::memory_order_relaxed)) {
                while (g_paused.load(std::memory_order_relaxed) && !g_stopping.load(std::memory_order_relaxed)) {
                    std::this_thread::sleep_for(std::chrono::milliseconds(16));
                }
                previous = {};
                next_frame = {};
            }
            if (g_stopping.load(std::memory_order_relaxed)) return;

            const auto now_tp = SteadyClock::now();
            if (previous == SteadyClock::time_point{}) {
                window_start = now_tp;
                frames = 0;
                peak_ms = 0.0;
            } else {
                ++frames;
                peak_ms = std::max(peak_ms, std::chrono::duration<double, std::milli>(now_tp - previous).count());
            }
            previous = now_tp;
            const double dt = std::chrono::duration<double>(now_tp - window_start).count();
            if (dt >= 0.5) {
                const double fps = static_cast<double>(frames) / dt;
                g_measured_fps.store(fps, std::memory_order_relaxed);
                g_measured_peak_ms.store(peak_ms, std::memory_order_relaxed);
                if (std::chrono::duration<double>(now_tp - log_time).count() >= 5.0) {
                    log_time = now_tp;
                    char summary[192];
                    std::snprintf(summary, sizeof summary, "[perf] %.1f vblanks/s | peak=%.1fms | frame=%llu | prims=%llu | gpu_busy=%.1fms | mode=%d",
                                  fps, peak_ms,
                                  static_cast<unsigned long long>(ps2::frames_run()),
                                  static_cast<unsigned long long>(ps2::primitives_drawn()),
                                  ps2::gpu_busy_ms(),
                                  g_fps_mode.load(std::memory_order_relaxed));
                    if (log_performance) {
                        std::fprintf(stderr, "%s\n", summary);
                        if (g_audio_stream && g_sound_pipe) {
                            const auto audio = g_sound_pipe->stats();
                            std::fprintf(stderr, "[audio] queue=%.0fms tempo=%.2f dry=%llu silence=%.0fms xruns=%d\n",
                                         g_sound_pipe->queued_ms(), g_sound_pipe->tempo(),
                                         static_cast<unsigned long long>(audio.dry), audio.silence * 1000.0 / ps2sound::kRate,
                                         AAudioStream_getXRunCount(g_audio_stream));
                        }
                    } else {
                        LOGI("%s", summary);
                    }
                }
                frames = 0;
                peak_ms = 0.0;
                window_start = now_tp;
            }

            if (g_sound_pipe) g_sound_pipe->frame(elapsed_seconds());
            const int mode = g_fps_mode.load(std::memory_order_relaxed);
            if (mode == 1) {
                next_frame = {};
                return;
            }

            const double target_hz = (mode == 2) ? 30.0 : 60.0;
            const double started = elapsed_seconds();
            double steer = 0.0;
            if (g_sound_pipe && mode == 0) {
                const double target_ms = g_sound_pipe->config().target_ms + 25.0;
                steer = std::clamp((g_sound_pipe->queued_ms() - target_ms) / target_ms * 0.02, -0.01, 0.01);
            }
            const auto period = std::chrono::duration_cast<SteadyClock::duration>(
                std::chrono::duration<double>((1.0 / target_hz) * (1.0 + steer)));
            const auto now = SteadyClock::now();
            if (next_frame.time_since_epoch().count() != 0 && now < next_frame + 2 * period) {
                next_frame += period;
                for (;;) {
                    const auto cur = SteadyClock::now();
                    if (cur >= next_frame || g_stopping.load(std::memory_order_relaxed)) break;
                    const double left_ms = std::chrono::duration<double, std::milli>(next_frame - cur).count();
                    if (left_ms > 2.0) {
                        std::this_thread::sleep_for(std::chrono::milliseconds(static_cast<int>(left_ms - 1.5)));
                    } else {
                        std::this_thread::yield();
                    }
                }
            } else {
                next_frame = now;
            }
            if (g_sound_pipe) {
                g_sound_pipe->note_wait(elapsed_seconds() - started);
            }
        };

        std::atomic<bool> emu_done{false};
        g_emu_thread = std::make_unique<ps2::host::BigStackThread>([boot_program, elf = std::move(elf), &emu_done]() mutable {
            std::uint32_t entry = 0;
            if (!ps2::load_elf(elf, entry)) {
                LOGE("ps2::load_elf failed");
                emu_done.store(true);
                ps2::wake_render_thread();
                return;
            }
            std::vector<std::uint8_t>().swap(elf);
            LOGI("Booting Shadow Hearts entry=0x%08X", entry);
            ps2::boot(entry, {boot_program});
            const int rc = ps2::run();
            LOGI("ps2::run exited rc=%d frames=%llu reason=%s",
                 rc, static_cast<unsigned long long>(ps2::frames_run()), ps2::halt_reason().c_str());
            ps2::flush_memory_card(true);
            emu_done.store(true);
            ps2::wake_render_thread();
        });

        {
            std::lock_guard<std::mutex> lk(init_mtx);
            init_ok = true;
            init_done = true;
        }
        init_cv.notify_one();

        const std::function<void(const std::uint32_t *, std::uint32_t, std::uint32_t)> no_copy;
        while (!emu_done.load() && !g_stopping.load()) {
            if (g_resize_pending.exchange(false)) {
                const auto rw = g_pending_w.load();
                const auto rh = g_pending_h.load();
                if (rw > 0 && rh > 0) {
                    LOGI("Resizing WebGPU surface to %ux%u", rw, rh);
                    ps2::resize_window(rw, rh);
                }
            }
            if (ps2::render_pending(true, no_copy, nullptr, 8.0) == ps2::Rendered::idle) {
                ps2::wait_render_work(4);
            }
        }
        if (g_emu_thread) {
            g_emu_thread->join();
            g_emu_thread.reset();
        }
        ps2::flush_memory_card(true);
        stop_audio();
        if (g_window) {
            ANativeWindow_release(g_window);
            g_window = nullptr;
        }
        g_started.store(false);
    });

    {
        std::unique_lock<std::mutex> lk(init_mtx);
        init_cv.wait(lk, [&] { return init_done; });
    }
    if (!init_ok) {
        if (g_render_thread.joinable()) g_render_thread.join();
        stop_audio();
        if (g_window) {
            ANativeWindow_release(g_window);
            g_window = nullptr;
        }
        g_started.store(false);
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeResize(JNIEnv * /*env*/, jclass /*clazz*/, jint width, jint height) {
    if (width > 0 && height > 0) {
        g_pending_w.store(static_cast<std::uint32_t>(width));
        g_pending_h.store(static_cast<std::uint32_t>(height));
        g_resize_pending.store(true);
        ps2::wake_render_thread();
    }
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeSetPad(
    JNIEnv * /*env*/, jclass /*clazz*/, jint buttons, jint lx, jint ly, jint rx, jint ry) {
    g_pad_buttons.store(static_cast<std::uint16_t>(buttons & 0xFFFF), std::memory_order_relaxed);
    g_pad_lx.store(static_cast<std::uint8_t>(std::clamp(lx, 0, 255)), std::memory_order_relaxed);
    g_pad_ly.store(static_cast<std::uint8_t>(std::clamp(ly, 0, 255)), std::memory_order_relaxed);
    g_pad_rx.store(static_cast<std::uint8_t>(std::clamp(rx, 0, 255)), std::memory_order_relaxed);
    g_pad_ry.store(static_cast<std::uint8_t>(std::clamp(ry, 0, 255)), std::memory_order_relaxed);
    push_pad_state();
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeSetPaused(JNIEnv * /*env*/, jclass /*clazz*/, jboolean paused) {
    const bool p = (paused == JNI_TRUE);
    g_paused.store(p, std::memory_order_relaxed);
    if (p) {
        ps2::flush_memory_card(true);
    }
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeSetVideoOptions(JNIEnv * /*env*/, jclass /*clazz*/, jint opts) {
    ps2::set_video_options(static_cast<std::uint32_t>(opts));
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeSetAspect(JNIEnv * /*env*/, jclass /*clazz*/, jfloat aspect, jboolean horPlus) {
    update_hor_plus_aspect(aspect, horPlus == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeSetFpsMode(JNIEnv * /*env*/, jclass /*clazz*/, jint mode) {
    g_fps_mode.store(mode, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeQuickSave(JNIEnv * /*env*/, jclass /*clazz*/) {
    ps2::quick_request(ps2::QuickKey::save);
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeQuickLoad(JNIEnv * /*env*/, jclass /*clazz*/) {
    ps2::quick_request(ps2::QuickKey::load);
}

JNIEXPORT jstring JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeGetStats(JNIEnv *env, jclass /*clazz*/) {
    const double fps = g_measured_fps.load(std::memory_order_relaxed);
    if (fps <= 0.0) return env->NewStringUTF("Measuring frame times...");
    char buf[80];
    std::snprintf(buf, sizeof(buf), "%.1f FPS  |  Peak %.1f ms", fps,
                  g_measured_peak_ms.load(std::memory_order_relaxed));
    return env->NewStringUTF(buf);
}

JNIEXPORT jstring JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeGetLastError(JNIEnv *env, jclass /*clazz*/) {
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT void JNICALL
Java_local_retroid_shadowhearts_NativeBridge_nativeStop(JNIEnv * /*env*/, jclass /*clazz*/) {
    if (!g_started.load()) return;
    LOGI("nativeStop requested");
    g_stopping.store(true);
    g_paused.store(false);
    ps2::halt("user exit");
    ps2::wake_render_thread();
    if (g_render_thread.joinable()) {
        g_render_thread.join();
    }
}

}  // extern "C"

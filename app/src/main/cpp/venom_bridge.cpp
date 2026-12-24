/* Android host harness for the upstream venom_esp32 engine @ 126445dc.
 *
 * Mirrors src/main.cpp setup()/loop() from upstream with the hardware seams
 * replaced: M5 display -> M5Canvas shim rasterising at native 1644x3840,
 * M5.Imu -> accelerometer samples pushed from Kotlin, M5.Mic -> raw 8kHz blocks
 * pushed from Kotlin, haptics -> event bits consumed by Kotlin, Preferences ->
 * a small blob file in app storage, LLM HTTP -> injected asynchronous transport.
 */
#include "venom_bridge.h"

#include <android/log.h>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>

#include "config.h"
#include "LLMClient.h"
#include "PhysiologySystem.h"
#include "RelationshipSystem.h"
#include "FluidSymbolSystem.h"
#include "RhythmDetector.h"
#include "ExpressionLayer.h"
#include "VoronoiSurface.h"
#include "SkeletonSystem.h"
#include "MetaballSystem.h"
#include "EyeSystem.h"
#include "TentacleRenderer.h"
#include "CreatureAI.h"
#include "Renderer.h"
#include "PreyBugSystem.h"
#include "PredatorSystem.h"
#include "ImpactPhysics.h"
#include "CrackSystem.h"
#include "DisplayGlitch.h"
#include "GlassBreach.h"
#include "TendrilBreakthrough.h"
#include "BreachBehavior.h"
#include "VenomStudentNet.h"

#define BLOG(...) __android_log_print(ANDROID_LOG_INFO, "venom", __VA_ARGS__)

static M5Canvas            s_canvas;
static PhysiologySystem    s_physiology;
static RelationshipSystem  s_relationship;
static FluidSymbolSystem   s_symbols;
static RhythmDetector      s_rhythm;
static LLMClient           s_llm;
static ExpressionLayer     s_expression;
static VoronoiSurface      s_voronoi;
static SkeletonSystem      s_skeleton;
static MetaballSystem      s_metaballs;
static EyeSystem           s_eye;
static TentacleRenderer    s_tentacles;
static CreatureAI          s_ai;
static Renderer            s_renderer;
static PreyBugSystem       s_bugs;
static PredatorSystem      s_predator;
static ImpactPhysics       s_impact;
static CrackSystem         s_cracks;
static DisplayGlitch       s_glitch;
static GlassBreach         s_breach;
static TendrilBreakthrough s_tendril;
static BreachBehavior      s_breach_behavior;

static bool s_inited = false;
static int s_events = 0;
static bool g_reset_motion_filters = false;
static bool g_btn_a_pulse = false; // one-shot parity with upstream BtnA for physiology/AI sensor hooks
static float s_fps = 30.0f;
static uint32_t s_last_micros = 0;

static std::atomic<float> g_ax{0.0f}, g_ay{1.0f}, g_az{0.0f};
static std::mutex g_audio_mutex;
static uint32_t g_audio_seq = 0;
static float g_audio_db = 32.0f;
static float g_audio_bands[5] = {0, 0, 0, 0, 0};
static float g_smoothed_db = 32.0f;
static float g_adaptive_noise = 0.030f;
static std::atomic<float> g_last_db{32.0f};

/* ----------------------------- persisted blob ----------------------------- */
struct SavedVenomState {
    uint32_t magic = 0x56454E32; // "VEN2"
    float phys_energy, phys_stress, phys_curiosity, phys_comfort, phys_attachment, phys_boredom;
    float drv_threat, drv_arousal, drv_curiosity, drv_comfort, drv_energy, drv_fatigue, drv_attachment, drv_habituation;
    float rel_trust, rel_resentment, rel_openness;
    float mem_gentle_ema, mem_rough_ema, mem_activity_ema;
};

static SavedVenomState s_last_saved_state;
static bool s_has_saved_state = false;
static unsigned long s_last_state_save_ms = 0;
static char s_files_dir[512] = "";

static std::string state_file_path()
{
    if (s_files_dir[0] == '\0') return std::string();
    return std::string(s_files_dir) + "/venom_state.bin";
}

static void loadVenomState()
{
    const std::string path = state_file_path();
    if (path.empty()) return;
    FILE *f = fopen(path.c_str(), "rb");
    if (!f) return;
    SavedVenomState s;
    const size_t len = fread(&s, 1, sizeof(s), f);
    fclose(f);
    if (len == sizeof(SavedVenomState) && s.magic == 0x56454E32) {
        s_physiology.setEnergy(s.phys_energy);
        s_physiology.setStress(s.phys_stress);
        s_physiology.setCuriosity(s.phys_curiosity);
        s_physiology.setComfort(s.phys_comfort);
        s_physiology.setAttachment(s.phys_attachment);
        s_physiology.setBoredom(s.phys_boredom);
        s_physiology.forceEmotionUpdate();

        DriveState &dr = s_ai.getNeuralCore().getMutableDrives();
        dr.threat = s.drv_threat;
        dr.arousal = s.drv_arousal;
        dr.curiosity = s.drv_curiosity;
        dr.comfort = s.drv_comfort;
        dr.energy = s.drv_energy;
        dr.fatigue = s.drv_fatigue;
        dr.attachment = s.drv_attachment;
        dr.habituation = s.drv_habituation;

        s_relationship.restoreState(s.rel_trust, s.rel_resentment, s.rel_openness);

        VenomLongTermMemory &mem = s_ai.getMutableStudentNet().getMutableMemory();
        mem.gentle_ema = s.mem_gentle_ema;
        mem.rough_ema = s.mem_rough_ema;
        mem.activity_ema = s.mem_activity_ema;

        s_last_saved_state = s;
        s_has_saved_state = true;
        BLOG("restored state energy=%.2f attach=%.2f trust=%.2f", s.phys_energy,
             s.phys_attachment, s.rel_trust);
    }
}

static void writeVenomState()
{
    const std::string path = state_file_path();
    if (path.empty()) return;

    const DriveState &dr = s_ai.getNeuralCore().getDrives();
    SavedVenomState cur;
    cur.phys_energy = s_physiology.getEnergy();
    cur.phys_stress = s_physiology.getStress();
    cur.phys_curiosity = s_physiology.getCuriosity();
    cur.phys_comfort = s_physiology.getComfort();
    cur.phys_attachment = s_physiology.getAttachment();
    cur.phys_boredom = s_physiology.getBoredom();
    cur.drv_threat = dr.threat;
    cur.drv_arousal = dr.arousal;
    cur.drv_curiosity = dr.curiosity;
    cur.drv_comfort = dr.comfort;
    cur.drv_energy = dr.energy;
    cur.drv_fatigue = dr.fatigue;
    cur.drv_attachment = dr.attachment;
    cur.drv_habituation = dr.habituation;
    cur.rel_trust = s_relationship.getTrust();
    cur.rel_resentment = s_relationship.getResentment();
    cur.rel_openness = s_relationship.getSocialOpenness();
    const VenomLongTermMemory &mem = s_ai.getStudentNet().getMemory();
    cur.mem_gentle_ema = mem.gentle_ema;
    cur.mem_rough_ema = mem.rough_ema;
    cur.mem_activity_ema = mem.activity_ema;

    FILE *f = fopen(path.c_str(), "wb");
    if (f) {
        fwrite(&cur, 1, sizeof(cur), f);
        fclose(f);
        s_last_saved_state = cur;
        s_has_saved_state = true;
    }
}

static void saveVenomStateIfNeeded()
{
    const unsigned long now = millis();
    if (now - s_last_state_save_ms < 90000UL) return;
    s_last_state_save_ms = now;
    if (s_has_saved_state) {
        const DriveState &dr = s_ai.getNeuralCore().getDrives();
        const float diff = std::fabs(s_physiology.getEnergy() - s_last_saved_state.phys_energy)
                         + std::fabs(s_physiology.getAttachment() - s_last_saved_state.phys_attachment)
                         + std::fabs(dr.attachment - s_last_saved_state.drv_attachment)
                         + std::fabs(dr.fatigue - s_last_saved_state.drv_fatigue)
                         + std::fabs(s_relationship.getTrust() - s_last_saved_state.rel_trust);
        if (diff < 0.02f) return;
    }
    writeVenomState();
}

/* ------------------------------ LLM transport ----------------------------- */
static int (*g_llm_transport)(const char *) = nullptr;
static bool llm_transport_adapter(const char *payload)
{
    if (!g_llm_transport) return false;
    return g_llm_transport(payload) != 0;
}
static bool g_llm_first_pulled = false;
static float g_llm_timer = 0.0f;
static char g_last_student_notes[160] = "";
static std::mutex g_llm_reply_mutex;
static bool g_llm_reply_ready = false;
static bool g_llm_reply_ok = false;
static std::string g_llm_reply_body;
static std::atomic<bool> g_llm_force_now{false};

/* --------------------------------- audio ---------------------------------- */
void venom_push_audio(const int16_t *samples, int count)
{
    if (!samples || count <= 0) return;
    if (count != 128) count = 128;
    int16_t mic_raw_buffer[128];
    memcpy(mic_raw_buffer, samples, 128 * sizeof(int16_t));

    int16_t min_v = 32767;
    int16_t max_v = -32768;
    int32_t sum_raw = 0;
    for (int i = 0; i < 128; ++i) {
        const int16_t val = mic_raw_buffer[i];
        if (val < min_v) min_v = val;
        if (val > max_v) max_v = val;
        sum_raw += val;
    }
    const float dc_mean = (float)sum_raw / 128.0f;
    const float peak_to_peak = (float)(max_v - min_v);
    float ac_sum_sq = 0.0f;
    int zero_crossings = 0;
    float prev_sample = 0.0f;
    for (int i = 0; i < 128; ++i) {
        const float ac_sample = ((float)mic_raw_buffer[i] - dc_mean) / 32768.0f;
        ac_sum_sq += ac_sample * ac_sample;
        if ((ac_sample > 0.002f && prev_sample < -0.002f) ||
            (ac_sample < -0.002f && prev_sample > 0.002f)) {
            zero_crossings++;
        }
        prev_sample = ac_sample;
    }
    const float ac_rms = std::sqrt(ac_sum_sq / 128.0f);
    const float p2p_ratio = peak_to_peak / 32768.0f;

    if (ac_rms < g_adaptive_noise) {
        g_adaptive_noise = g_adaptive_noise * 0.95f + ac_rms * 0.05f;
    } else {
        g_adaptive_noise = g_adaptive_noise * 0.998f + ac_rms * 0.002f;
    }
    if (g_adaptive_noise < 0.005f) g_adaptive_noise = 0.005f;
    if (g_adaptive_noise > 0.080f) g_adaptive_noise = 0.080f;

    const float net_rms = std::max(0.0f, ac_rms - g_adaptive_noise * 0.92f);
    float raw_db = 32.0f;
    if (p2p_ratio > 0.35f || net_rms > 0.12f) {
        const float blast = std::min(1.0f, (p2p_ratio - 0.35f) / 0.55f + (net_rms / 0.25f));
        raw_db = 80.0f + blast * 15.0f;
    } else if (net_rms > 0.003f) {
        const float log_val = 20.0f * std::log10(net_rms / 0.003f);
        raw_db = 38.0f + std::min(40.0f, log_val * 1.35f);
    } else {
        raw_db = 31.0f + (ac_rms / g_adaptive_noise) * 4.0f;
    }
    raw_db = std::max(30.0f, std::min(96.0f, raw_db));
    if (raw_db > g_smoothed_db) {
        g_smoothed_db = g_smoothed_db * 0.40f + raw_db * 0.60f;
    } else {
        g_smoothed_db = g_smoothed_db * 0.75f + raw_db * 0.25f;
    }

    static const float GOERTZEL_COEFF[5] = {
        1.990369f, 1.913886f, 1.213360f, -0.382683f, -1.662939f
    };
    float bands[5] = {0.0f, 0.0f, 0.0f, 0.0f, 0.0f};
    if (net_rms > 0.003f) {
        float ac_buf[128];
        for (int i = 0; i < 128; ++i) {
            ac_buf[i] = ((float)mic_raw_buffer[i] - dc_mean) / 32768.0f;
        }
        for (int b = 0; b < 5; ++b) {
            const float coeff = GOERTZEL_COEFF[b];
            float q1 = 0.0f, q2 = 0.0f;
            for (int i = 0; i < 128; ++i) {
                const float q0 = coeff * q1 - q2 + ac_buf[i];
                q2 = q1;
                q1 = q0;
            }
            const float p_sq = q1 * q1 + q2 * q2 - q1 * q2 * coeff;
            const float mag = std::sqrt(std::max(0.0f, p_sq)) / 128.0f;
            static const float BAND_GAIN[5] = {28.0f, 24.0f, 20.0f, 18.0f, 16.0f};
            float val = std::min(1.0f, mag * BAND_GAIN[b]);
            val *= (0.35f + (net_rms / (net_rms + 0.025f)) * 0.65f);
            bands[b] = std::min(1.0f, val);
        }
    }
    if (p2p_ratio > 0.35f) {
        bands[4] = std::min(1.0f, bands[4] + (p2p_ratio - 0.35f) * 2.0f);
    }

    {
        std::lock_guard<std::mutex> lock(g_audio_mutex);
        g_audio_db = g_smoothed_db;
        for (int i = 0; i < 5; ++i) g_audio_bands[i] = bands[i];
        g_audio_seq++;
    }
    g_last_db.store(g_smoothed_db);
}

/* --------------------------------- init ----------------------------------- */
/* Android viewport adaptation:
 *  - logical short side fixed at 258 units (was 240 -> symbiote ~7.5% smaller)
 *  - logical long side follows the actual display aspect ratio (grid-rounded)
 *  - framebuffer uses the real device pixel size, capped at ~6.5M pixels for
 *    CPU/thermal safety; GameView scales if a larger panel was capped.
 *  Ported 1:1 for Xperia 1 V (1644x3840 -> 258x603, 3.18 trace cells/px -> export step 3),
 *  RedMagic 12 Pro+ (~1216x2688 -> 258x570 -> export step 2), 720p devices step 1. */
static constexpr int VENOM_LOGICAL_SHORT_SIDE = 258;
static constexpr long long VENOM_MAX_RENDER_PIXELS = 6500000LL;

static void apply_viewport_dims(int width, int height)
{
    if (width < 1) width = 1;
    if (height < 1) height = 1;
    if (width >= height) {
        SCREEN_H = VENOM_LOGICAL_SHORT_SIDE; // 258 is divisible by GRID_SCALE
        int long_side = (int)lroundf((float)VENOM_LOGICAL_SHORT_SIDE * (float)width / (float)height);
        long_side = ((long_side + 1) / GRID_SCALE) * GRID_SCALE;
        SCREEN_W = std::max(GRID_SCALE * 20, long_side);
    } else {
        SCREEN_W = VENOM_LOGICAL_SHORT_SIDE;
        int long_side = (int)lroundf((float)VENOM_LOGICAL_SHORT_SIDE * (float)height / (float)width);
        long_side = ((long_side + 1) / GRID_SCALE) * GRID_SCALE;
        SCREEN_H = std::max(GRID_SCALE * 20, long_side);
    }
    GRID_W = (SCREEN_W + GRID_SCALE - 1) / GRID_SCALE;
    GRID_H = (SCREEN_H + GRID_SCALE - 1) / GRID_SCALE;

    const long long pixels = (long long)width * (long long)height;
    double scale = 1.0;
    if (pixels > VENOM_MAX_RENDER_PIXELS) {
        scale = std::sqrt((double)VENOM_MAX_RENDER_PIXELS / (double)pixels);
    }
    int dw = (int)lroundf((float)(width * scale));
    int dh = (int)lroundf((float)(height * scale));
    g_venom_device_w = std::max(1, std::min(dw, VENOM_MAX_DEVICE_DIM));
    g_venom_device_h = std::max(1, std::min(dh, VENOM_MAX_DEVICE_DIM));
}

static void initialize_subsystems(bool restore_saved_state)
{
    s_canvas.createSprite(SCREEN_W, SCREEN_H);
    s_physiology.init();
    s_relationship.init();
    s_symbols.init();
    s_rhythm.init();
    s_llm.init();
    s_expression.init();
    s_voronoi.init();
    s_skeleton.init();
    s_metaballs.init();
    s_eye.init();
    s_tentacles.init();
    s_ai.init();
    s_bugs.init();
    s_predator.init();
    s_llm.setTransport(g_llm_transport ? llm_transport_adapter : nullptr);
    if (restore_saved_state) loadVenomState();
    s_renderer.init(&s_canvas);

    s_impact.init();
    s_cracks.init();
    s_glitch.init();
    s_breach.init();
    s_tendril.init();
    s_breach_behavior.init();
}

void venom_set_viewport(int width, int height)
{
    if (width < 1 || height < 1) return;
    const int old_sw = SCREEN_W, old_sh = SCREEN_H;
    const int old_dw = g_venom_device_w, old_dh = g_venom_device_h;
    apply_viewport_dims(width, height);
    if (SCREEN_W == old_sw && SCREEN_H == old_sh &&
        g_venom_device_w == old_dw && g_venom_device_h == old_dh) {
        return;
    }
    if (!s_inited) return;

    /* Persist the symbiote's state, rebuild the world with the new viewport
     * dimensions and restore physiology/drives/relationship from the blob. */
    writeVenomState();
    s_inited = false;
    initialize_subsystems(true);
    s_events = 0;
    g_reset_motion_filters = true;
    g_btn_a_pulse = false;
    g_llm_force_now.store(false);
    s_last_micros = micros();
    s_inited = true;
    BLOG("viewport %dx%d -> %s: logical %dx%d, device %dx%d, scale %.3fx%.3f, exportStep=%d",
         width, height, SCREEN_W > SCREEN_H ? "landscape" : "portrait", SCREEN_W, SCREEN_H,
         s_canvas.deviceWidth(), s_canvas.deviceHeight(),
         (double)s_canvas.scaleX(), (double)s_canvas.scaleY(), s_canvas.desktopExportStep());
}

void venom_init(void)
{
    if (s_inited) return;
    initialize_subsystems(true);

    s_last_micros = micros();
    s_inited = true;
    BLOG("Venom engine ready: logical %dx%d, device %dx%d, scale %.3fx%.3f",
         SCREEN_W, SCREEN_H, s_canvas.deviceWidth(), s_canvas.deviceHeight(),
         (double)s_canvas.scaleX(), (double)s_canvas.scaleY());
}

void venom_shutdown(void)
{
    if (!s_inited) return;
    writeVenomState();
    s_inited = false;
}

/* ------------------------------ event mapping ----------------------------- */
static inline void ev(int bit) { s_events |= bit; }

/* ------------------------------- main tick -------------------------------- */
int venom_tick(float dt_in, float ax, float ay, float az)
{
    if (!s_inited) return 0;
    g_ax.store(ax);
    g_ay.store(ay);
    g_az.store(az);

    const uint32_t now_us = micros();
    float dt = dt_in;
    if (!(dt > 0.0f)) dt = (float)((uint32_t)(now_us - s_last_micros)) * 1e-6f;
    s_last_micros = now_us;
    if (dt > 0.1f) dt = 0.1f;
    if (dt < 0.001f) dt = 0.001f;
    s_fps = s_fps * 0.9f + (1.0f / dt) * 0.1f;
    const unsigned long now_ms = millis();

    /* 1. IMU low-pass, dead zone and upside-down detection (upstream main). */
    const float raw_ax = ax, raw_ay = ay, raw_az = az;
    static float imu_lpf_x = 0.0f, imu_lpf_y = DEFAULT_GRAVITY_Y, imu_lpf_z = 0.0f;
    if (g_reset_motion_filters) {
        imu_lpf_x = 0.0f; imu_lpf_y = DEFAULT_GRAVITY_Y; imu_lpf_z = 0.0f;
    }
    const float cur_gx = -raw_ax * 9.8f;
    const float cur_gy = raw_ay * 9.8f;
    imu_lpf_x = imu_lpf_x * 0.82f + cur_gx * 0.18f;
    imu_lpf_y = imu_lpf_y * 0.82f + cur_gy * 0.18f;
    imu_lpf_z = imu_lpf_z * 0.82f + raw_az * 0.18f;
    const float gx = (std::abs(imu_lpf_x) > 0.8f) ? (imu_lpf_x * 0.45f) : 0.0f;
    const float gy = (std::abs(imu_lpf_y) > 0.8f) ? (imu_lpf_y * 0.45f) : 0.0f;
    const bool is_upside_down = (imu_lpf_y < -3.5f);

    /* Derived acceleration values used by the shake / sling / tap detector. */
    static float dizzy_shake_meter = 0.0f;
    static unsigned long last_dizzy_trigger_ms = 0;
    static unsigned long last_sling_time_ms = 0;
    static unsigned long last_tap_pulse_ms = 0;
    static int tap_counter = 0;
    static float prev_raw_ax = 0.0f, prev_raw_ay = 0.0f, prev_raw_az = 0.0f;
    if (g_reset_motion_filters) {
        dizzy_shake_meter = 0.0f;
        last_dizzy_trigger_ms = 0;
        last_sling_time_ms = 0;
        last_tap_pulse_ms = 0;
        tap_counter = 0;
        // Seed with the current orientation's sample: zeroing them made the
        // first tick see a fake ~1g jerk and fire a phantom single-tap.
        prev_raw_ax = raw_ax;
        prev_raw_ay = raw_ay;
        prev_raw_az = raw_az;
    }

    const float acc_mag = std::sqrt(raw_ax * raw_ax + raw_ay * raw_ay + raw_az * raw_az);
    const float dynamic_g = std::max(0.0f, acc_mag - 1.0f);

    dizzy_shake_meter = std::max(0.0f, dizzy_shake_meter - dt * 0.85f);
    if (dynamic_g > 0.40f) {
        dizzy_shake_meter += dt * (2.0f + dynamic_g * 3.8f);
    }

    if (s_ai.getState() != STATE_SWING && s_ai.getState() != STATE_BAT_HANG) {
        if (dynamic_g > 0.70f && (now_ms - last_sling_time_ms > 350)) {
            last_sling_time_ms = now_ms;
            dizzy_shake_meter += 1.35f;
            tap_counter = 0;
            last_tap_pulse_ms = 0;
            float hx, hy;
            s_skeleton.getHeadPos(hx, hy);
            const SkeletonNode &head_node = s_skeleton.getNode(0);
            const bool on_bottom = (hy > (float)SCREEN_H - 26.0f || head_node.contact_bottom > 0.12f);
            const bool on_top = (hy < 26.0f || head_node.contact_top > 0.12f);
            const bool on_left = (hx < 26.0f || head_node.contact_left > 0.12f);
            const bool on_right = (hx > (float)SCREEN_W - 26.0f || head_node.contact_right > 0.12f);
            float dir_x = 0.0f, dir_y = 0.0f;
            if (std::abs(raw_ax) > 0.20f) dir_x = (raw_ax > 0.0f) ? 1.0f : -1.0f;
            if (std::abs(raw_ay) > 0.20f) dir_y = (raw_ay < 0.0f) ? 1.0f : -1.0f;
            if (on_bottom) {
                dir_y = -1.0f;
                if (dir_x == 0.0f) dir_x = (hx < SCREEN_W * 0.5f) ? 0.7f : -0.7f;
            } else if (on_top) {
                dir_y = 1.0f;
                if (dir_x == 0.0f) dir_x = (hx < SCREEN_W * 0.5f) ? 0.7f : -0.7f;
            } else if (on_left) {
                dir_x = 1.0f;
                if (dir_y == 0.0f) dir_y = -0.6f;
            } else if (on_right) {
                dir_x = -1.0f;
                if (dir_y == 0.0f) dir_y = -0.6f;
            }
            const float dir_len = std::sqrt(dir_x * dir_x + dir_y * dir_y);
            if (dir_len > 0.01f) {
                dir_x /= dir_len;
                dir_y /= dir_len;
            }
            float throw_speed = 190.0f + dynamic_g * 45.0f;
            if (throw_speed > 260.0f) throw_speed = 260.0f;
            s_skeleton.triggerSlingThrow(dir_x, dir_y, throw_speed);
            s_tentacles.setCreepMode(false);
            s_tentacles.reset();
            s_predator.cancelHunt(&s_skeleton, &s_bugs);
            s_ai.triggerStartle(1.5f);
            ev(VENOM_EV_SLING);
        }
    }

    if (dizzy_shake_meter >= 3.5f && (now_ms - last_dizzy_trigger_ms > 4500)) {
        last_dizzy_trigger_ms = now_ms;
        dizzy_shake_meter = 0.0f;
        float hx, hy;
        s_skeleton.getHeadPos(hx, hy);
        const float sym_x = std::max(25.0f, std::min((float)SCREEN_W - 35.0f, hx));
        const float sym_y = std::max(28.0f, std::min((float)SCREEN_H - 25.0f, hy - 18.0f));
        s_symbols.trigger("dizzy", sym_x, sym_y, hx, hy);
        s_skeleton.triggerLocalBleb(0, 1.6f);
        s_ai.triggerStartle(1.2f);
        ev(VENOM_EV_TICK);
        ev(VENOM_EV_DIZZY);
    }

    const float d_ax = raw_ax - prev_raw_ax;
    const float d_ay = raw_ay - prev_raw_ay;
    const float d_az = raw_az - prev_raw_az;
    prev_raw_ax = raw_ax;
    prev_raw_ay = raw_ay;
    prev_raw_az = raw_az;
    const float jerk_mag = std::sqrt(d_ax * d_ax + d_ay * d_ay + d_az * d_az);

    if (dynamic_g < 0.45f && jerk_mag > 0.14f && (now_ms - last_tap_pulse_ms > 60)) {
        if (now_ms - last_tap_pulse_ms > 1000) {
            tap_counter = 1;
        } else {
            tap_counter++;
        }
        last_tap_pulse_ms = now_ms;
        ev(VENOM_EV_TICK);
        if (tap_counter >= 3) {
            s_ai.handleMultiTapIrritate(s_symbols, s_expression, s_physiology, s_skeleton);
            tap_counter = 0;
        }
    }
    if (tap_counter > 0 && (now_ms - last_tap_pulse_ms > 520)) {
        if (tap_counter == 2) {
            s_ai.handleDoubleTap(s_symbols, s_expression, s_physiology, s_skeleton, s_tentacles);
        } else if (tap_counter == 1) {
            s_ai.handleSingleTap(s_symbols, s_expression, s_physiology);
        }
        tap_counter = 0;
    }

    /* 2. Audio analysis results arriving from the Kotlin microphone reader. */
    {
        uint32_t seq;
        float db;
        float bands[5];
        {
            std::lock_guard<std::mutex> lock(g_audio_mutex);
            seq = g_audio_seq;
            db = g_audio_db;
            for (int i = 0; i < 5; ++i) bands[i] = g_audio_bands[i];
        }
        static uint32_t seen = 0;
        if (g_reset_motion_filters) seen = seq; // ignore pre-rotation audio cadence
        if (seq != seen) {
            seen = seq;
            s_physiology.feedSpectrumBands(bands[0], bands[1], bands[2], bands[3], bands[4]);
            s_physiology.feedMicDecibels(db);
            s_rhythm.feedAudioBeat(bands[0] * 0.70f + bands[1] * 0.30f, bands[2], db,
                                   (unsigned long)now_ms);
        }
    }
    const float total_g_shake = std::max(0.0f, std::abs(raw_ax) + std::abs(raw_ay) +
                                                     std::abs(raw_az) - 1.0f);
    s_rhythm.update(dt, total_g_shake, s_physiology.getAudioHigh());

    /* 3. LLM (mother-planet) low-frequency consciousness request. */
    if (!g_llm_first_pulled && s_llm.hasTransport()) {
        g_llm_first_pulled = true;
        const float interval = s_llm.intervalFor(false);
        g_llm_timer = interval > 20.0f ? interval - 20.0f : 0.0f;
    }
    g_llm_timer += dt;
    const bool is_sleeping = s_ai.isSleeping();
    if (g_llm_force_now.exchange(false)) {
        /* Debug console "问模型一次": clear the throttle and run the normal
         * request path on this very frame. */
        s_llm.forceNextRequest();
        g_llm_timer = s_llm.intervalFor(is_sleeping);
    }
    if (g_llm_timer >= s_llm.intervalFor(is_sleeping)) {
        g_llm_timer = 0.0f;
        const VenomStudentOutput &stu_out = s_ai.getStudentNet().getLastOutput();
        char local_summary[32];
        if (stu_out.valid) {
            snprintf(local_summary, sizeof(local_summary), "%s/%s",
                     VENOM_EMOTION_NAMES[stu_out.emotion], VENOM_DESIRE_NAMES[stu_out.desire]);
        } else {
            strncpy(local_summary, is_sleeping ? "klyntar_dream" : "calm", sizeof(local_summary) - 1);
            local_summary[sizeof(local_summary) - 1] = '\0';
        }
        s_llm.requestConsciousnessUpdate(s_physiology.getEnergy(), s_physiology.getStress(),
                                         s_physiology.getCuriosity(), s_physiology.getComfort(),
                                         s_physiology.getAttachment(), s_ai.getStateName(),
                                         local_summary, is_sleeping);
    }
    {
        bool ready = false, ok = false;
        std::string body;
        {
            std::lock_guard<std::mutex> lock(g_llm_reply_mutex);
            ready = g_llm_reply_ready;
            ok = g_llm_reply_ok;
            body.swap(g_llm_reply_body);
            g_llm_reply_ready = false;
        }
        if (ready) {
            const bool llm_ok = s_llm.applyTransportReply(ok ? body.c_str() : nullptr);
            if (!llm_ok) {
                /* Network / DNS / parse failure: retry in 30 s instead of waiting
                 * for the normal 30-minute check. */
                g_llm_timer = s_llm.intervalFor(s_ai.isSleeping()) - 30.0f;
            }
        }
    }
    s_llm.update(dt);

    ConsciousnessStateV3 v3_state = s_llm.getLatestState();
    if (v3_state.has_new_update) {
        s_relationship.applyDeltas(v3_state.trust_delta, v3_state.resentment_delta,
                                   v3_state.social_openness);
    }
    int mon_id = -1;
    const char *mon_text = nullptr;
    if (s_ai.getMutableStudentNet().consumeMonologue(mon_id, mon_text)) {
        strncpy(g_last_student_notes, mon_text, sizeof(g_last_student_notes) - 1);
        g_last_student_notes[sizeof(g_last_student_notes) - 1] = '\0';
        v3_state.has_new_update = true;
    }
    if (g_last_student_notes[0] != '\0') {
        strncpy(v3_state.notes, g_last_student_notes, sizeof(v3_state.notes) - 1);
        v3_state.notes[sizeof(v3_state.notes) - 1] = '\0';
    }

    /* 4. Physiology / relationship / expression / symbols. */
    s_physiology.update(dt, total_g_shake, is_upside_down, g_btn_a_pulse);
    s_relationship.update(dt, total_g_shake, (s_physiology.getStress() < 0.2f));
    s_expression.update(dt, v3_state, s_physiology, s_relationship, s_rhythm, s_symbols,
                        s_skeleton, is_upside_down);
    s_symbols.update(dt);

    float hx, hy;
    s_skeleton.getHeadPos(hx, hy);
    s_symbols.wipePoints(hx, hy, 22.0f);

    if (s_rhythm.checkAndConsumeMusicNoteEvent() && !s_symbols.hasActiveSymbol() && !is_sleeping) {
        float sym_x = (hx < SCREEN_W * 0.5f) ? (hx + 30.0f + (rand() % 20)) : (hx - 30.0f - (rand() % 20));
        sym_x = std::max(25.0f, std::min((float)SCREEN_W - 25.0f, sym_x));
        float sym_y = (hy > 60.0f) ? (hy - 32.0f) : (hy + 28.0f);
        sym_y = std::max(22.0f, std::min((float)SCREEN_H - 22.0f, sym_y));
        const char *note_type = (rand() % 2 == 0) ? "music" : "music_double";
        s_symbols.trigger(note_type, sym_x, sym_y, hx, hy);
        s_skeleton.triggerLocalBleb(0, 1.4f);
        ev(VENOM_EV_TICK);
        ev(VENOM_EV_NOTE);
    }

    /* 5. Bugs, predator, AI. */
    s_bugs.update(dt, hx, hy);
    s_predator.update(dt, s_bugs, s_skeleton, s_physiology, s_metaballs, is_sleeping);
    static bool prev_swallow = false;
    if (g_reset_motion_filters) prev_swallow = false;
    const bool digesting = s_predator.isHunting() && s_predator.getCurrentPhase() == PHASE_DIGEST;
    if (digesting && !prev_swallow) ev(VENOM_EV_SWALLOW);
    prev_swallow = digesting;

    s_ai.updateSensors(raw_ax, raw_ay, raw_az, s_physiology, g_btn_a_pulse, &s_skeleton, &s_tentacles);
    g_btn_a_pulse = false;
    s_ai.update(dt, s_skeleton, s_metaballs, s_tentacles, s_physiology, s_relationship,
                s_expression, v3_state, &s_bugs, &s_symbols);

    float glass_hx, glass_hy;
    if (s_ai.checkAndConsumeGlassImpactEvent(glass_hx, glass_hy)) {
        ev(VENOM_EV_SPLAT);
        s_metaballs.triggerSpikeBurst(8, 1.5f);
    }

    s_impact.update(dt, s_skeleton, &s_metaballs);
    ImpactEvent hit_ev;
    if (s_impact.checkAndConsumeContactEvent(hit_ev)) {
        s_cracks.onImpact(hit_ev);
        s_glitch.trigger(hit_ev);
        s_breach.onImpact(hit_ev, s_cracks);
        s_breach_behavior.notifyImpact();
        ev(VENOM_EV_GLASS);
    }
    s_cracks.update(dt);
    s_glitch.update(dt);
    s_breach.update(dt);
    s_tendril.update(dt, s_skeleton, s_breach, s_ai.isStartled());
    s_breach_behavior.update(dt, s_ai, s_skeleton, s_cracks, s_breach, s_impact, s_tendril);

    /* 6. Skeleton physics. */
    float crawl_bx, crawl_by;
    s_ai.getCrawlBias(crawl_bx, crawl_by);
    float spec_bands[5];
    for (int b = 0; b < 5; ++b) spec_bands[b] = s_physiology.getSmoothedSpectrumBand(b);
    float dynamic_resp = s_ai.getRespiration();
    if (s_rhythm.isMusicPlaying() && !is_sleeping) {
        dynamic_resp += std::sin(s_rhythm.getBeatPhase() * 6.28318f) * 0.12f;
    }
    s_skeleton.update(dt, gx, gy, crawl_bx, crawl_by, s_physiology.getNeuroTension(),
                      s_physiology.getSpikeIntensity(), dynamic_resp, is_upside_down,
                      spec_bands, &s_ai.getMotorIntent(), &s_impact);

    float imp_spd, hit_x, hit_y;
    if (s_skeleton.checkAndConsumeImpactEvent(imp_spd, hit_x, hit_y)) {
        if (s_ai.getState() != STATE_SWING && s_ai.getState() != STATE_BAT_HANG) {
            ev(VENOM_EV_SPLAT);
            s_metaballs.triggerSpikeBurst(6, 1.35f);
            for (int k = 0; k < 3; ++k) {
                const float sp_vx = ((rand() % 80) - 40) * 0.08f;
                const float sp_vy = ((rand() % 80) - 40) * 0.08f;
                s_metaballs.spawnDroplet(hit_x + sp_vx * 2.0f, hit_y + sp_vy * 2.0f, sp_vx, sp_vy,
                                         2.5f, true);
            }
            ev(VENOM_EV_APP_IMPACT);
        }
    }

    /* 7. Voronoi / metaballs / tentacles / eyes. */
    float look_x, look_y;
    s_ai.getLookTarget(look_x, look_y);
    const bool is_stealth = (s_ai.getState() == STATE_PEEK || s_ai.getState() == STATE_CREEP);
    s_voronoi.update(dt, s_skeleton, s_physiology, look_x, look_y, is_sleeping, is_stealth);
    s_metaballs.update(dt, s_skeleton, gx, gy, s_physiology);
    float ball_x = -1.0f, ball_y = -1.0f, ball_r = 0.0f;
    if (s_ai.hasActiveBall()) s_ai.getBallPos(ball_x, ball_y, ball_r);
    s_metaballs.computeField(s_skeleton, s_physiology, s_symbols, gx, gy, ball_x, ball_y, ball_r);
    s_tentacles.update(dt, s_skeleton, s_physiology, is_upside_down, is_sleeping);
    s_eye.update(dt, s_skeleton, s_physiology, look_x, look_y, s_ai.isSleeping(), s_ai.isSleepPeeking());

    /* 8. Render. */
    saveVenomStateIfNeeded();
    s_renderer.render(s_skeleton, s_metaballs, s_eye, s_tentacles, s_ai, s_physiology, s_voronoi,
                      s_symbols, s_relationship, s_expression, v3_state, s_fps, &s_bugs, &s_predator);
    s_cracks.draw(s_canvas);
    s_tendril.drawBackground(s_canvas);
    s_breach.draw(s_canvas);
    s_tendril.drawForeground(s_canvas);
    s_glitch.apply(s_canvas);
    s_impact.drawDebug(s_canvas);
    s_breach_behavior.drawDebug(s_canvas);

    {
        static int dbg_frames = 0;
        if (g_reset_motion_filters) dbg_frames = 0;
        if (++dbg_frames >= 180) {
            dbg_frames = 0;
            float dbg_hx, dbg_hy, dbg_cx, dbg_cy;
            s_skeleton.getHeadPos(dbg_hx, dbg_hy);
            s_skeleton.getCenterPos(dbg_cx, dbg_cy);
            BLOG("dbg state=%s head=(%.1f,%.1f) center=(%.1f,%.1f) acc=(%.2f,%.2f,%.2f) g=(%.1f,%.1f) fps=%.1f",
                 s_ai.getStateName(), dbg_hx, dbg_hy, dbg_cx, dbg_cy, ax, ay, az, gx, gy, s_fps);
        }
    }

    g_reset_motion_filters = false;
    const int ret = s_events;
    s_events = 0;
    return ret;
}

/* --------------------------------- input ---------------------------------- */
void venom_tap_at(float, float, int count)
{
    if (!s_inited) return;
    if (count == 2) {
        s_ai.handleDoubleTap(s_symbols, s_expression, s_physiology, s_skeleton, s_tentacles);
    } else if (count >= 3) {
        s_ai.handleMultiTapIrritate(s_symbols, s_expression, s_physiology, s_skeleton);
    } else {
        s_ai.handleSingleTap(s_symbols, s_expression, s_physiology);
    }
    ev(VENOM_EV_TICK);
}

void venom_toggle_hud_and_repair(void)
{
    if (!s_inited) return;
    s_renderer.toggleHUD();
    s_cracks.reset();
    s_breach.reset();
    s_glitch.reset();
    s_tendril.reset();
    s_breach_behavior.reset();
    s_impact.reset();
    ev(VENOM_EV_TICK);
}

int venom_hud_mode(void) { return s_renderer.getHUDMode(); }
void venom_next_theme(void) { s_renderer.nextTheme(); }
int venom_theme(void) { return (int)s_renderer.getTheme(); }
void venom_set_theme(int theme)
{
    if (!s_inited) return;
    if (theme < 0) theme = 0;
    if (theme >= (int)THEME_COUNT) theme = (int)THEME_COUNT - 1;
    s_renderer.setTheme((BackgroundTheme)theme);
}

void venom_trigger_impact_test(void)
{
    if (!s_inited) return;
    s_ai.triggerJolt(s_skeleton, s_metaballs, 1.2f);
    s_ai.triggerAgitationStimulus(s_physiology, s_skeleton, s_tentacles);
    g_btn_a_pulse = true;
    ev(VENOM_EV_JOLT_DOUBLE);
    float cx, cy;
    s_skeleton.getCenterPos(cx, cy);
    const float target_x = SCREEN_W * 0.5f;
    const float target_y = SCREEN_H * 0.16f;
    s_impact.trigger(target_x - cx, target_y - cy, target_x, target_y, 1.4f);
}

void venom_demo(const char *action)
{
    if (!s_inited || !action) return;
    s_ai.requestDemoAction(String(action), s_skeleton, s_tentacles, s_physiology, s_expression);
}

void venom_spawn_bug(void)
{
    if (s_inited) s_bugs.spawnBugImmediate();
}

void venom_emit_symbol(const char *type)
{
    if (!s_inited || !type) return;
    float hx, hy;
    s_skeleton.getHeadPos(hx, hy);
    float tx = std::max(45.0f, std::min((float)SCREEN_W - 45.0f, hx));
    float ty = std::max(45.0f, std::min((float)SCREEN_H - 45.0f, hy - 50.0f));
    s_symbols.trigger(String(type), tx, ty, hx, hy);
    BLOG("emit symbol type=%s at=(%.1f,%.1f)", type, tx, ty);
    s_skeleton.triggerLocalBleb(0, 1.4f);
    ev(VENOM_EV_NOTE);
}

void venom_feed_echo(const char *text)
{
    if (!text) return;
    /* Same shape the model reply uses, so the normal consciousness pipeline
     * (relationship deltas, renderer mind-echo) consumes it unchanged. */
    std::string body = "{\"notes\":\"";
    for (const char *c = text; *c && body.size() < 600; ++c) {
        if (*c == '"' || *c == '\\') body += '\\';
        if (*c == '\n' || *c == '\r') continue;
        body += *c;
    }
    body += "\"}";
    venom_llm_apply_reply(body.c_str());
}

void venom_hunt(int action)
{
    if (!s_inited) return;
    if (!s_bugs.hasActiveBug()) s_bugs.spawnBugImmediate();
    HuntAction kind = HUNT_TONGUE;
    if (action == 1) kind = HUNT_TENTACLE;
    else if (action == 2) kind = HUNT_MUCUS;
    s_predator.cancelHunt(&s_skeleton, &s_bugs);
    s_predator.forceHunt(kind, s_bugs, s_skeleton);
}

void venom_llm_request_now(void)
{
    g_llm_force_now.store(true);
}

void venom_stim_contact(void)
{
    if (!s_inited) return;
    s_ai.triggerJolt(s_skeleton, s_metaballs, 1.2f);
    ev(VENOM_EV_JOLT_DOUBLE);
}

const uint16_t *venom_frame_buffer(void)
{
    return s_canvas.getBuffer();
}
int venom_frame_width(void) { return s_canvas.deviceWidth(); }
int venom_frame_height(void) { return s_canvas.deviceHeight(); }
int venom_logical_width(void) { return SCREEN_W; }
int venom_logical_height(void) { return SCREEN_H; }
int venom_export_step(void) { return s_canvas.desktopExportStep(); }

/* Desktop-pet: export only the traced bright body/outline as opaque ARGB. */
int venom_export_argb(uint32_t *out, int strideWords)
{
    if (!s_inited || !out) return 0;
    s_canvas.exportSilhouetteArgb(out, strideWords);
    return 1;
}

int venom_export_argb_half(uint32_t *out, int strideWords)
{
    if (!s_inited || !out) return 0;
    s_canvas.exportSilhouetteArgbHalf(out, strideWords);
    return 1;
}

int venom_export_argb_third(uint32_t *out, int strideWords)
{
    if (!s_inited || !out) return 0;
    s_canvas.exportSilhouetteArgbThird(out, strideWords);
    return 1;
}

/* Desktop-pet: tight device-pixel box around the skeleton body for the tiny
 * touchable overlay window. Returns 0 when the body is completely off-screen. */
int venom_touch_bbox(int *left, int *top, int *right, int *bottom)
{
    if (!left || !top || !right || !bottom) return 0;
    *left = *top = *right = *bottom = 0;
    if (!s_inited) return 0;
    int l = 0, t = 0, r = 0, b = 0;
    if (!s_canvas.silhouetteBBox(&l, &t, &r, &b)) return 0;
    *left = l; *top = t; *right = r; *bottom = b;
    return 1;
}

int venom_hit_test(int deviceX, int deviceY)
{
    if (!s_inited) return 0;
    return s_canvas.hitSilhouette(deviceX, deviceY) ? 1 : 0;
}

void venom_set_files_dir(const char *dir)
{
    if (!dir) {
        s_files_dir[0] = '\0';
        return;
    }
    strncpy(s_files_dir, dir, sizeof(s_files_dir) - 1);
    s_files_dir[sizeof(s_files_dir) - 1] = '\0';
}

void venom_set_llm_transport(int (*transport)(const char *payload))
{
    g_llm_transport = transport;
    s_llm.setTransport(transport ? llm_transport_adapter : nullptr);
}

void venom_llm_apply_reply(const char *content_json_or_null)
{
    std::lock_guard<std::mutex> lock(g_llm_reply_mutex);
    g_llm_reply_ready = true;
    g_llm_reply_ok = content_json_or_null != nullptr;
    g_llm_reply_body = content_json_or_null ? content_json_or_null : "";
}

/* ------------------------------- diagnostics ------------------------------ */
float venom_energy(void) { return s_physiology.getEnergy(); }
const char *venom_state_name(void) { return s_ai.getStateName(); }
int venom_sleeping(void) { return s_ai.isSleeping() ? 1 : 0; }
int venom_student_emotion(void)
{
    const VenomStudentOutput &o = s_ai.getStudentNet().getLastOutput();
    return (int)o.emotion;
}
int venom_student_desire(void)
{
    const VenomStudentOutput &o = s_ai.getStudentNet().getLastOutput();
    return (int)o.desire;
}
int venom_student_behavior(void)
{
    const VenomStudentOutput &o = s_ai.getStudentNet().getLastOutput();
    return (int)o.behavior;
}
const char *venom_llm_notes(void) { return s_llm.getLatestNotes(); }
int venom_fps_milli(void) { return (int)(s_fps * 1000.0f); }
int venom_audio_level_milli(void) { return (int)(g_last_db.load() * 1000.0f); }

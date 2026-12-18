/* C interface between the Android shell (JNI) and the ported simulation. */
#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Lifecycle */
void venom_init(void);
void venom_shutdown(void);
/* Generic viewport adaptation. Pass the current display's pixel width/height
 * (already swapped for orientation). Logical short side is fixed at 258 units
 * with the long side derived from the aspect; framebuffer uses the device
 * resolution capped at ~6.5M pixels. Can be called before venom_init() or at
 * runtime on rotation/resolution change (reinitialises and restores state). */
void venom_set_viewport(int width, int height);

/* Advance the simulation and render one frame into the internal native
 * framebuffer. dt seconds. accel in g (Android sensor axes, phone upright).
 * Returns the one-shot event bitmask for this frame. */
int venom_tick(float dt, float ax, float ay, float az);

/* Current internal framebuffer: RGB565, 1644 x 3840, native RGB565 colors. */
const uint16_t *venom_frame_buffer(void);
int venom_frame_width(void);
int venom_frame_height(void);

/* Desktop-pet transparency + hit-testing.
 * export: ARGB8888 pixels of the current framebuffer, only silhouette/outline
 * cells opaque. bbox: skeleton-body device-pixel box for the small touch window.
 * hit_test: true when the device pixel belongs to that silhouette/outline. */
int venom_export_argb(uint32_t *out, int strideWords);
int venom_export_argb_half(uint32_t *out, int strideWords);
int venom_export_argb_third(uint32_t *out, int strideWords);
int venom_export_step(void);
int venom_logical_width(void);
int venom_logical_height(void);
int venom_touch_bbox(int *left, int *top, int *right, int *bottom);
int venom_hit_test(int deviceX, int deviceY);

/* Input */
void venom_tap_at(float logical_x, float logical_y, int count);
void venom_toggle_hud_and_repair(void);
int venom_hud_mode(void);
void venom_next_theme(void);
int venom_theme(void);
void venom_set_theme(int theme);
void venom_trigger_impact_test(void);
void venom_demo(const char *action);
void venom_spawn_bug(void);
void venom_emit_symbol(const char *type);
void venom_feed_echo(const char *text);
void venom_hunt(int action);
void venom_llm_request_now(void);
void venom_stim_contact(void);

/* Optional platform services */
void venom_push_audio(const int16_t *samples, int count);
void venom_set_files_dir(const char *dir);
void venom_set_llm_transport(int (*transport)(const char *payload));
void venom_llm_apply_reply(const char *content_json_or_null);

/* Diagnostics / state */
float venom_energy(void);
const char *venom_state_name(void);
int venom_sleeping(void);
int venom_student_emotion(void);
int venom_student_desire(void);
int venom_student_behavior(void);
const char *venom_llm_notes(void);
int venom_fps_milli(void);
int venom_audio_level_milli(void);

/* Haptic event bits (low 6 bits) */
#define VENOM_EV_TICK        (1 << 0)
#define VENOM_EV_SLING       (1 << 1)
#define VENOM_EV_SPLAT       (1 << 2)
#define VENOM_EV_JOLT_DOUBLE (1 << 3)
#define VENOM_EV_SWALLOW     (1 << 4)
#define VENOM_EV_LONG_PULSE  (1 << 5)
/* Higher informational bits */
#define VENOM_EV_DIZZY       (1 << 8)
#define VENOM_EV_NOTE        (1 << 9)
#define VENOM_EV_APP_IMPACT  (1 << 10)
#define VENOM_EV_GLASS       (1 << 11)

#ifdef __cplusplus
}
#endif

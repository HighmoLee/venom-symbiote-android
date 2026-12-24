/* M5Canvas work-alike for the Android port.
 *
 * The simulation keeps its original small logical coordinate system
 * (config.h SCREEN_W x SCREEN_H). Every drawing primitive here rasterises
 * directly into a 1644x3840 RGB565 device framebuffer: geometry is scaled by
 * the physical panel size so lines, circles, cracks and text are produced at
 * native resolution instead of being upscaled from a tiny bitmap afterwards.
 *
 * Installed panel: 1644 x 3840 (Sony Xperia 1 V native mode).
 */
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstring>

#include "arduino_shim.h"
#include "canvas_font.h"
#include "canvas_cjk_font.h"

#define TFT_BLACK 0x0000
#define TFT_NAVY 0x000F
#define TFT_DARKGREEN 0x03E0
#define TFT_DARKCYAN 0x03EF
#define TFT_MAROON 0x7800
#define TFT_PURPLE 0x780F
#define TFT_OLIVE 0x7BE0
#define TFT_LIGHTGREY 0xC618
#define TFT_DARKGREY 0x7BEF
#define TFT_BLUE 0x001F
#define TFT_GREEN 0x07E0
#define TFT_CYAN 0x07FF
#define TFT_RED 0xF800
#define TFT_MAGENTA 0xF81F
#define TFT_YELLOW 0xFFE0
#define TFT_WHITE 0xFFFF
#define TFT_ORANGE 0xFDA0

#ifndef VENOM_DEVICE_W
#define VENOM_DEVICE_W 1644
#endif
#ifndef VENOM_DEVICE_H
#define VENOM_DEVICE_H 3840
#endif

/* Android viewport adaptation: the bridge changes these device framebuffer
 * dimensions for the current phone/orientation before createSprite(). They
 * default to the Xperia 1 V native panel, but arbitrary devices work too. */
inline int g_venom_device_w = VENOM_DEVICE_W;
inline int g_venom_device_h = VENOM_DEVICE_H;
constexpr int VENOM_MAX_DEVICE_DIM = 8192;

static inline uint16_t dev_color(uint16_t c) { return c; }

namespace fonts {
struct FontStub {
    int dummy;
};
static FontStub efontCN_12;
static FontStub Font0;
}  // namespace fonts

class M5Canvas {
public:
    M5Canvas() {}
    ~M5Canvas() { release(); }

    void createSprite(int w, int h)
    {
        release();
        vw_ = w > 0 ? w : 1;
        vh_ = h > 0 ? h : 1;
        /* Set by venom_set_viewport() from the real Android display size
         * (portrait/landscape and aspect-ratio aware). */
        w_ = g_venom_device_w;
        h_ = g_venom_device_h;
        sx_ = (float)w_ / (float)vw_;
        sy_ = (float)h_ / (float)vh_;
        buf_ = new (std::nothrow) uint16_t[(size_t)w_ * (size_t)h_];
        if (buf_) {
            memset(buf_, 0, (size_t)w_ * (size_t)h_ * sizeof(uint16_t));
        }
        /* Silhouette trace buffers at 2x logical resolution (480x1122): used to
         * draw a crisp, theme-independent outline around the symbiote. */
        tw_ = vw_ * 2;
        th_ = vh_ * 2;
        trace_mask_ = new (std::nothrow) uint8_t[(size_t)tw_ * (size_t)th_];
        trace_outline_ = new (std::nothrow) uint8_t[(size_t)tw_ * (size_t)th_];
        trace_bug_mask_ = new (std::nothrow) uint8_t[(size_t)tw_ * (size_t)th_];
        trace_min_x_ = tw_;
        trace_min_y_ = th_;
        trace_max_x_ = -1;
        trace_max_y_ = -1;
        trace_active_ = false;
        bug_trace_active_ = false;
    }

    /* Start recording everything drawn (body / tentacles / predator / eye) into
     * a logical-resolution silhouette mask. Call endOutlineTrace() to expand
     * that mask by one trace cell and paint the expansion in the given color. */
    void beginOutlineTrace()
    {
        if (!trace_mask_ || !trace_outline_) return;
        memset(trace_mask_, 0, (size_t)tw_ * (size_t)th_);
        trace_min_x_ = tw_;
        trace_min_y_ = th_;
        trace_max_x_ = -1;
        trace_max_y_ = -1;
        trace_active_ = true;
    }

    void endOutlineTrace(uint16_t color)
    {
        trace_active_ = false;
        if (!trace_mask_ || !trace_outline_ || !buf_) return;
        const int TW = tw_, TH = th_;
        uint8_t *m = trace_mask_;
        uint8_t *out = trace_outline_;
        memset(out, 0, (size_t)TW * TH);
        if (trace_max_x_ < trace_min_x_ || trace_max_y_ < trace_min_y_) return;
        const int oy_start = std::max(1, trace_min_y_ - 1);
        const int oy_end = std::min(TH - 2, trace_max_y_ + 1);
        const int ox_start = std::max(1, trace_min_x_ - 1);
        const int ox_end = std::min(TW - 2, trace_max_x_ + 1);
        for (int y = oy_start; y <= oy_end; ++y) {
            const uint8_t *row = m + (size_t)y * TW;
            const uint8_t *up = m + (size_t)(y - 1) * TW;
            const uint8_t *dn = m + (size_t)(y + 1) * TW;
            uint8_t *orow = out + (size_t)y * TW;
            for (int x = ox_start; x <= ox_end; ++x) {
                if (row[x]) continue;
                if (row[x - 1] || row[x + 1] || up[x - 1] || up[x] || up[x + 1] ||
                    dn[x - 1] || dn[x] || dn[x + 1]) {
                    orow[x] = 1;
                }
            }
        }
        const float fx = (float)w_ / (float)TW;
        const float fy = (float)h_ / (float)TH;
        const int ry0 = std::max(0, trace_min_y_ - 1);
        const int ry1 = std::min(TH, trace_max_y_ + 2);
        const int rx0 = std::max(0, trace_min_x_ - 1);
        const int rx1 = std::min(TW, trace_max_x_ + 2);
        for (int y = ry0; y < ry1; ++y) {
            const uint8_t *orow = out + (size_t)y * TW;
            const int dy0 = (int)floorf((float)y * fy);
            int dy1 = (int)floorf((float)(y + 1) * fy);
            if (dy1 <= dy0) dy1 = dy0 + 1;
            int x = rx0;
            while (x < rx1) {
                if (!orow[x]) { ++x; continue; }
                int x2 = x + 1;
                while (x2 < rx1 && orow[x2]) ++x2;
                const int dx0 = (int)floorf((float)x * fx);
                int dx1 = (int)floorf((float)x2 * fx);
                if (dx1 <= dx0) dx1 = dx0 + 1;
                fillDevice(dx0, dy0, dx1 - dx0, dy1 - dy0, color);
                x = x2;
            }
        }
    }

    /* Separate mask for the prey bugs, which are drawn before beginOutlineTrace
     * and must appear in the transparent desktop layer without joining the
     * symbiote's outline/touch silhouette. */
    void beginBugTrace()
    {
        if (!trace_bug_mask_) return;
        memset(trace_bug_mask_, 0, (size_t)tw_ * (size_t)th_);
        bug_trace_active_ = true;
    }

    void endBugTrace() { bug_trace_active_ = false; }

    void setPsram(bool) {}
    void setRotation(int) {}

    uint16_t *getBuffer() { return buf_; }
    int width() const { return vw_; }       /* logical width */
    int height() const { return vh_; }      /* logical height */
    int deviceWidth() const { return w_; }  /* native framebuffer width */
    int deviceHeight() const { return h_; } /* native framebuffer height */
    float scaleX() const { return sx_; }
    float scaleY() const { return sy_; }

    /* ---- desktop-pet helpers: alpha silhouette export + touch hit-test ---- */
    bool hitSilhouette(int dx, int dy) const
    {
        if (!trace_mask_ || !trace_outline_ || dx < 0 || dy < 0 || dx >= w_ || dy >= h_) return false;
        const int tx = (int)(((long long)dx * tw_) / w_);
        const int ty = (int)(((long long)dy * th_) / h_);
        if (tx < 0 || ty < 0 || tx >= tw_ || ty >= th_) return false;
        const size_t i = (size_t)ty * (size_t)tw_ + (size_t)tx;
        return trace_mask_[i] != 0 || trace_outline_[i] != 0;
    }

    /* Bounding box of all currently visible silhouette/outline cells (device px).
     * Includes the eye or a sliver of body while peeking, when skeleton node
     * centres may already be outside the screen. */
    bool silhouetteBBox(int *left, int *top, int *right, int *bottom) const
    {
        if (!trace_mask_ || !trace_outline_ || !w_ || !h_ || !tw_ || !th_) return false;
        if (trace_max_x_ < trace_min_x_ || trace_max_y_ < trace_min_y_) return false;
        /* trace_mask_ bounds are maintained incrementally while tracing; the
         * outline can extend one trace cell beyond it. */
        const int minx = std::max(0, trace_min_x_ - 1);
        const int miny = std::max(0, trace_min_y_ - 1);
        const int maxx = std::min(tw_ - 1, trace_max_x_ + 1);
        const int maxy = std::min(th_ - 1, trace_max_y_ + 1);
        const float fx = (float)w_ / (float)tw_;
        const float fy = (float)h_ / (float)th_;
        *left = (int)floorf((float)minx * fx);
        *top = (int)floorf((float)miny * fy);
        *right = (int)ceilf((float)(maxx + 1) * fx);
        *bottom = (int)ceilf((float)(maxy + 1) * fy);
        if (*left < 0) *left = 0;
        if (*top < 0) *top = 0;
        if (*right > w_) *right = w_;
        if (*bottom > h_) *bottom = h_;
        return *right > *left && *bottom > *top;
    }

    /* Convert the RGB565 framebuffer to ARGB8888 where only (silhouette OR
     * outline) cells are opaque; everything else becomes fully transparent.
     * Used by the SYSTEM_ALERT_WINDOW desktop-pet draw layer. */
    void exportSilhouetteArgb(uint32_t *dst, int strideWords) const
    {
        if (!buf_ || !dst || !trace_mask_ || !trace_outline_ || w_ <= 0 || h_ <= 0) return;
        int xmap[VENOM_MAX_DEVICE_DIM];
        for (int x = 0; x < w_; ++x) xmap[x] = (int)(((long long)x * tw_) / w_);
        for (int y = 0; y < h_; ++y) {
            const int ty = (int)(((long long)y * th_) / h_);
            const uint8_t *mr = trace_mask_ + (size_t)ty * (size_t)tw_;
            const uint8_t *orow = trace_outline_ + (size_t)ty * (size_t)tw_;
            const uint8_t *bugrow = trace_bug_mask_ ? trace_bug_mask_ + (size_t)ty * (size_t)tw_ : nullptr;
            const uint16_t *srow = buf_ + (size_t)y * (size_t)w_;
            uint32_t *drow = dst + (size_t)y * (size_t)strideWords;
            for (int x = 0; x < w_; ++x) {
                const int tx = xmap[x];
                if (mr[tx] || orow[tx] || (bugrow && bugrow[tx])) {
                    const uint16_t p = srow[x];
                    const uint32_t r5 = (uint32_t)((p >> 11) & 0x1F);
                    const uint32_t g6 = (uint32_t)((p >> 5) & 0x3F);
                    const uint32_t b5 = (uint32_t)(p & 0x1F);
                    const uint32_t r8 = (r5 << 3) | (r5 >> 2);
                    const uint32_t g8 = (g6 << 2) | (g6 >> 4);
                    const uint32_t b8 = (b5 << 3) | (b5 >> 2);
                    /* AndroidBitmap RGBA_8888 is byte-ordered R,G,B,A. On
                     * little-endian the uint32 word is 0xAABBGGRR -- packing
                     * as 0xAARRGGBB here swapped red and blue (eye veins came
                     * out blue instead of red). */
                    drow[x] = 0xFF000000u | (b8 << 16) | (g8 << 8) | r8;
                } else {
                    drow[x] = 0u;
                }
            }
        }
    }

    /* Downsampled silhouette export for the desktop overlay.
     * The trace mask is 2x logical resolution, so each trace cell covers
     * >=3 device pixels: sampling step=2 (or=3) at the centre of each block
     * still covers every mask cell, while writing far fewer pixels. The
     * Android view scales the small bitmap back up. This drops the per-tick
     * export from ~13 ms to a few ms so the desktop loop can run near 60 fps
     * instead of the jittery 30 fps. */
    void exportSilhouetteArgbScaled(uint32_t *dst, int strideWords, int step) const
    {
        if (!buf_ || !dst || !trace_mask_ || !trace_outline_ || w_ <= 0 || h_ <= 0 || step < 1) return;
        const int outW = w_ / step;
        const int outH = h_ / step;
        const int half = step / 2;
        /* Precompute the trace-cell x lookup once per call. Doing the 64-bit
         * multiply/divide inside the inner loop cost ~2-4 ms per frame in
         * portrait (1280 rows x 548 cols) and was the main blit bottleneck. */
        int xmap[VENOM_MAX_DEVICE_DIM];
        for (int ox = 0; ox < outW; ++ox) {
            const int sx = ox * step + half;
            xmap[ox] = (int)(((long long)sx * tw_) / w_);
        }
        for (int oy = 0; oy < outH; ++oy) {
            const int sy = oy * step + half;
            const int ty = (int)(((long long)sy * th_) / h_);
            const uint8_t *mr = trace_mask_ + (size_t)ty * (size_t)tw_;
            const uint8_t *orow = trace_outline_ + (size_t)ty * (size_t)tw_;
            const uint8_t *bugrow = trace_bug_mask_ ? trace_bug_mask_ + (size_t)ty * (size_t)tw_ : nullptr;
            const uint16_t *srow = buf_ + (size_t)sy * (size_t)w_;
            uint32_t *drow = dst + (size_t)oy * (size_t)strideWords;
            for (int ox = 0; ox < outW; ++ox) {
                const int sx = ox * step + half;
                const int tx = xmap[ox];
                if (mr[tx] || orow[tx] || (bugrow && bugrow[tx])) {
                    const uint16_t p = srow[sx];
                    const uint32_t r5 = (uint32_t)((p >> 11) & 0x1F);
                    const uint32_t g6 = (uint32_t)((p >> 5) & 0x3F);
                    const uint32_t b5 = (uint32_t)(p & 0x1F);
                    const uint32_t r8 = (r5 << 3) | (r5 >> 2);
                    const uint32_t g8 = (g6 << 2) | (g6 >> 4);
                    const uint32_t b8 = (b5 << 3) | (b5 >> 2);
                    drow[ox] = 0xFF000000u | (b8 << 16) | (g8 << 8) | r8;
                } else {
                    drow[ox] = 0u;
                }
            }
        }
    }

    void exportSilhouetteArgbHalf(uint32_t *dst, int strideWords) const
    {
        exportSilhouetteArgbScaled(dst, strideWords, 2);
    }

    void exportSilhouetteArgbThird(uint32_t *dst, int strideWords) const
    {
        exportSilhouetteArgbScaled(dst, strideWords, 3);
    }

    /* Largest safe center-sampling stride for this device resolution: a trace
     * cell must still cover at least `step` device pixels. Xperia 1 V -> 3,
     * RedMagic ~2, 720p devices -> 1 (full resolution). */
    int desktopExportStep() const
    {
        if (!trace_mask_ || !trace_outline_ || tw_ <= 0 || th_ <= 0) return 1;
        int step = std::min(w_ / tw_, h_ / th_);
        if (step < 1) step = 1;
        if (step > 3) step = 3;
        return step;
    }

    static uint16_t color565(uint8_t r, uint8_t g, uint8_t b)
    {
        return (uint16_t)(((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3));
    }

    void pushSprite(int, int) {}
    void pushSprite(void *, int, int) {}

    void fillScreen(uint16_t c)
    {
        // Hot path: clear is ~6.8 ms/frame with the old 32-bit memcpy loop
        // (12.6 MB at ~1.8 GB/s). Aligned 64-bit pattern stores cut it to ~2 ms.
        if (buf_ && !trace_active_ && !bug_trace_active_) {
            const size_t total = (size_t)w_ * (size_t)h_;
            if (c == 0) memset(buf_, 0, total * sizeof(uint16_t));
            else fillSpan16(buf_, total, c);
        } else {
            fillDevice(0, 0, w_, h_, c);
        }
    }
    void fillSprite(uint16_t c) { fillScreen(c); }

    void drawPixel(int x, int y, uint16_t c)
    {
        const int dx0 = (int)floorf((float)x * sx_);
        const int dy0 = (int)floorf((float)y * sy_);
        int dx1 = (int)floorf((float)(x + 1) * sx_);
        int dy1 = (int)floorf((float)(y + 1) * sy_);
        if (dx1 <= dx0) dx1 = dx0 + 1;
        if (dy1 <= dy0) dy1 = dy0 + 1;
        fillDevice(dx0, dy0, dx1 - dx0, dy1 - dy0, c);
    }

    uint16_t readPixel(int x, int y) const
    {
        const int dx = (int)(x * sx_);
        const int dy = (int)(y * sy_);
        if (dx >= 0 && dx < w_ && dy >= 0 && dy < h_ && buf_) {
            return buf_[(size_t)dy * w_ + dx];
        }
        return 0;
    }

    void drawFastHLine(int x, int y, int len, uint16_t c)
    {
        if (len <= 0) return;
        fillRect(x, y, len, 1, c);
    }

    void drawFastVLine(int x, int y, int len, uint16_t c)
    {
        if (len <= 0) return;
        fillRect(x, y, 1, len, c);
    }

    void drawLine(int x0, int y0, int x1, int y1, uint16_t c)
    {
        int ax = (int)lroundf((float)x0 * sx_);
        int ay = (int)lroundf((float)y0 * sy_);
        int bx = (int)lroundf((float)x1 * sx_);
        int by = (int)lroundf((float)y1 * sy_);
        thickLine(ax, ay, bx, by, lineThickness(), c);
    }

    void fillRect(int x, int y, int w, int h, uint16_t c)
    {
        if (w <= 0 || h <= 0) return;
        int x0 = (int)floorf((float)x * sx_);
        int y0 = (int)floorf((float)y * sy_);
        int x1 = (int)floorf((float)(x + w) * sx_);
        int y1 = (int)floorf((float)(y + h) * sy_);
        if (x1 <= x0) x1 = x0 + 1;
        if (y1 <= y0) y1 = y0 + 1;
        fillDevice(x0, y0, x1 - x0, y1 - y0, c);
    }

    void drawRect(int x, int y, int w, int h, uint16_t c)
    {
        if (w <= 0 || h <= 0) return;
        int x0 = (int)floorf((float)x * sx_);
        int y0 = (int)floorf((float)y * sy_);
        int x1 = (int)ceilf((float)(x + w) * sx_);
        int y1 = (int)ceilf((float)(y + h) * sy_);
        int t = lineThickness();
        fillDevice(x0, y0, x1 - x0, t, c);
        fillDevice(x0, y1 - t, x1 - x0, t, c);
        fillDevice(x0, y0, t, y1 - y0, c);
        fillDevice(x1 - t, y0, t, y1 - y0, c);
    }

    void fillCircle(int cx, int cy, int r, uint16_t c)
    {
        if (r <= 0) return;
        fillEllipse(cx, cy, r, r, c);
    }

    void drawCircle(int cx, int cy, int r, uint16_t c)
    {
        if (r <= 0) return;
        const float fx = (float)cx * sx_;
        const float fy = (float)cy * sy_;
        const float rx = (float)r * sx_;
        const float ry = (float)r * sy_;
        const float t = (float)lineThickness();
        if (rx <= t || ry <= t) {
            fillEllipse(cx, cy, r, r, c);
            return;
        }
        const int y0 = (int)floorf(fy - ry);
        const int y1 = (int)ceilf(fy + ry);
        for (int y = y0; y <= y1; ++y) {
            const float dy = ((float)y + 0.5f - fy) / ry;
            if (dy*dy >= 1.0f) continue;
            const float outer = rx * sqrtf(1.0f - dy*dy);
            const float innerRat = (float)r - t / sx_;
            float inner = 0.0f;
            if (innerRat > 0.0f) {
                const float dyr = ((float)y + 0.5f - fy) / ((float)innerRat * sy_);
                if (dyr*dyr < 1.0f) inner = innerRat * sx_ * sqrtf(1.0f - dyr*dyr);
            }
            if (inner < 1.0f) {
                hlineDev((int)floorf(fx - outer), y, (int)ceilf(fx + outer), c);
            } else {
                hlineDev((int)floorf(fx - outer), y, (int)ceilf(fx - inner), c);
                hlineDev((int)floorf(fx + inner), y, (int)ceilf(fx + outer), c);
            }
        }
    }

    void fillEllipse(int cx, int cy, int rx, int ry, uint16_t c)
    {
        if (rx <= 0 || ry <= 0) return;
        const float fx = (float)cx * sx_;
        const float fy = (float)cy * sy_;
        const float frx = (float)rx * sx_;
        const float fry = (float)ry * sy_;
        const int y0 = (int)floorf(fy - fry);
        const int y1 = (int)ceilf(fy + fry);
        for (int y = y0; y <= y1; ++y) {
            const float dy = ((float)y + 0.5f - fy) / fry;
            if (dy*dy >= 1.0f) continue;
            const float half = frx * sqrtf(1.0f - dy*dy);
            hlineDev((int)floorf(fx - half), y, (int)ceilf(fx + half), c);
        }
    }

    void fillTriangle(int x0, int y0, int x1, int y1, int x2, int y2, uint16_t c)
    {
        float ax = (float)x0 * sx_, ay = (float)y0 * sy_;
        float bx = (float)x1 * sx_, by = (float)y1 * sy_;
        float cx = (float)x2 * sx_, cy = (float)y2 * sy_;
        int miny = (int)floorf(std::min(ay, std::min(by, cy)));
        int maxy = (int)ceilf(std::max(ay, std::max(by, cy)));
        if (miny < 0) miny = 0;
        if (maxy > h_) maxy = h_;
        float xs[3];
        for (int y = miny; y < maxy; ++y) {
            const float yc = (float)y + 0.5f;
            int n = 0;
            auto edge = [&](float xa, float ya, float xb, float yb) {
                if ((ya <= yc && yb > yc) || (yb <= yc && ya > yc)) {
                    xs[n++] = xa + (yc - ya) * (xb - xa) / (yb - ya);
                }
            };
            edge(ax, ay, bx, by);
            edge(bx, by, cx, cy);
            edge(cx, cy, ax, ay);
            if (n < 2) continue;
            if (xs[0] > xs[1]) std::swap(xs[0], xs[1]);
            hlineDev((int)floorf(xs[0]), y, (int)ceilf(xs[1]), c);
        }
    }

    /* Smooth variable-width ribbon through a logical-space polyline.
     * xy is interleaved (x0,y0,x1,y1,...). The upstream tentacle renderer
     * used stacks of 1px drawLine() strokes to fake a thick limb; doing that
     * at native resolution gives visible steps when the rounded thickness
     * changes per segment. This draws a continuous tapered tube (union of
     * discs sampled along the path) in device pixels instead. */
    void fillRibbon(const float *xy, int count, float width_start, float width_end, uint16_t c)
    {
        if (!buf_ || !xy || count < 2) return;
        const int MAXP = 128;
        if (count > MAXP) count = MAXP;
        float dx_[MAXP], dy_[MAXP], cum_[MAXP];
        cum_[0] = 0.0f;
        for (int i = 0; i < count; ++i) {
            dx_[i] = xy[i * 2] * sx_;
            dy_[i] = xy[i * 2 + 1] * sy_;
            if (i > 0) {
                cum_[i] = cum_[i - 1] + sqrtf((dx_[i] - dx_[i - 1]) * (dx_[i] - dx_[i - 1]) +
                                              (dy_[i] - dy_[i - 1]) * (dy_[i] - dy_[i - 1]));
            }
        }
        const float total = cum_[count - 1];
        if (total <= 0.01f) {
            float r = std::max(1.0f, std::max(width_start, width_end) * 0.5f * sx_);
            discDev(dx_[0], dy_[0], r, c);
            return;
        }
        for (int i = 0; i < count - 1; ++i) {
            const float seg = cum_[i + 1] - cum_[i];
            if (seg <= 0.001f) continue;
            const float mid_t = (cum_[i] + seg * 0.5f) / total;
            const float mid_rad = (width_start + (width_end - width_start) * mid_t) * 0.5f * sx_;
            int steps = (int)ceilf(seg / std::max(1.2f, mid_rad * 0.45f));
            if (steps < 1) steps = 1;
            if (steps > 64) steps = 64;
            for (int k = 0; k <= steps; ++k) {
                const float local = (float)k / (float)steps;
                const float t = (cum_[i] + seg * local) / total;
                const float rad = std::max(0.8f, (width_start + (width_end - width_start) * t) * 0.5f * sx_);
                const float cx = dx_[i] + (dx_[i + 1] - dx_[i]) * local;
                const float cy = dy_[i] + (dy_[i + 1] - dy_[i]) * local;
                discDev(cx, cy, rad, c);
            }
        }
        discDev(dx_[count - 1], dy_[count - 1], std::max(0.8f, width_end * 0.5f * sx_), c);
    }

    /* Fast translucent darkening used by the upstream HUD panels (logical rect). */
    void dimRect(int x, int y, int w, int h)
    {
        int x0 = std::max(0, (int)floorf((float)x * sx_));
        int y0 = std::max(0, (int)floorf((float)y * sy_));
        int x1 = std::min(w_, (int)ceilf((float)(x + w) * sx_));
        int y1 = std::min(h_, (int)ceilf((float)(y + h) * sy_));
        if (!buf_) return;
        for (int py = y0; py < y1; ++py) {
            uint16_t *row = buf_ + (size_t)py * w_ + x0;
            for (int px = 0; px < x1 - x0; ++px) {
                row[px] = (uint16_t)(((row[px] >> 1) & 0x7BEF) | 0x0821);
            }
        }
    }

    void setTextColor(uint16_t fg, uint16_t = 0) { text_color_ = fg; }
    void setTextSize(int s) { text_scale_ = s < 1 ? 1 : s; }
    void setFont(const fonts::FontStub *) {}
    void setTextWrap(bool) {}
    void setCursor(int x, int y)
    {
        cursor_x_ = x;
        cursor_y_ = y;
    }
    int getCursorX() const { return cursor_x_; }
    int getCursorY() const { return cursor_y_; }
    void print(const char *text)
    {
        if (text) {
            drawString(text, cursor_x_, cursor_y_);
            cursor_x_ = last_end_x_;
        }
    }
    void println(const char *text = "")
    {
        print(text);
        cursor_y_ += 8 * text_scale_;
    }
    void printf(const char *fmt, ...)
    {
        if (!fmt) return;
        va_list args;
        va_start(args, fmt);
        char tmp[512];
        vsnprintf(tmp, sizeof(tmp), fmt, args);
        va_end(args);
        print(tmp);
    }

    void drawString(const char *text, int x, int y)
    {
        if (!text) return;
        int pen_x = x;
        const int block = std::max(1, (int)lroundf(sx_ * (float)text_scale_));
        const unsigned char *p = (const unsigned char *)text;
        while (*p) {
            if (*p < 0x80) {
                uint8_t rows[7];
                canvas_font_glyph((char)*p, rows);
                const int bx = (int)lroundf((float)pen_x * sx_);
                const int by = (int)lroundf((float)y * sy_);
                for (int row = 0; row < 7; ++row) {
                    for (int col = 0; col < 5; ++col) {
                        if (rows[row] & (1 << (4 - col))) {
                            fillDevice(bx + col * block, by + row * block, block, block, text_color_);
                        }
                    }
                }
                pen_x += 6 * text_scale_;
                ++p;
                continue;
            }
            uint32_t cp = 0;
            int len = 1;
            if ((*p & 0xE0) == 0xC0) {
                cp = *p & 0x1F;
                len = 2;
            } else if ((*p & 0xF0) == 0xE0) {
                cp = *p & 0x0F;
                len = 3;
            } else if ((*p & 0xF8) == 0xF0) {
                cp = *p & 0x07;
                len = 4;
            } else {
                ++p;
                continue;
            }
            for (int k = 1; k < len && p[k]; ++k) {
                cp = (cp << 6) | (p[k] & 0x3F);
            }
            drawCjkGlyph(cp, (int)lroundf((float)pen_x * sx_), (int)lroundf((float)y * sy_), block);
            pen_x += k_canvas_cjk_cell_px * text_scale_;
            p += len;
        }
        last_end_x_ = pen_x;
    }

private:
    int lineThickness() const
    {
        /* One logical pixel is ~6.85 device pixels here (1644 / 240). The
         * upstream tentacle renderer builds thick limbs by drawing many
         * drawLine() strokes offset by one *logical* pixel. Those strokes have
         * to touch/overlap; a half-pixel-thick line left gaps between them and
         * every tentacle looked like a bundle of hair strands. */
        int t = (int)lroundf(sx_);
        return t < 1 ? 1 : t;
    }

    void drawCjkGlyph(uint32_t cp, int bx, int by, int block)
    {
        const uint8_t *base = (const uint8_t *)k_canvas_cjk_glyphs;
        const int stride = (int)sizeof(canvas_cjk_glyph_t);
        int lo = 0;
        int hi = k_canvas_cjk_glyph_count - 1;
        int found = -1;
        while (lo <= hi) {
            const int mid = (lo + hi) / 2;
            const uint8_t *entry = base + mid * stride;
            const uint16_t value = (uint16_t)(entry[0] | (entry[1] << 8));
            if (value == cp) {
                found = mid;
                break;
            }
            if (value < cp) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (found < 0) return;
        const uint8_t *bits = base + found * stride + 2;
        for (int row = 0; row < 12; ++row) {
            for (int col = 0; col < 12; ++col) {
                const int index = row * 12 + col;
                if ((bits[index >> 3] & (0x80 >> (index & 7))) == 0) continue;
                fillDevice(bx + col * block, by + row * block, block, block, text_color_);
            }
        }
    }

    void fillDevice(int x, int y, int w, int h, uint16_t c)
    {
        if (!buf_ || w <= 0 || h <= 0) return;
        int x0 = x < 0 ? 0 : x;
        int y0 = y < 0 ? 0 : y;
        int x1 = x + w > w_ ? w_ : x + w;
        int y1 = y + h > h_ ? h_ : y + h;
        if (x1 <= x0 || y1 <= y0) return;
        if (trace_active_) traceRect(x0, y0, x1, y1);
        if (bug_trace_active_) traceRectTo(trace_bug_mask_, x0, y0, x1, y1);
        for (int j = y0; j < y1; ++j) {
            fillSpan16(buf_ + (size_t)j * w_ + x0, x1 - x0, c);
        }
    }

    /** Fill a 16-bit span using aligned 64-bit pattern stores. */
    static void fillSpan16(uint16_t *dst, size_t n, uint16_t c)
    {
        size_t i = 0;
        while (i < n && ((reinterpret_cast<uintptr_t>(dst + i)) & 7u) != 0) dst[i++] = c;
        const uint32_t pair = ((uint32_t)c << 16) | (uint32_t)c;
        const uint64_t quad = ((uint64_t)pair << 32) | (uint64_t)pair;
        while (i + 8 <= n) {
            memcpy(dst + i, &quad, sizeof(quad));
            memcpy(dst + i + 4, &quad, sizeof(quad));
            i += 8;
        }
        if (i + 4 <= n) {
            memcpy(dst + i, &quad, sizeof(quad));
            i += 4;
        }
        while (i < n) dst[i++] = c;
    }

    void hlineDev(int x0, int y, int x1, uint16_t c)
    {
        if (!buf_ || y < 0 || y >= h_) return;
        if (x0 < 0) x0 = 0;
        if (x1 > w_) x1 = w_;
        if (x1 <= x0) return;
        if (trace_active_) traceHLine(x0, y, x1);
        if (bug_trace_active_) traceHLineTo(trace_bug_mask_, x0, y, x1);
        uint16_t *row = buf_ + (size_t)y * w_;
        for (int i = x0; i < x1; ++i) row[i] = c;
    }

    void thickLine(int x0, int y0, int x1, int y1, int th, uint16_t c)
    {
        int dx = abs(x1 - x0);
        int dy = -abs(y1 - y0);
        const int sx = x0 < x1 ? 1 : -1;
        const int sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        const int half = th / 2;
        while (true) {
            for (int j = -half; j <= half; ++j) {
                int a = x0 - half;
                int b = x0 + (th - half);
                if (b < 0 || a >= w_ || y0 + j < 0 || y0 + j >= h_) continue;
                hlineDev(a, y0 + j, b, c);
            }
            if (x0 == x1 && y0 == y1) break;
            const int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x0 += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y0 += sy;
            }
        }
    }

    void discDev(float cx, float cy, float r, uint16_t c)
    {
        int y0 = (int)floorf(cy - r);
        int y1 = (int)ceilf(cy + r);
        if (y0 < 0) y0 = 0;
        if (y1 >= h_) y1 = h_ - 1;
        for (int y = y0; y <= y1; ++y) {
            const float dy = (float)y + 0.5f - cy;
            const float rr = r * r - dy * dy;
            if (rr <= 0.0f) continue;
            const float half = sqrtf(rr);
            hlineDev((int)floorf(cx - half), y, (int)ceilf(cx + half), c);
        }
    }

    void release()
    {
        delete[] buf_;
        buf_ = nullptr;
        delete[] trace_mask_;
        trace_mask_ = nullptr;
        delete[] trace_outline_;
        trace_outline_ = nullptr;
        delete[] trace_bug_mask_;
        trace_bug_mask_ = nullptr;
        trace_active_ = false;
        bug_trace_active_ = false;
    }

    void traceRect(int x0, int y0, int x1, int y1)
    {
        traceRectTo(trace_mask_, x0, y0, x1, y1);
    }

    void traceRectTo(uint8_t *dst, int x0, int y0, int x1, int y1)
    {
        if (!dst) return;
        const float fx = (float)tw_ / (float)w_;
        const float fy = (float)th_ / (float)h_;
        int lx0 = (int)floorf((float)x0 * fx);
        int lx1 = (int)ceilf((float)x1 * fx);
        int ly0 = (int)floorf((float)y0 * fy);
        int ly1 = (int)ceilf((float)y1 * fy);
        if (lx0 < 0) lx0 = 0;
        if (ly0 < 0) ly0 = 0;
        if (lx1 > tw_) lx1 = tw_;
        if (ly1 > th_) ly1 = th_;
        if (lx1 <= lx0 || ly1 <= ly0) return;
        if (dst == trace_mask_) {
            if (lx0 < trace_min_x_) trace_min_x_ = lx0;
            if (lx1 - 1 > trace_max_x_) trace_max_x_ = lx1 - 1;
            if (ly0 < trace_min_y_) trace_min_y_ = ly0;
            if (ly1 - 1 > trace_max_y_) trace_max_y_ = ly1 - 1;
        }
        for (int ly = ly0; ly < ly1; ++ly) {
            memset(dst + (size_t)ly * tw_ + lx0, 1, (size_t)(lx1 - lx0));
        }
    }

    void traceHLine(int x0, int y, int x1)
    {
        traceHLineTo(trace_mask_, x0, y, x1);
    }

    void traceHLineTo(uint8_t *dst, int x0, int y, int x1)
    {
        if (!dst) return;
        const float fx = (float)tw_ / (float)w_;
        const float fy = (float)th_ / (float)h_;
        int ly = (int)floorf((float)y * fy);
        if (ly < 0 || ly >= th_) return;
        int lx0 = (int)floorf((float)x0 * fx);
        int lx1 = (int)ceilf((float)x1 * fx);
        if (lx1 <= lx0) return;
        if (lx0 < 0) lx0 = 0;
        if (lx1 > tw_) lx1 = tw_;
        if (dst == trace_mask_) {
            if (lx0 < trace_min_x_) trace_min_x_ = lx0;
            if (lx1 - 1 > trace_max_x_) trace_max_x_ = lx1 - 1;
            if (ly < trace_min_y_) trace_min_y_ = ly;
            if (ly > trace_max_y_) trace_max_y_ = ly;
        }
        memset(dst + (size_t)ly * tw_ + lx0, 1, (size_t)(lx1 - lx0));
    }

    int w_ = 0, h_ = 0;   /* device framebuffer */
    int vw_ = 240, vh_ = 560; /* logical world */
    float sx_ = 1.0f, sy_ = 1.0f;
    uint16_t text_color_ = 0xFFFF;
    int text_scale_ = 1;
    int cursor_x_ = 0, cursor_y_ = 0;
    int last_end_x_ = 0;
    uint16_t *buf_ = nullptr;
    uint8_t *trace_mask_ = nullptr;
    uint8_t *trace_outline_ = nullptr;
    uint8_t *trace_bug_mask_ = nullptr;
    int tw_ = 0, th_ = 0;
    int trace_min_x_ = 0, trace_min_y_ = 0, trace_max_x_ = -1, trace_max_y_ = -1;
    bool trace_active_ = false;
    bool bug_trace_active_ = false;
};

/*
 * G music v2.00 — Pure C + ARM64 NEON Real-Time Physics Stem Mixer
 * (Fitzgerald Median-Filter HPSS + Inter-Channel Spectral Vocal/Backing Separator)
 *
 * Zero-MB, zero external ML models, COLA-exact 75%-overlap 1024-pt STFT (hop=256):
 * - Separates stereo audio in real time into:
 *   1. Vocal / Center-Lead Stem (coherent mid-dominant harmonic energy in 160Hz-7.2kHz)
 *   2. Harmonic / Strings / Piano Stem (temporally sustained spectral ridges)
 *   3. Percussive / Drums / Pluck Stem (spectrally broadband transient spikes)
 *   4. Backing Stereo Width expansion (widens non-vocal accompaniment to clear center space)
 */
#ifndef GMUSIC_HPSS_H
#define GMUSIC_HPSS_H

#include <stdint.h>
#include <stddef.h>
#if defined(__has_include) && __has_include(<stdlib.h>)
#include <stdlib.h>
#include <string.h>
#endif
#include <jni.h>

#if defined(__aarch64__)
#include <arm_neon.h>
#endif

#define GM_HPSS_N     1024
#define GM_HPSS_HOP   256
#define GM_HPSS_BINS  513   /* N/2 + 1 */
#define GM_HPSS_TIME  9     /* 9-frame (~48 ms) temporal median window, center = 4 */
#define GM_HPSS_HALF_T 4
#define GM_HPSS_FREQ  9     /* 9-bin (~420 Hz) frequency median window */

static int gm_hpss_tbl_ready = 0;
static uint16_t gm_hpss_bitrev[GM_HPSS_N];
static float gm_hpss_tw_re[GM_HPSS_N]; /* stage-contiguous twiddles at offset [half .. 2*half-1] */
static float gm_hpss_tw_im[GM_HPSS_N];
static float gm_hpss_win[GM_HPSS_N];      /* sqrt-Hann for exact 75%-overlap COLA */
static float gm_hpss_win_half[GM_HPSS_N]; /* 0.5 * sqrt-Hann for COLA overlap-add */

static inline float gm_hpss_sqrtf(float x) {
    if (x <= 0.0f) return 0.0f;
#if defined(__aarch64__)
    return vget_lane_f32(vsqrt_f32(vdup_n_f32(x)), 0);
#else
    /* Zero-libm fast float sqrt: IEEE754 seed + 3 Newton-Raphson steps -> full 24-bit precision */
    uint32_t bits;
    memcpy(&bits, &x, sizeof(bits));
    bits = (bits >> 1) + 0x1fc00000u;
    float y;
    memcpy(&y, &bits, sizeof(y));
    y = 0.5f * (y + x / y);
    y = 0.5f * (y + x / y);
    y = 0.5f * (y + x / y);
    return y;
#endif
}

static void gm_hpss_init_tables(void) {
    if (gm_hpss_tbl_ready) return;
    for (int i = 0; i < GM_HPSS_N; i++) {
        int r = 0, x = i;
        for (int b = 0; b < 10; b++) { r = (r << 1) | (x & 1); x >>= 1; }
        gm_hpss_bitrev[i] = (uint16_t)r;
        double h = 0.5 * (1.0 - gm_math_cos(2.0 * GM_HQ_PI * (double)i / (double)GM_HPSS_N));
        float w = (float)gm_math_sqrt(h);
        gm_hpss_win[i] = w;
        gm_hpss_win_half[i] = w * 0.5f;
    }
    for (int half = 1; half < GM_HPSS_N; half <<= 1) {
        double scale = -GM_HQ_PI / (double)half;
        for (int k = 0; k < half; k++) {
            double a = scale * (double)k;
            gm_hpss_tw_re[half + k] = (float)gm_math_cos(a);
            gm_hpss_tw_im[half + k] = (float)gm_math_sin(a);
        }
    }
    gm_hpss_tbl_ready = 1;
}

static void gm_hpss_fft_1024(float *re, float *im, int inverse) {
    gm_hpss_init_tables();
    for (int i = 0; i < GM_HPSS_N; i++) {
        int j = gm_hpss_bitrev[i];
        if (i < j) {
            float tr = re[i]; re[i] = re[j]; re[j] = tr;
            float ti = im[i]; im[i] = im[j]; im[j] = ti;
        }
    }
    for (int len = 2; len <= GM_HPSS_N; len <<= 1) {
        int half = len >> 1;
        const float *tw_r = gm_hpss_tw_re + half;
        const float *tw_i = gm_hpss_tw_im + half;
#if defined(__aarch64__)
        if (half >= 4) {
            for (int i = 0; i < GM_HPSS_N; i += len) {
                for (int k = 0; k < half; k += 4) {
                    int u = i + k, v = u + half;
                    float32x4_t vwr = vld1q_f32(tw_r + k);
                    float32x4_t vwi = inverse ? vnegq_f32(vld1q_f32(tw_i + k)) : vld1q_f32(tw_i + k);
                    float32x4_t ru = vld1q_f32(re + u);
                    float32x4_t iu = vld1q_f32(im + u);
                    float32x4_t rv = vld1q_f32(re + v);
                    float32x4_t iv = vld1q_f32(im + v);
                    float32x4_t tr = vfmsq_f32(vmulq_f32(rv, vwr), iv, vwi);
                    float32x4_t ti = vfmaq_f32(vmulq_f32(rv, vwi), iv, vwr);
                    vst1q_f32(re + u, vaddq_f32(ru, tr));
                    vst1q_f32(im + u, vaddq_f32(iu, ti));
                    vst1q_f32(re + v, vsubq_f32(ru, tr));
                    vst1q_f32(im + v, vsubq_f32(iu, ti));
                }
            }
            continue;
        }
#endif
        for (int i = 0; i < GM_HPSS_N; i += len) {
            for (int k = 0; k < half; k++) {
                float wr = tw_r[k];
                float wi = inverse ? -tw_i[k] : tw_i[k];
                int u = i + k, v = u + half;
                float tr = re[v] * wr - im[v] * wi;
                float ti = re[v] * wi + im[v] * wr;
                re[v] = re[u] - tr; im[v] = im[u] - ti;
                re[u] += tr;        im[u] += ti;
            }
        }
    }
    if (inverse) {
        const float inv = 1.0f / (float)GM_HPSS_N;
#if defined(__aarch64__)
        float32x4_t vinv = vdupq_n_f32(inv);
        for (int i = 0; i < GM_HPSS_N; i += 4) {
            vst1q_f32(re + i, vmulq_f32(vld1q_f32(re + i), vinv));
            vst1q_f32(im + i, vmulq_f32(vld1q_f32(im + i), vinv));
        }
#else
        for (int i = 0; i < GM_HPSS_N; i++) { re[i] *= inv; im[i] *= inv; }
#endif
    }
}

/* Optimal branchless 19-comparator median-of-9 network (exact for all 9! permutations) */
#define GM_SWAPF(a, b) do { float _lo = (a) < (b) ? (a) : (b); (b) = (a) < (b) ? (b) : (a); (a) = _lo; } while (0)
static inline float gm_median9_vals(float p0, float p1, float p2,
                                    float p3, float p4, float p5,
                                    float p6, float p7, float p8) {
    GM_SWAPF(p1, p2); GM_SWAPF(p0, p1); GM_SWAPF(p1, p2);
    GM_SWAPF(p4, p5); GM_SWAPF(p3, p4); GM_SWAPF(p4, p5);
    GM_SWAPF(p7, p8); GM_SWAPF(p6, p7); GM_SWAPF(p7, p8);
    float max_min = p0 > p3 ? p0 : p3;
    if (p6 > max_min) max_min = p6;
    float min_max = p2 < p5 ? p2 : p5;
    if (p8 < min_max) min_max = p8;
    GM_SWAPF(p1, p4); GM_SWAPF(p4, p7); GM_SWAPF(p1, p4);
    GM_SWAPF(max_min, p4); GM_SWAPF(p4, min_max); GM_SWAPF(max_min, p4);
    return p4;
}

#if defined(__aarch64__)
#define GM_VSWAP4(a, b) do { float32x4_t _lo = vminq_f32((a), (b)); (b) = vmaxq_f32((a), (b)); (a) = _lo; } while (0)
static inline float32x4_t gm_median9_x4(float32x4_t p0, float32x4_t p1, float32x4_t p2,
                                        float32x4_t p3, float32x4_t p4, float32x4_t p5,
                                        float32x4_t p6, float32x4_t p7, float32x4_t p8) {
    GM_VSWAP4(p1, p2); GM_VSWAP4(p0, p1); GM_VSWAP4(p1, p2);
    GM_VSWAP4(p4, p5); GM_VSWAP4(p3, p4); GM_VSWAP4(p4, p5);
    GM_VSWAP4(p7, p8); GM_VSWAP4(p6, p7); GM_VSWAP4(p7, p8);
    float32x4_t max_min = vmaxq_f32(vmaxq_f32(p0, p3), p6);
    float32x4_t min_max = vminq_f32(vminq_f32(p2, p5), p8);
    GM_VSWAP4(p1, p4); GM_VSWAP4(p4, p7); GM_VSWAP4(p1, p4);
    GM_VSWAP4(max_min, p4); GM_VSWAP4(p4, min_max); GM_VSWAP4(max_min, p4);
    return p4;
}
#endif

typedef struct {
    int sample_rate;
    int in_fill;
    int out_read;
    int ring_pos;

    /* Analysis sliding input buffer (1024 samples) */
    float inL[GM_HPSS_N], inR[GM_HPSS_N];
    /* Overlap-add synthesis accumulator (1024 samples) */
    float synL[GM_HPSS_N], synR[GM_HPSS_N];
    /* Ready output hop buffer (256 samples) */
    float readyL[GM_HPSS_HOP], readyR[GM_HPSS_HOP];

    /* 9-frame STFT complex ring + combined magnitude ring */
    float stL_re[GM_HPSS_TIME][GM_HPSS_BINS];
    float stL_im[GM_HPSS_TIME][GM_HPSS_BINS];
    float stR_re[GM_HPSS_TIME][GM_HPSS_BINS];
    float stR_im[GM_HPSS_TIME][GM_HPSS_BINS];
    float mag[GM_HPSS_TIME][GM_HPSS_BINS];

    /* Scratch FFT & median buffers */
    float fft_re[GM_HPSS_N], fft_im[GM_HPSS_N];
    float outL_re[GM_HPSS_BINS], outL_im[GM_HPSS_BINS];
    float outR_re[GM_HPSS_BINS], outR_im[GM_HPSS_BINS];
    float mh_buf[GM_HPSS_BINS], mp_buf[GM_HPSS_BINS];

    /* v2.20 STFT Primary-Ambient Extraction (PAE) smoothed auto/cross-spectra */
    float pae_pL[GM_HPSS_BINS], pae_pR[GM_HPSS_BINS];
    float pae_cr[GM_HPSS_BINS], pae_ci[GM_HPSS_BINS];
} gm_hpss_ctx_t;

static void gm_hpss_reset(gm_hpss_ctx_t *c) {
    if (!c) return;
    int sr = c->sample_rate;
    memset(c, 0, sizeof(*c));
    c->sample_rate = sr;
    c->out_read = GM_HPSS_HOP;
}

static gm_hpss_ctx_t *gm_hpss_create(int sample_rate) {
    gm_hpss_init_tables();
    gm_hpss_ctx_t *c = (gm_hpss_ctx_t *)calloc(1, sizeof(gm_hpss_ctx_t));
    if (!c) return NULL;
    c->sample_rate = sample_rate > 8000 ? sample_rate : 48000;
    c->out_read = GM_HPSS_HOP;
    return c;
}

static void gm_hpss_destroy(gm_hpss_ctx_t *c) {
    free(c);
}

static void gm_hpss_process_hop(gm_hpss_ctx_t *c, float g_vocal, float g_harm, float g_perc, float back_width, float pae_amt) {
    /* 1. Forward two-for-one real stereo FFT on windowed inL/inR */
#if defined(__aarch64__)
    for (int i = 0; i < GM_HPSS_N; i += 4) {
        float32x4_t w = vld1q_f32(gm_hpss_win + i);
        vst1q_f32(c->fft_re + i, vmulq_f32(vld1q_f32(c->inL + i), w));
        vst1q_f32(c->fft_im + i, vmulq_f32(vld1q_f32(c->inR + i), w));
    }
#else
    for (int i = 0; i < GM_HPSS_N; i++) {
        float w = gm_hpss_win[i];
        c->fft_re[i] = c->inL[i] * w;
        c->fft_im[i] = c->inR[i] * w;
    }
#endif
    gm_hpss_fft_1024(c->fft_re, c->fft_im, 0);

    int slot = c->ring_pos;
    float *lre = c->stL_re[slot], *lim = c->stL_im[slot];
    float *rre = c->stR_re[slot], *rim = c->stR_im[slot];
    float *mg  = c->mag[slot];

    lre[0] = c->fft_re[0]; lim[0] = 0.0f;
    rre[0] = c->fft_im[0]; rim[0] = 0.0f;

    const int half = GM_HPSS_N >> 1;
    lre[half] = c->fft_re[half]; lim[half] = 0.0f;
    rre[half] = c->fft_im[half]; rim[half] = 0.0f;

    for (int k = 1; k < half; k++) {
        int m = GM_HPSS_N - k;
        float rk = c->fft_re[k], ik = c->fft_im[k];
        float rm = c->fft_re[m], im = c->fft_im[m];
        lre[k] = 0.5f * (rk + rm);
        lim[k] = 0.5f * (ik - im);
        rre[k] = 0.5f * (ik + im);
        rim[k] = 0.5f * (rm - rk);
    }

    const float bw = back_width < 0.0f ? 0.0f : (back_width > 1.0f ? 1.0f : back_width);
    const float dv = g_vocal - 1.0f, dh = g_harm - 1.0f, dp = g_perc - 1.0f;
    const int stems_unity = (dv > -1e-4f && dv < 1e-4f && dh > -1e-4f && dh < 1e-4f && dp > -1e-4f && dp < 1e-4f && bw < 1e-4f);

    if (!stems_unity) {
#if defined(__aarch64__)
        const float32x4_t vhalf = vdupq_n_f32(0.5f);
        for (int k = 0; k < half; k += 4) {
            float32x4_t vl = vld1q_f32(lre + k), vli = vld1q_f32(lim + k);
            float32x4_t vr = vld1q_f32(rre + k), vri = vld1q_f32(rim + k);
            float32x4_t p = vfmaq_f32(vfmaq_f32(vfmaq_f32(vmulq_f32(vl, vl), vli, vli), vr, vr), vri, vri);
            vst1q_f32(mg + k, vsqrtq_f32(vmulq_f32(p, vhalf)));
        }
        mg[half] = gm_hpss_sqrtf((lre[half] * lre[half] + rre[half] * rre[half]) * 0.5f);
#else
        for (int k = 0; k < GM_HPSS_BINS; k++) {
            float lr = lre[k], li = lim[k], rr = rre[k], ri = rim[k];
            mg[k] = gm_hpss_sqrtf((lr * lr + li * li + rr * rr + ri * ri) * 0.5f);
        }
#endif
    }

    /* 2. Analyze the CENTER frame (slot - GM_HPSS_HALF_T) with optional HPSS median + PAE coherence decomposition */
    int center = slot - GM_HPSS_HALF_T;
    if (center < 0) center += GM_HPSS_TIME;
    const float *cLr = c->stL_re[center], *cLi = c->stL_im[center];
    const float *cRr = c->stR_re[center], *cRi = c->stR_im[center];
    const float *cMg = c->mag[center];
    float *mh_buf = c->mh_buf, *mp_buf = c->mp_buf;

    if (!stems_unity) {
#if defined(__aarch64__)
        for (int k = 0; k < half; k += 4) {
            float32x4_t vmh = gm_median9_x4(
                vld1q_f32(c->mag[0] + k), vld1q_f32(c->mag[1] + k), vld1q_f32(c->mag[2] + k),
                vld1q_f32(c->mag[3] + k), vld1q_f32(c->mag[4] + k), vld1q_f32(c->mag[5] + k),
                vld1q_f32(c->mag[6] + k), vld1q_f32(c->mag[7] + k), vld1q_f32(c->mag[8] + k));
            vst1q_f32(mh_buf + k, vmh);
        }
        mh_buf[half] = gm_median9_vals(
            c->mag[0][half], c->mag[1][half], c->mag[2][half],
            c->mag[3][half], c->mag[4][half], c->mag[5][half],
            c->mag[6][half], c->mag[7][half], c->mag[8][half]);

        for (int k = 4; k <= GM_HPSS_BINS - 8; k += 4) {
            float32x4_t vmp = gm_median9_x4(
                vld1q_f32(cMg + k - 4), vld1q_f32(cMg + k - 3), vld1q_f32(cMg + k - 2),
                vld1q_f32(cMg + k - 1), vld1q_f32(cMg + k),     vld1q_f32(cMg + k + 1),
                vld1q_f32(cMg + k + 2), vld1q_f32(cMg + k + 3), vld1q_f32(cMg + k + 4));
            vst1q_f32(mp_buf + k, vmp);
        }
        for (int k = 0; k < 4; k++) {
            mp_buf[k] = gm_median9_vals(
                cMg[0], cMg[k > 3 ? k - 3 : 0], cMg[k > 2 ? k - 2 : 0],
                cMg[k > 1 ? k - 1 : 0], cMg[k], cMg[k + 1], cMg[k + 2], cMg[k + 3], cMg[k + 4]);
        }
        for (int k = GM_HPSS_BINS - 5; k < GM_HPSS_BINS; k++) {
            int b1 = k + 1 < GM_HPSS_BINS ? k + 1 : GM_HPSS_BINS - 1;
            int b2 = k + 2 < GM_HPSS_BINS ? k + 2 : GM_HPSS_BINS - 1;
            int b3 = k + 3 < GM_HPSS_BINS ? k + 3 : GM_HPSS_BINS - 1;
            int b4 = k + 4 < GM_HPSS_BINS ? k + 4 : GM_HPSS_BINS - 1;
            mp_buf[k] = gm_median9_vals(
                cMg[k - 4], cMg[k - 3], cMg[k - 2], cMg[k - 1], cMg[k], cMg[b1], cMg[b2], cMg[b3], cMg[b4]);
        }
#else
        for (int k = 0; k < GM_HPSS_BINS; k++) {
            mh_buf[k] = gm_median9_vals(
                c->mag[0][k], c->mag[1][k], c->mag[2][k],
                c->mag[3][k], c->mag[4][k], c->mag[5][k],
                c->mag[6][k], c->mag[7][k], c->mag[8][k]);
            int m4 = k - 4 < 0 ? 0 : k - 4;
            int m3 = k - 3 < 0 ? 0 : k - 3;
            int m2 = k - 2 < 0 ? 0 : k - 2;
            int m1 = k - 1 < 0 ? 0 : k - 1;
            int p1 = k + 1 >= GM_HPSS_BINS ? GM_HPSS_BINS - 1 : k + 1;
            int p2 = k + 2 >= GM_HPSS_BINS ? GM_HPSS_BINS - 1 : k + 2;
            int p3 = k + 3 >= GM_HPSS_BINS ? GM_HPSS_BINS - 1 : k + 3;
            int p4 = k + 4 >= GM_HPSS_BINS ? GM_HPSS_BINS - 1 : k + 4;
            mp_buf[k] = gm_median9_vals(cMg[m4], cMg[m3], cMg[m2], cMg[m1], cMg[k], cMg[p1], cMg[p2], cMg[p3], cMg[p4]);
        }
#endif
    }

    const float bin_hz = (float)c->sample_rate / (float)GM_HPSS_N;
    const float pae = pae_amt < 0.0f ? 0.0f : (pae_amt > 1.0f ? 1.0f : pae_amt);
    const int do_pae = pae > 0.001f;
    const float pae_alpha = 0.09f;
    const float pae_amb_gain = 1.0f + 0.60f * pae;
    const float pae_cos = do_pae ? (float)gm_math_cos(0.42 * (double)pae) : 1.0f;
    const float pae_sin = do_pae ? (float)gm_math_sin(0.42 * (double)pae) : 0.0f;

    for (int k = 0; k < GM_HPSS_BINS; k++) {
        float f = (float)k * bin_hz;
        float yLr, yLi, yRr, yRi;
        if (stems_unity) {
            yLr = cLr[k]; yLi = cLi[k]; yRr = cRr[k]; yRi = cRi[k];
        } else {
            float mh = mh_buf[k];
            float mp = mp_buf[k];
            float h2 = mh * mh, p2 = mp * mp;
            float denom = h2 + p2 + 1e-12f;
            float wH = h2 / denom;
            float wP = p2 / denom;
            float mid_r = 0.5f * (cLr[k] + cRr[k]);
            float mid_i = 0.5f * (cLi[k] + cRi[k]);
            float sid_r = 0.5f * (cLr[k] - cRr[k]);
            float sid_i = 0.5f * (cLi[k] - cRi[k]);
            float f_band = 0.0f;
            if (f >= 150.0f && f <= 7600.0f) {
                if (f < 280.0f) f_band = (f - 150.0f) / 130.0f;
                else if (f > 5800.0f) f_band = (7600.0f - f) / 1800.0f;
                else f_band = 1.0f;
            }
            float eM = mid_r * mid_r + mid_i * mid_i;
            float eS = sid_r * sid_r + sid_i * sid_i;
            float center_dom = eM / (eM + eS * 2.2f + 1e-12f);
            float wV = f_band * wH * center_dom * center_dom;
            float wH_mid_ac = wH - wV;
            if (wH_mid_ac < 0.0f) wH_mid_ac = 0.0f;
            float mid_gain = wV * g_vocal + wH_mid_ac * g_harm + wP * g_perc;
            float side_w_h = (f > 180.0f) ? (1.0f + 0.55f * bw) : 1.0f;
            float side_w_p = (f > 220.0f) ? (1.0f + 0.25f * bw) : 1.0f;
            float sid_gain = wH * g_harm * side_w_h + wP * g_perc * side_w_p;
            float om_r = mid_r * mid_gain, om_i = mid_i * mid_gain;
            float os_r = sid_r * sid_gain, os_i = sid_i * sid_gain;
            yLr = om_r + os_r; yLi = om_i + os_i;
            yRr = om_r - os_r; yRi = om_i - os_i;
        }
        if (do_pae) {
            /* Pillar 3 (Avendano & Jot JAES 2004 / Pulkki DirAC): panning-safe coherence PAE direct-ambient separation */
            float pL = yLr * yLr + yLi * yLi;
            float pR = yRr * yRr + yRi * yRi;
            float cr = yLr * yRr + yLi * yRi;
            float ci = yLi * yRr - yLr * yRi;
            float sPL = c->pae_pL[k] + pae_alpha * (pL - c->pae_pL[k]);
            float sPR = c->pae_pR[k] + pae_alpha * (pR - c->pae_pR[k]);
            float sCr = c->pae_cr[k] + pae_alpha * (cr - c->pae_cr[k]);
            float sCi = c->pae_ci[k] + pae_alpha * (ci - c->pae_ci[k]);
            c->pae_pL[k] = sPL; c->pae_pR[k] = sPR;
            c->pae_cr[k] = sCr; c->pae_ci[k] = sCi;
            if (f >= 160.0f && f <= 14500.0f) {
                float geo = gm_hpss_sqrtf(sPL * sPR);
                float bal = (2.0f * geo) / (sPL + sPR + 1e-12f);
                float psi = gm_hpss_sqrtf(sCr * sCr + sCi * sCi) / (geo + 1e-12f);
                if (psi > 1.0f) psi = 1.0f;
                float om = 1.0f - psi;
                float w_amb = bal * om * gm_hpss_sqrtf(om);
                if (f < 280.0f) w_amb *= (f - 160.0f) / 120.0f;
                else if (f > 12000.0f) w_amb *= (14500.0f - f) / 2500.0f;
                float w_dir = 1.0f - w_amb;
                float dLr = yLr * w_dir, dLi = yLi * w_dir;
                float dRr = yRr * w_dir, dRi = yRi * w_dir;
                float aLr = yLr * w_amb * pae_amb_gain, aLi = yLi * w_amb * pae_amb_gain;
                float aRr = yRr * w_amb * pae_amb_gain, aRi = yRi * w_amb * pae_amb_gain;
                float sn = (k & 1) ? pae_sin : -pae_sin;
                yLr = dLr + (aLr * pae_cos - aLi * sn);
                yLi = dLi + (aLr * sn + aLi * pae_cos);
                yRr = dRr + (aRr * pae_cos + aRi * sn);
                yRi = dRi + (-aRr * sn + aRi * pae_cos);
            }
        }
        c->outL_re[k] = yLr; c->outL_im[k] = yLi;
        c->outR_re[k] = yRr; c->outR_im[k] = yRi;
    }

    if (++c->ring_pos >= GM_HPSS_TIME) c->ring_pos = 0;

    /* 3. Inverse two-for-one stereo real FFT + sqrt-Hann COLA overlap-add (/2.0) */
    c->fft_re[0] = c->outL_re[0]; c->fft_im[0] = c->outR_re[0];
    c->fft_re[half] = c->outL_re[half]; c->fft_im[half] = c->outR_re[half];
    for (int k = 1; k < half; k++) {
        int m = GM_HPSS_N - k;
        float aL = c->outL_re[k], bL = c->outL_im[k];
        float aR = c->outR_re[k], bR = c->outR_im[k];
        c->fft_re[k] = aL - bR; c->fft_im[k] = bL + aR;
        c->fft_re[m] = aL + bR; c->fft_im[m] = aR - bL;
    }
    gm_hpss_fft_1024(c->fft_re, c->fft_im, 1);

#if defined(__aarch64__)
    for (int i = 0; i < GM_HPSS_N; i += 4) {
        float32x4_t w = vld1q_f32(gm_hpss_win_half + i);
        vst1q_f32(c->synL + i, vfmaq_f32(vld1q_f32(c->synL + i), vld1q_f32(c->fft_re + i), w));
        vst1q_f32(c->synR + i, vfmaq_f32(vld1q_f32(c->synR + i), vld1q_f32(c->fft_im + i), w));
    }
#else
    for (int i = 0; i < GM_HPSS_N; i++) {
        float w = gm_hpss_win_half[i];
        c->synL[i] += c->fft_re[i] * w;
        c->synR[i] += c->fft_im[i] * w;
    }
#endif
    memcpy(c->readyL, c->synL, GM_HPSS_HOP * sizeof(float));
    memcpy(c->readyR, c->synR, GM_HPSS_HOP * sizeof(float));
    memmove(c->synL, c->synL + GM_HPSS_HOP, (GM_HPSS_N - GM_HPSS_HOP) * sizeof(float));
    memmove(c->synR, c->synR + GM_HPSS_HOP, (GM_HPSS_N - GM_HPSS_HOP) * sizeof(float));
    memset(c->synL + (GM_HPSS_N - GM_HPSS_HOP), 0, GM_HPSS_HOP * sizeof(float));
    memset(c->synR + (GM_HPSS_N - GM_HPSS_HOP), 0, GM_HPSS_HOP * sizeof(float));
    c->out_read = 0;
}

static void gm_hpss_process_double(gm_hpss_ctx_t *c, double *lBuf, double *rBuf, int frames,
                                   float g_vocal, float g_harm, float g_perc, float back_width, float pae_amt) {
    if (!c || frames <= 0) return;
    for (int i = 0; i < frames; i++) {
        /* Shift hop-ready samples into sliding input window */
        float xL = (float)lBuf[i], xR = (float)rBuf[i];
        if (c->out_read < GM_HPSS_HOP) {
            lBuf[i] = (double)c->readyL[c->out_read];
            rBuf[i] = (double)c->readyR[c->out_read];
            c->out_read++;
        } else {
            lBuf[i] = 0.0; rBuf[i] = 0.0;
        }
        c->inL[GM_HPSS_N - GM_HPSS_HOP + c->in_fill] = xL;
        c->inR[GM_HPSS_N - GM_HPSS_HOP + c->in_fill] = xR;
        c->in_fill++;
        if (c->in_fill >= GM_HPSS_HOP) {
            gm_hpss_process_hop(c, g_vocal, g_harm, g_perc, back_width, pae_amt);
            memmove(c->inL, c->inL + GM_HPSS_HOP, (GM_HPSS_N - GM_HPSS_HOP) * sizeof(float));
            memmove(c->inR, c->inR + GM_HPSS_HOP, (GM_HPSS_N - GM_HPSS_HOP) * sizeof(float));
            c->in_fill = 0;
        }
    }
}

/* JNI exports for StemMixerEngine */
JNIEXPORT jlong JNICALL Java_cn_pulse_player_StemMixerEngine_nativeCreate(JNIEnv *env, jclass cls, jint sampleRate) {
    (void)env; (void)cls;
    return (jlong)(uintptr_t)gm_hpss_create(sampleRate);
}

JNIEXPORT void JNICALL Java_cn_pulse_player_StemMixerEngine_nativeReset(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_hpss_reset((gm_hpss_ctx_t *)(uintptr_t)handle);
}

JNIEXPORT void JNICALL Java_cn_pulse_player_StemMixerEngine_nativeDestroy(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_hpss_destroy((gm_hpss_ctx_t *)(uintptr_t)handle);
}

JNIEXPORT void JNICALL Java_cn_pulse_player_StemMixerEngine_nativeProcess(
        JNIEnv *env, jclass cls, jlong handle, jdoubleArray jL, jdoubleArray jR, jint frames,
        jfloat gVocal, jfloat gHarm, jfloat gPerc, jfloat backWidth, jfloat paeAmt) {
    (void)cls;
    gm_hpss_ctx_t *c = (gm_hpss_ctx_t *)(uintptr_t)handle;
    if (!c || !jL || !jR || frames <= 0) return;
    jdouble *l = (*env)->GetDoubleArrayElements(env, jL, NULL);
    jdouble *r = (*env)->GetDoubleArrayElements(env, jR, NULL);
    if (l && r) gm_hpss_process_double(c, l, r, frames, gVocal, gHarm, gPerc, backWidth, paeAmt);
    if (l) (*env)->ReleaseDoubleArrayElements(env, jL, l, 0);
    if (r) (*env)->ReleaseDoubleArrayElements(env, jR, r, 0);
}

#endif /* GMUSIC_HPSS_H */

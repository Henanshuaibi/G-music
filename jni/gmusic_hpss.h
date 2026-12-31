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

#define GM_HPSS_BARKS 24

static const float GM_BARK_EDGE[GM_HPSS_BARKS + 1] = {
    0.0f, 100.0f, 200.0f, 300.0f, 400.0f, 510.0f, 630.0f, 770.0f,
    920.0f, 1080.0f, 1270.0f, 1480.0f, 1720.0f, 2000.0f, 2320.0f, 2700.0f,
    3150.0f, 3700.0f, 4400.0f, 5300.0f, 6400.0f, 7700.0f, 9500.0f, 12000.0f, 16000.0f
};
static const float GM_BARK_FC[GM_HPSS_BARKS] = {
    50.0f, 150.0f, 250.0f, 350.0f, 455.0f, 570.0f, 700.0f, 845.0f,
    1000.0f, 1175.0f, 1375.0f, 1600.0f, 1860.0f, 2160.0f, 2510.0f, 2925.0f,
    3425.0f, 4050.0f, 4850.0f, 5850.0f, 7050.0f, 8600.0f, 10750.0f, 14000.0f
};
/* Empirical Pestana/Ma/Reiss (JAES 2013) #1 commercial master Bark-band integrated LTAS target (dB rel 1 kHz) */
static const float GM_BARK_LTAS[GM_HPSS_BARKS] = {
    1.2f, 1.5f, 1.0f, 0.4f, 0.1f, 0.0f, 0.0f, 0.0f,
    0.0f, -0.2f, -0.4f, -0.6f, -0.8f, -1.0f, -1.2f, -1.4f,
    -1.6f, -1.9f, -2.2f, -2.6f, -3.1f, -3.7f, -4.4f, -5.2f
};

static int gm_hpss_tbl_ready = 0;
static uint16_t gm_hpss_bitrev[GM_HPSS_N];
static float gm_hpss_tw_re[GM_HPSS_N]; /* stage-contiguous twiddles at offset [half .. 2*half-1] */
static float gm_hpss_tw_im[GM_HPSS_N];
static float gm_hpss_win[GM_HPSS_N];      /* sqrt-Hann for exact 75%-overlap COLA */
static float gm_hpss_win_half[GM_HPSS_N]; /* 0.5 * sqrt-Hann for COLA overlap-add */
static float gm_bark_spread[GM_HPSS_BARKS][GM_HPSS_BARKS]; /* Zwicker asymmetric power spreading */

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

/* Zero-libm IEEE-754 log2f (max error < 1e-4 across positive normal floats) */
static inline float gm_hpss_log2f(float x) {
    if (x <= 1e-30f) return -100.0f;
    uint32_t bits;
    memcpy(&bits, &x, sizeof(bits));
    int exp = (int)((bits >> 23) & 0xffu) - 127;
    uint32_t mbits = (bits & 0x007fffffu) | 0x3f800000u;
    float m;
    memcpy(&m, &mbits, sizeof(m));
    /* Range reduce m in [1,2) around sqrt(2) via t = (m - 1)/(m + 1) -> ln(m) = 2*(t + t^3/3 + t^5/5 + t^7/7) */
    float t = (m - 1.0f) / (m + 1.0f);
    float t2 = t * t;
    float ln_m = 2.0f * t * (1.0f + t2 * (0.33333334f + t2 * (0.20000000f + t2 * 0.14285715f)));
    return (float)exp + ln_m * 1.44269504f;
}

/* Zero-libm IEEE-754 exp2f (max relative error < 1e-4 across [-24, 24]) */
static inline float gm_hpss_exp2f(float x) {
    if (x < -28.0f) return 0.0f;
    if (x > 28.0f) x = 28.0f;
    int xi = (int)x;
    if ((float)xi > x) xi--;
    float f = x - (float)xi; /* f in [0, 1) */
    /* 2^f = exp(f * ln2) via 5th-order Taylor */
    float u = f * 0.69314718f;
    float p = 1.0f + u * (1.0f + u * (0.5f + u * (0.16666667f + u * (0.04166667f + u * 0.00833333f))));
    uint32_t ebits = (uint32_t)(xi + 127) << 23;
    float scale;
    memcpy(&scale, &ebits, sizeof(scale));
    return scale * p;
}

static inline float gm_hpss_pwr_to_db(float p) {
    return 3.01029996f * gm_hpss_log2f(p > 1e-18f ? p : 1e-18f);
}

static inline float gm_hpss_db_to_lin(float db) {
    return gm_hpss_exp2f(db * 0.166096405f);
}

static inline float gm_hpss_clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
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
    /* Zwicker asymmetric cochlear excitation spreading matrix (power domain, excluding self) */
    for (int b = 0; b < GM_HPSS_BARKS; b++) {
        for (int j = 0; j < GM_HPSS_BARKS; j++) {
            if (b == j) {
                gm_bark_spread[b][j] = 0.0f;
            } else if (b > j) {
                /* Upward masking at ~80 dB listening SPL: low frequencies mask higher frequencies (-6.5 dB/Bark) */
                float dz = (float)(b - j);
                float db = -6.5f * dz;
                gm_bark_spread[b][j] = gm_hpss_exp2f(db * 0.33219281f);
            } else {
                /* Downward masking: steeper slope (-22.0 dB/Bark) */
                float dz = (float)(j - b);
                float db = -22.0f * dz;
                gm_bark_spread[b][j] = gm_hpss_exp2f(db * 0.33219281f);
            }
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

    /* v2.20 STFT Primary-Ambient Extraction (PAE) & v2.30 DirAC smoothed auto/cross-spectra */
    float pae_pL[GM_HPSS_BINS], pae_pR[GM_HPSS_BINS];
    float pae_cr[GM_HPSS_BINS], pae_ci[GM_HPSS_BINS];

    /* v2.30 Engine 1: 24-Band Bark Cochlear Veil-Lifter + Percussion-Aware LTAS */
    uint8_t bin_bark[GM_HPSS_BINS];
    uint8_t bin_b0[GM_HPSS_BINS];
    uint8_t bin_b1[GM_HPSS_BINS];
    float bin_bw[GM_HPSS_BINS];
    float bark_fast[GM_HPSS_BARKS];
    float bark_ltas[GM_HPSS_BARKS];
    float bark_gain_db[GM_HPSS_BARKS];
    float bark_prev_mag[GM_HPSS_BINS];
    float bark_perc_ema;
    int bark_active_hops;

    /* v2.30 Engine 3: Phase-Locked Harmonic + Transient Bandwidth Extension */
    float bwe_prevL_r[256], bwe_prevL_i[256];
    float bwe_prevR_r[256], bwe_prevR_i[256];
    float bwe_synL_r[GM_HPSS_BINS], bwe_synL_i[GM_HPSS_BINS];
    float bwe_synR_r[GM_HPSS_BINS], bwe_synR_i[GM_HPSS_BINS];
    float bwe_prev_mag[256];
    float bwe_e_src;
    float bwe_e_hf;
    float bwe_flux_avg;
    uint32_t bwe_rng;

    /* v2.40 Engine 7 (513-Bin Soothe2-Class Resonance Melter) & Engine 8 (STFT Blind Dereverb) */
    float soothe_db[GM_HPSS_BINS];
    float drv_pwr[6][GM_HPSS_BINS];
    float drv_late[GM_HPSS_BINS];
    float drv_gain[GM_HPSS_BINS];
    int drv_pos;
} gm_hpss_ctx_t;

static void gm_hpss_init_bark_map(gm_hpss_ctx_t *c) {
    float bin_hz = (float)c->sample_rate / (float)GM_HPSS_N;
    for (int k = 0; k < GM_HPSS_BINS; k++) {
        float f = (float)k * bin_hz;
        int b = GM_HPSS_BARKS - 1;
        for (int i = 0; i < GM_HPSS_BARKS; i++) {
            if (f < GM_BARK_EDGE[i + 1]) { b = i; break; }
        }
        c->bin_bark[k] = (uint8_t)b;
        /* Linear interpolation indices between adjacent Bark center frequencies */
        if (f <= GM_BARK_FC[0]) {
            c->bin_b0[k] = 0; c->bin_b1[k] = 0; c->bin_bw[k] = 0.0f;
        } else if (f >= GM_BARK_FC[GM_HPSS_BARKS - 1]) {
            c->bin_b0[k] = GM_HPSS_BARKS - 1; c->bin_b1[k] = GM_HPSS_BARKS - 1; c->bin_bw[k] = 0.0f;
        } else {
            int j = 0;
            while (j < GM_HPSS_BARKS - 2 && f > GM_BARK_FC[j + 1]) j++;
            c->bin_b0[k] = (uint8_t)j;
            c->bin_b1[k] = (uint8_t)(j + 1);
            c->bin_bw[k] = (f - GM_BARK_FC[j]) / (GM_BARK_FC[j + 1] - GM_BARK_FC[j]);
        }
    }
}

static void gm_hpss_reset(gm_hpss_ctx_t *c) {
    if (!c) return;
    int sr = c->sample_rate;
    memset(c, 0, sizeof(*c));
    c->sample_rate = sr;
    c->out_read = GM_HPSS_HOP;
    c->bwe_rng = 0x51a7c3d9u;
    for (int k = 0; k < GM_HPSS_BINS; k++) c->drv_gain[k] = 1.0f;
    gm_hpss_init_bark_map(c);
}

static gm_hpss_ctx_t *gm_hpss_create(int sample_rate) {
    gm_hpss_init_tables();
    gm_hpss_ctx_t *c = (gm_hpss_ctx_t *)calloc(1, sizeof(gm_hpss_ctx_t));
    if (!c) return NULL;
    c->sample_rate = sample_rate > 8000 ? sample_rate : 48000;
    c->out_read = GM_HPSS_HOP;
    c->bwe_rng = 0x51a7c3d9u;
    for (int k = 0; k < GM_HPSS_BINS; k++) c->drv_gain[k] = 1.0f;
    gm_hpss_init_bark_map(c);
    return c;
}

static void gm_hpss_destroy(gm_hpss_ctx_t *c) {
    free(c);
}

static inline float gm_hpss_rand_pm1(uint32_t *st) {
    uint32_t x = *st;
    x ^= x << 13; x ^= x >> 17; x ^= x << 5;
    *st = x;
    return ((float)(x & 0x00ffffffu) * (1.0f / 8388608.0f)) - 1.0f;
}

static void gm_hpss_process_hop(gm_hpss_ctx_t *c, float g_vocal, float g_harm, float g_perc,
                                float back_width, float pae_amt,
                                float veil_amt, float dirac3d_amt, float bwe_amt,
                                float soothe_amt, float derev_amt, float sub_align_amt) {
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

    const float bw = gm_hpss_clampf(back_width, 0.0f, 1.0f);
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

    /* 2. Analyze the CENTER frame (slot - GM_HPSS_HALF_T) */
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
    const float pae = gm_hpss_clampf(pae_amt, 0.0f, 1.35f);
    const float veil = gm_hpss_clampf(veil_amt, 0.0f, 1.5f);
    const float d3d = gm_hpss_clampf(dirac3d_amt, 0.0f, 1.5f);
    const float bwe = (c->sample_rate >= 40000) ? gm_hpss_clampf(bwe_amt, 0.0f, 1.5f) : 0.0f;
    const float soothe = gm_hpss_clampf(soothe_amt, 0.0f, 1.5f);
    const float derev = gm_hpss_clampf(derev_amt, 0.0f, 1.5f);
    const float sub_align = gm_hpss_clampf(sub_align_amt, 0.0f, 1.5f);
    const int do_pae = pae > 0.001f;
    const int do_veil = veil > 0.001f;
    const int do_dirac = d3d > 0.001f;
    const int do_bwe = bwe > 0.001f;
    const int do_soothe = soothe > 0.001f;
    const int do_derev = derev > 0.001f;
    const int do_sub_align = sub_align > 0.001f;

    /* Pass 2a: HPSS Stem Separation -> outL/outR */
    for (int k = 0; k < GM_HPSS_BINS; k++) {
        float yLr, yLi, yRr, yRi;
        if (stems_unity) {
            yLr = cLr[k]; yLi = cLi[k]; yRr = cRr[k]; yRi = cRi[k];
        } else {
            float f = (float)k * bin_hz;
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
        c->outL_re[k] = yLr; c->outL_im[k] = yLi;
        c->outR_re[k] = yRr; c->outR_im[k] = yRi;
    }

    /* Pass 2b: v2.30 Engine 1 — 24-Band Bark Cochlear Veil-Lifter + Percussion-Aware LTAS
     * (Moore & Glasberg JASA; Hafezi & Reiss JAES 2015; Pestana/Ma/Reiss JAES 2013; Elowsson AES 2017) */
    if (do_veil) {
        float b_pwr[GM_HPSS_BARKS];
        memset(b_pwr, 0, sizeof(b_pwr));
        float total_pwr = 0.0f, flux_pos = 0.0f, mag_sum = 0.0f;
        for (int k = 1; k < GM_HPSS_BINS; k++) {
            float yLr = c->outL_re[k], yLi = c->outL_im[k];
            float yRr = c->outR_re[k], yRi = c->outR_im[k];
            float p = 0.5f * (yLr * yLr + yLi * yLi + yRr * yRr + yRi * yRi);
            b_pwr[c->bin_bark[k]] += p;
            total_pwr += p;
            float m = gm_hpss_sqrtf(p);
            float dm = m - c->bark_prev_mag[k];
            if (dm > 0.0f) flux_pos += dm;
            c->bark_prev_mag[k] = m;
            mag_sum += m;
        }
        if (total_pwr > 1e-10f) {
            float perc_inst = gm_hpss_clampf((flux_pos / (mag_sum + 1e-6f)) * 2.2f, 0.0f, 1.0f);
            c->bark_perc_ema += 0.03f * (perc_inst - c->bark_perc_ema);
            if (c->bark_active_hops < 120) c->bark_active_hops++;
        }
        float fast_db[GM_HPSS_BARKS], ltas_db[GM_HPSS_BARKS];
        float peak_db = -120.0f;
        for (int b = 0; b < GM_HPSS_BARKS; b++) {
            c->bark_fast[b] += 0.16f * (b_pwr[b] - c->bark_fast[b]);
            if (total_pwr > 1e-10f) {
                float a_lt = c->bark_active_hops < 16 ? 0.15f : 0.0045f;
                c->bark_ltas[b] += a_lt * (b_pwr[b] - c->bark_ltas[b]);
            }
            fast_db[b] = gm_hpss_pwr_to_db(c->bark_fast[b]);
            ltas_db[b] = gm_hpss_pwr_to_db(c->bark_ltas[b]);
            if (fast_db[b] > peak_db) peak_db = fast_db[b];
        }
        float ltas_anchor = 0.0f, ltas_ref_avg = 0.0f;
        int anchor_cnt = 0;
        for (int b = 5; b <= 17; b++) {
            if (ltas_db[b] > peak_db - 45.0f) {
                ltas_anchor += ltas_db[b];
                ltas_ref_avg += GM_BARK_LTAS[b];
                anchor_cnt++;
            }
        }
        if (anchor_cnt > 0) {
            ltas_anchor = (ltas_anchor - ltas_ref_avg) / (float)anchor_cnt;
        }
        float ltas_conf = (float)c->bark_active_hops / 55.0f;
        if (ltas_conf > 1.0f) ltas_conf = 1.0f;
        float perc_shift = c->bark_perc_ema - 0.35f;

        float raw_db[GM_HPSS_BARKS];
        float w_sum = 0.0f, g_w_sum = 0.0f;
        for (int b = 0; b < GM_HPSS_BARKS; b++) {
            float m_ext = 1e-18f;
            for (int j = 0; j < GM_HPSS_BARKS; j++) {
                m_ext += c->bark_fast[j] * gm_bark_spread[b][j];
            }
            float mask_db = gm_hpss_pwr_to_db(m_ext);

            /* Power-domain local spectral neighborhood average (2 Bark either side, excluding self) */
            float loc_p = 0.0f; int lc = 0;
            for (int d = -2; d <= 2; d++) {
                int idx = b + d;
                if (d != 0 && idx >= 0 && idx < GM_HPSS_BARKS) { loc_p += c->bark_fast[idx]; lc++; }
            }
            float loc_db = lc > 0 ? gm_hpss_pwr_to_db(loc_p / (float)lc) : fast_db[b];

            float unmask_db = 0.0f;
            if (b >= 1 && fast_db[b] > peak_db - 48.0f && fast_db[b] > -75.0f) {
                float gap = (mask_db + 10.5f) - fast_db[b];
                if (gap > 0.0f) unmask_db = gm_hpss_clampf(gap * 0.42f, 0.0f, 4.4f);
                if (b == 1) unmask_db *= 0.45f;
            }

            float tame_db = 0.0f;
            float excess = fast_db[b] - (loc_db + 2.0f);
            if (excess > 0.0f && fast_db[b] > peak_db - 14.0f) {
                float sc = (b >= 1 && b <= 4) ? 0.44f : ((b >= 13 && b <= 20) ? 0.36f : (b == 0 ? 0.14f : 0.24f));
                float tame_max = (b >= 1 && b <= 4) ? 4.2f : ((b >= 13 && b <= 20) ? 3.6f : (b == 0 ? 1.6f : 2.6f));
                tame_db = gm_hpss_clampf(excess * sc, 0.0f, tame_max);
            }

            float ltas_nudge = 0.0f;
            if (anchor_cnt >= 3 && ltas_db[b] > peak_db - 34.0f && b >= 1) {
                float targ = GM_BARK_LTAS[b];
                if (b >= 18) targ -= perc_shift * 1.6f; /* Percussion-conditioned HF smoothness */
                else if (b >= 1 && b <= 3) targ -= perc_shift * 1.0f;
                float err = (targ + ltas_anchor) - ltas_db[b];
                ltas_nudge = gm_hpss_clampf(err * 0.26f, -2.4f, 2.4f) * ltas_conf;
            }

            float gd = gm_hpss_clampf((unmask_db - tame_db + ltas_nudge) * veil, -6.0f, 5.4f);
            raw_db[b] = gd;
            if (b >= 1 && b <= 21) {
                float w = c->bark_fast[b];
                w_sum += w;
                g_w_sum += w * gd;
            }
        }
        /* Loudness-conserving normalization (honest contrast, zero fake loudness boost) */
        float norm_db = (w_sum > 1e-12f) ? gm_hpss_clampf(g_w_sum / w_sum, -3.2f, 3.2f) : 0.0f;
        float band_lin[GM_HPSS_BARKS];
        for (int b = 0; b < GM_HPSS_BARKS; b++) {
            float target_db = gm_hpss_clampf(raw_db[b] - norm_db, -6.2f, 5.6f);
            c->bark_gain_db[b] += 0.22f * (target_db - c->bark_gain_db[b]);
            band_lin[b] = gm_hpss_db_to_lin(c->bark_gain_db[b]);
        }
        for (int k = 1; k < GM_HPSS_BINS; k++) {
            float g0 = band_lin[c->bin_b0[k]];
            float g1 = band_lin[c->bin_b1[k]];
            float g = g0 + c->bin_bw[k] * (g1 - g0);
            c->outL_re[k] *= g; c->outL_im[k] *= g;
            c->outR_re[k] *= g; c->outR_im[k] *= g;
        }
    }

    /* Pass 2b2: v2.40 Engine 7 — 513-Bin Soothe2-Class ERB-Scaled Adaptive Resonance & Roughness Melter
     * (Glasberg & Moore ERB critical-band scale; Zwicker/Fastl roughness; Herbst Music Perception 2019; runs BEFORE BWE!) */
    if (do_soothe) {
        float sp[GM_HPSS_BINS], sd[GM_HPSS_BINS];
        int s_lo = (int)(2200.0f / bin_hz);
        if (s_lo < 5) s_lo = 5;
        int s_hi = (int)(11500.0f / bin_hz);
        if (s_hi > GM_HPSS_BINS - 6) s_hi = GM_HPSS_BINS - 6;
        int p_lo = s_lo - 20; if (p_lo < 0) p_lo = 0;
        int p_hi = s_hi + 20; if (p_hi >= GM_HPSS_BINS) p_hi = GM_HPSS_BINS - 1;
        float s_peak = -120.0f;
        for (int k = p_lo; k <= p_hi; k++) {
            float yLr = c->outL_re[k], yLi = c->outL_im[k];
            float yRr = c->outR_re[k], yRi = c->outR_im[k];
            float p = 0.5f * (yLr * yLr + yLi * yLi + yRr * yRr + yRi * yRi);
            sp[k] = p;
            float d = gm_hpss_pwr_to_db(p);
            sd[k] = d;
            if (k >= s_lo && k <= s_hi && d > s_peak) s_peak = d;
        }
        float max_cut = 7.8f * soothe;
        if (max_cut > 10.5f) max_cut = 10.5f;
        for (int k = s_lo; k <= s_hi; k++) {
            /* ERB-proportional flanking stride (~1 ERB width from 2.2 kHz to 11.5 kHz, catches wide 6-9 kHz sibilance peaks!) */
            int st = (int)(0.036f * (float)k);
            if (st < 1) st = 1;
            else if (st > 4) st = 4;
            while (st > 1 && (k - 5 * st < p_lo || k + 5 * st > p_hi)) st--;
            float fp = sp[k - 5 * st] + sp[k - 4 * st] + sp[k - 3 * st] + sp[k - 2 * st]
                     + sp[k + 2 * st] + sp[k + 3 * st] + sp[k + 4 * st] + sp[k + 5 * st];
            float env_db = gm_hpss_pwr_to_db(fp * 0.125f);
            float f = (float)k * bin_hz;
            float w_ear = 1.0f;
            if (f < 2800.0f) w_ear = gm_hpss_clampf((f - 2200.0f) / 600.0f, 0.0f, 1.0f);
            else if (f > 8000.0f) w_ear = 1.0f - 0.55f * (f - 8000.0f) / 3500.0f;
            float prot = sd[k] - env_db;
            float targ_cut = 0.0f;
            if (sd[k] > s_peak - 38.0f && sd[k] > -72.0f && prot > 5.5f) {
                targ_cut = -gm_hpss_clampf((prot - 5.5f) * 0.62f * w_ear * soothe, 0.0f, max_cut);
            }
            float a = (targ_cut < c->soothe_db[k]) ? 0.45f : 0.14f;
            c->soothe_db[k] += a * (targ_cut - c->soothe_db[k]);
            if (c->soothe_db[k] < -0.02f) {
                float g = gm_hpss_db_to_lin(c->soothe_db[k]);
                c->outL_re[k] *= g; c->outL_im[k] *= g;
                c->outR_re[k] *= g; c->outR_im[k] *= g;
            }
        }
    }

    /* Pass 2c: v2.30 Engine 3 — STFT Phase-Locked 2x Harmonic + Transient Bandwidth Extension
     * (Nagel & Disch IEEE ICASSP 2009 / Fraunhofer eSBR; Moliner, Ramo & Valimaki DAFx 2020) */
    if (do_bwe) {
        int s_lo = (int)(5000.0f / bin_hz);
        if (s_lo < 2) s_lo = 2;
        float f_src_hi = (float)c->sample_rate * 0.44f * 0.5f;
        if (f_src_hi > 10100.0f) f_src_hi = 10100.0f;
        int s_hi = (int)(f_src_hi / bin_hz);
        if (s_hi > 253) s_hi = 253;
        int hf_lo = (int)(12000.0f / bin_hz);
        int hf_hi = (int)(18500.0f / bin_hz);
        if (hf_hi >= GM_HPSS_BINS - 1) hf_hi = GM_HPSS_BINS - 2;
        if (hf_lo < s_hi) hf_lo = s_hi;

        float e_src_now = 0.0f, e_hf_now = 0.0f, flux_now = 0.0f;
        int src_cnt = 0, hf_cnt = 0;
        for (int s = s_lo; s <= s_hi; s++) {
            float p = 0.5f * (c->outL_re[s] * c->outL_re[s] + c->outL_im[s] * c->outL_im[s]
                            + c->outR_re[s] * c->outR_re[s] + c->outR_im[s] * c->outR_im[s]);
            e_src_now += p; src_cnt++;
            float m = gm_hpss_sqrtf(p);
            float dm = m - c->bwe_prev_mag[s];
            if (dm > 0.0f) flux_now += dm;
            c->bwe_prev_mag[s] = m;
        }
        for (int k = hf_lo; k <= hf_hi; k++) {
            float p = 0.5f * (c->outL_re[k] * c->outL_re[k] + c->outL_im[k] * c->outL_im[k]
                            + c->outR_re[k] * c->outR_re[k] + c->outR_im[k] * c->outR_im[k]);
            e_hf_now += p; hf_cnt++;
        }
        float avg_src = src_cnt > 0 ? e_src_now / (float)src_cnt : 0.0f;
        float avg_hf  = hf_cnt  > 0 ? e_hf_now  / (float)hf_cnt  : 0.0f;
        c->bwe_e_src += 0.08f * (avg_src - c->bwe_e_src);
        c->bwe_e_hf  += 0.08f * (avg_hf  - c->bwe_e_hf);
        c->bwe_flux_avg += 0.06f * (flux_now - c->bwe_flux_avg);

        /* Adaptive deficit: full restoration on band-limited streams, silky micro-air on lossless */
        float hf_ratio = c->bwe_e_hf / (c->bwe_e_src + 1e-12f);
        float deficit = gm_hpss_clampf(1.0f - hf_ratio * 2.4f, 0.24f, 1.0f);

        /* 1) Pure-algebraic phase-locked 2x harmonic continuation (zero atan2/sin/cos!) */
        for (int s = s_lo; s <= s_hi; s++) {
            int k = s << 1;
            if (k >= GM_HPSS_BINS - 1) break;
            float f_dst = (float)k * bin_hz;
            float roll = gm_hpss_clampf(0.24f * (10000.0f / (f_dst + 1.0f)), 0.08f, 0.24f);
            float scale = roll * bwe * deficit;

            /* Left channel 2x harmonic */
            float lr = c->outL_re[s], li = c->outL_im[s];
            float magL = gm_hpss_sqrtf(lr * lr + li * li);
            if (magL > 1e-6f) {
                float invL = 1.0f / magL;
                float ur = lr * invL, ui = li * invL;
                float pr = c->bwe_prevL_r[s], pi = c->bwe_prevL_i[s];
                c->bwe_prevL_r[s] = ur; c->bwe_prevL_i[s] = ui;
                float dr = ur * pr + ui * pi;
                float di = ui * pr - ur * pi;
                /* Double the phase advance: (dr + j*di)^2 */
                float d2r = dr * dr - di * di;
                float d2i = 2.0f * dr * di;
                float sr = c->bwe_synL_r[k], si = c->bwe_synL_i[k];
                if (sr * sr + si * si < 0.25f) {
                    sr = ur * ur - ui * ui;
                    si = 2.0f * ur * ui;
                } else {
                    float nr = sr * d2r - si * d2i;
                    float ni = sr * d2i + si * d2r;
                    float nm = gm_hpss_sqrtf(nr * nr + ni * ni) + 1e-9f;
                    sr = nr / nm; si = ni / nm;
                }
                c->bwe_synL_r[k] = sr; c->bwe_synL_i[k] = si;
                float curL = gm_hpss_sqrtf(c->outL_re[k] * c->outL_re[k] + c->outL_im[k] * c->outL_im[k]);
                float addL = magL * scale - 0.75f * curL;
                if (addL > 0.0f) {
                    c->outL_re[k] += sr * addL;
                    c->outL_im[k] += si * addL;
                }
            } else {
                c->bwe_prevL_r[s] = 1.0f; c->bwe_prevL_i[s] = 0.0f;
                c->bwe_synL_r[k] = 0.0f;  c->bwe_synL_i[k] = 0.0f;
            }

            /* Right channel 2x harmonic */
            float rr = c->outR_re[s], ri = c->outR_im[s];
            float magR = gm_hpss_sqrtf(rr * rr + ri * ri);
            if (magR > 1e-6f) {
                float invR = 1.0f / magR;
                float ur = rr * invR, ui = ri * invR;
                float pr = c->bwe_prevR_r[s], pi = c->bwe_prevR_i[s];
                c->bwe_prevR_r[s] = ur; c->bwe_prevR_i[s] = ui;
                float dr = ur * pr + ui * pi;
                float di = ui * pr - ur * pi;
                float d2r = dr * dr - di * di;
                float d2i = 2.0f * dr * di;
                float sr = c->bwe_synR_r[k], si = c->bwe_synR_i[k];
                if (sr * sr + si * si < 0.25f) {
                    sr = ur * ur - ui * ui;
                    si = 2.0f * ur * ui;
                } else {
                    float nr = sr * d2r - si * d2i;
                    float ni = sr * d2i + si * d2r;
                    float nm = gm_hpss_sqrtf(nr * nr + ni * ni) + 1e-9f;
                    sr = nr / nm; si = ni / nm;
                }
                c->bwe_synR_r[k] = sr; c->bwe_synR_i[k] = si;
                float curR = gm_hpss_sqrtf(c->outR_re[k] * c->outR_re[k] + c->outR_im[k] * c->outR_im[k]);
                float addR = magR * scale - 0.75f * curR;
                if (addR > 0.0f) {
                    c->outR_re[k] += sr * addR;
                    c->outR_im[k] += si * addR;
                }
            } else {
                c->bwe_prevR_r[s] = 1.0f; c->bwe_prevR_i[s] = 0.0f;
                c->bwe_synR_r[k] = 0.0f;  c->bwe_synR_i[k] = 0.0f;
            }
        }

        /* 2) Disentangled percussive transient air (only fires on genuine onset bursts, zero steady hiss!) */
        float trans = 0.0f;
        if (flux_now > 1e-4f && avg_src > 1e-10f) {
            float ratio = flux_now / (c->bwe_flux_avg + 1e-5f);
            trans = gm_hpss_clampf((ratio - 1.32f) * 0.65f, 0.0f, 1.0f);
        }
        if (trans > 0.01f) {
            float base_amp = gm_hpss_sqrtf(avg_src) * trans * bwe * deficit * 0.24f;
            int t_lo = (int)(10500.0f / bin_hz);
            int t_hi = (int)(19500.0f / bin_hz);
            if (t_lo < 2) t_lo = 2;
            if (t_hi >= GM_HPSS_BINS - 1) t_hi = GM_HPSS_BINS - 2;
            for (int k = t_lo; k <= t_hi; k++) {
                float f_t = (float)k * bin_hz;
                float env = gm_hpss_clampf(10500.0f / (f_t + 1.0f), 0.35f, 1.0f);
                float amp = base_amp * env;
                float curL = gm_hpss_sqrtf(c->outL_re[k] * c->outL_re[k] + c->outL_im[k] * c->outL_im[k]);
                float curR = gm_hpss_sqrtf(c->outR_re[k] * c->outR_re[k] + c->outR_im[k] * c->outR_im[k]);
                float addL = amp - 0.70f * curL;
                float addR = amp - 0.70f * curR;
                if (addL > 0.0f) {
                    c->outL_re[k] += gm_hpss_rand_pm1(&c->bwe_rng) * addL;
                    c->outL_im[k] += gm_hpss_rand_pm1(&c->bwe_rng) * addL;
                }
                if (addR > 0.0f) {
                    c->outR_re[k] += gm_hpss_rand_pm1(&c->bwe_rng) * addR;
                    c->outR_im[k] += gm_hpss_rand_pm1(&c->bwe_rng) * addR;
                }
            }
        }
    }

    /* Pass 2d: Shared Coherence — v2.40 <135Hz Bass Phase Align + STFT Blind Dereverb
     * + v2.20 PAE + v2.30/v2.40 DirAC 3D Azimuth ITD/ILD + Baumgartner/Blauert Vertical Elevation Dome */
    if (do_pae || do_dirac || do_derev || do_sub_align) {
        const float pae_alpha = 0.09f;
        const float amb_raw = d3d > pae ? d3d : pae;
        const float amb_eff = amb_raw > 1.28f ? 1.28f : amb_raw;
        const float amb_gain = 1.0f + (do_dirac ? (0.62f * amb_eff) : (0.60f * pae));
        const float amb_ang = do_dirac ? (0.48f * amb_eff) : (0.42f * pae);
        const float pae_cos = (do_pae || do_dirac) ? (float)gm_math_cos((double)amb_ang) : 1.0f;
        const float pae_sin = (do_pae || do_dirac) ? (float)gm_math_sin((double)amb_ang) : 0.0f;
        const float elev_scale = d3d > 1.30f ? 1.30f : d3d;
        const int drv_slot = c->drv_pos;
        const int drv_old = (drv_slot + 1) % 6;

        for (int k = 0; k < GM_HPSS_BINS; k++) {
            float f = (float)k * bin_hz;
            float yLr = c->outL_re[k], yLi = c->outL_im[k];
            float yRr = c->outR_re[k], yRi = c->outR_im[k];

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
            float geo = gm_hpss_sqrtf(sPL * sPR);

            /* 2d-i: v2.40 <135 Hz Stereo Bass Phase-Coherency Alignment (zero-atan2 algebraic rotation) */
            if (do_sub_align && f >= 25.0f && f <= 135.0f) {
                float mag_c = gm_hpss_sqrtf(sCr * sCr + sCi * sCi);
                if (geo > 1e-10f && mag_c > 1e-10f) {
                    float cos_d = sCr / (geo + 1e-12f);
                    if (cos_d < 0.78f) {
                        float ur = sCr / mag_c, ui = sCi / mag_c;
                        float rotRr = yRr * ur - yRi * ui;
                        float rotRi = yRr * ui + yRi * ur;
                        float taper = (f > 100.0f) ? (135.0f - f) / 35.0f : 1.0f;
                        float al = gm_hpss_clampf((0.78f - cos_d) * 1.25f, 0.0f, 1.0f)
                                 * gm_hpss_clampf(sub_align, 0.0f, 1.0f) * taper;
                        float nRr = (1.0f - al) * yRr + al * rotRr;
                        float nRi = (1.0f - al) * yRi + al * rotRi;
                        float nMag = gm_hpss_sqrtf(nRr * nRr + nRi * nRi);
                        float oMag = gm_hpss_sqrtf(pR);
                        if (nMag > 1e-8f) {
                            float sc = oMag / nMag;
                            yRr = nRr * sc; yRi = nRi * sc;
                        } else {
                            yRr = rotRr; yRi = rotRi;
                        }
                        c->outR_re[k] = yRr; c->outR_im[k] = yRi;
                    }
                }
            }

            float psi = gm_hpss_sqrtf(sCr * sCr + sCi * sCi) / (geo + 1e-12f);
            if (psi > 1.0f) psi = 1.0f;

            /* 2d-ii: v2.40 Engine 8 — STFT Blind Dereverberation (Habets 2009 / Lemercier 2024 freq-dependent T60 x Pulkki diffuseness gate) */
            if (do_derev && f >= 160.0f && f <= 16000.0f) {
                float s_bin = 0.5f * (sPL + sPR);
                float p_del = c->drv_pwr[drv_old][k];
                c->drv_pwr[drv_slot][k] = s_bin;
                /* Real room acoustics: HF decays faster than low-mid boxiness (T60(8kHz) ~ 0.45 * T60(500Hz)) */
                float hf_t = gm_hpss_clampf((f - 1500.0f) / 14500.0f, 0.0f, 1.0f);
                float dec_f = 0.925f - 0.095f * hf_t;
                float l_dec = dec_f * c->drv_late[k];
                float l_inj = 0.90f * p_del;
                c->drv_late[k] = l_dec > l_inj ? l_dec : l_inj;
                float diff_w = gm_hpss_clampf(((1.0f - psi) - 0.12f) * 1.65f, 0.0f, 1.0f);
                float f_w = 1.0f;
                if (f < 280.0f) f_w = (f - 160.0f) / 120.0f;
                else if (f > 13000.0f) f_w = (16000.0f - f) / 3000.0f;
                float t_rev = (s_bin > 1e-12f)
                    ? gm_hpss_clampf(c->drv_late[k] / (s_bin + 1e-12f), 0.0f, 1.0f) : 0.0f;
                float rev_frac = diff_w * (0.45f + 0.55f * t_rev);
                float g_floor = gm_hpss_clampf(1.0f - 0.72f * derev, 0.20f, 0.92f);
                float g_raw = 1.0f - 0.80f * derev * rev_frac * f_w;
                float g_targ = g_raw < g_floor ? g_floor : g_raw;
                c->drv_gain[k] += ((g_targ > c->drv_gain[k]) ? 0.55f : 0.26f) * (g_targ - c->drv_gain[k]);
                float dg = c->drv_gain[k];
                yLr *= dg; yLi *= dg; yRr *= dg; yRi *= dg;
                c->outL_re[k] = yLr; c->outL_im[k] = yLi;
                c->outR_re[k] = yRr; c->outR_im[k] = yRi;
            }

            /* 2d-iii: PAE + DirAC 3D Woodworth ITD/ILD + Blauert 7.6k/10.6k Dome & JASA 2026 1kHz Front-Back Anchor */
            if ((do_pae || do_dirac) && f >= 160.0f && f <= 14500.0f) {
                float sumP = sPL + sPR + 1e-12f;
                float bal = (2.0f * geo) / sumP;
                float om = 1.0f - psi;
                float w_amb = bal * om * gm_hpss_sqrtf(om);
                if (f < 280.0f) w_amb *= (f - 160.0f) / 120.0f;
                else if (f > 12000.0f) w_amb *= (14500.0f - f) / 2500.0f;
                float w_dir = 1.0f - w_amb;

                float dLr = yLr * w_dir, dLi = yLi * w_dir;
                float dRr = yRr * w_dir, dRi = yRi * w_dir;

                if (do_dirac) {
                    /* Panning azimuth in [-1 (Right) .. +1 (Left)] */
                    float pan = (sPL - sPR) / sumP;
                    float apan = pan >= 0.0f ? pan : -pan;
                    if (apan > 0.10f) {
                        float lat = ((apan - 0.10f) / 0.90f) * d3d;
                        if (lat > 1.22f) lat = 1.22f;
                        /* Woodworth head-shadow ILD above 650 Hz + subtle outer-ear pinna cue at 7-9.5 kHz */
                        float hf_sh = gm_hpss_clampf((f - 650.0f) / 2200.0f, 0.0f, 1.0f);
                        float pinna = 0.0f;
                        if (f > 6200.0f && f < 10200.0f) {
                            float dp = (f - 8200.0f) * (1.0f / 2000.0f);
                            pinna = 1.0f - dp * dp;
                        }
                        float g_far  = (1.0f - 0.28f * lat * hf_sh) * (1.0f - 0.12f * lat * pinna);
                        float g_near = (1.0f + 0.09f * lat * hf_sh) * (1.0f + 0.09f * lat * pinna);

                        /* Duplex-theory ITD phase delay on contralateral ear (smoothly active 160 Hz .. 4.5 kHz) */
                        float itd_env = 1.0f;
                        if (f < 260.0f) itd_env = (f - 160.0f) / 100.0f;
                        else if (f > 3600.0f) itd_env = gm_hpss_clampf((5200.0f - f) / 1600.0f, 0.0f, 1.0f);
                        float tau = 0.00036f * lat * itd_env;
                        double phi = -GM_HQ_TWO_PI * (double)f * (double)tau;
                        float cs = (float)gm_math_cos(phi);
                        float sn = (float)gm_math_sin(phi);

                        /* Woodworth acoustic head-diffraction cross-arrival into contralateral ear */
                        float x_lp = 1.0f / (1.0f + (f / 1450.0f) * (f / 1450.0f));
                        float x_gain = 0.24f * lat * (0.28f + 0.72f * x_lp);
                        float dry_balance = 1.0f - 0.14f * lat * x_lp;

                        if (pan > 0.0f) {
                            float sLr = dLr, sLi = dLi;
                            dLr = sLr * g_near * dry_balance;
                            dLi = sLi * g_near * dry_balance;
                            float fr = dRr * g_far + sLr * x_gain;
                            float fi = dRi * g_far + sLi * x_gain;
                            dRr = fr * cs - fi * sn;
                            dRi = fr * sn + fi * cs;
                        } else {
                            float sRr = dRr, sRi = dRi;
                            dRr = sRr * g_near * dry_balance;
                            dRi = sRi * g_near * dry_balance;
                            float fl = dLr * g_far + sRr * x_gain;
                            float fi = dLi * g_far + sRi * x_gain;
                            dLr = fl * cs - fi * sn;
                            dLi = fl * sn + fi * cs;
                        }
                    }
                    if (apan < 0.25f) {
                        /* JASA Mar 2026 (159(3):1906): suppress Blauert 1 kHz rear-confusion anomaly & gently anchor center frontal vocals */
                        float fw = (0.25f - apan) * 4.0f * elev_scale;
                        float f_db = 0.0f;
                        if (f > 750.0f && f < 1450.0f) {
                            float u = (f - 1050.0f) * (1.0f / 400.0f);
                            f_db -= 0.75f * fw * (1.0f - u * u);
                        } else if (f > 2400.0f && f < 4600.0f) {
                            float u = (f - 3500.0f) * (1.0f / 1100.0f);
                            f_db += 0.55f * fw * (1.0f - u * u);
                        }
                        if (f_db != 0.0f) {
                            float fg = gm_hpss_db_to_lin(f_db);
                            dLr *= fg; dLi *= fg; dRr *= fg; dRi *= fg;
                        }
                    }
                }

                float elev_g = 1.0f;
                if (do_dirac) {
                    float elev_db = 0.0f;
                    /* Blauert overhead directional band (6.0-9.2 kHz, peak 7.6 kHz) + rear-confusion notch (10.6 kHz) */
                    if (f > 6000.0f && f < 9200.0f) {
                        float u = (f - 7600.0f) * (1.0f / 1600.0f);
                        elev_db += 1.8f * elev_scale * (1.0f - u * u);
                    }
                    if (f > 9200.0f && f < 12000.0f) {
                        float u = (f - 10600.0f) * (1.0f / 1400.0f);
                        elev_db -= 1.8f * elev_scale * (1.0f - u * u);
                    }
                    if (elev_db != 0.0f) elev_g = gm_hpss_db_to_lin(elev_db);
                }
                float a_gain = w_amb * amb_gain * elev_g;
                float aLr = yLr * a_gain, aLi = yLi * a_gain;
                float aRr = yRr * a_gain, aRi = yRi * a_gain;
                float sn = (k & 1) ? pae_sin : -pae_sin;
                c->outL_re[k] = dLr + (aLr * pae_cos - aLi * sn);
                c->outL_im[k] = dLi + (aLr * sn + aLi * pae_cos);
                c->outR_re[k] = dRr + (aRr * pae_cos + aRi * sn);
                c->outR_im[k] = dRi + (-aRr * sn + aRi * pae_cos);
            }
        }
        if (do_derev) c->drv_pos = (c->drv_pos + 1) % 6;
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
                                   float g_vocal, float g_harm, float g_perc, float back_width,
                                   float pae_amt, float veil_amt, float dirac3d_amt, float bwe_amt,
                                   float soothe_amt, float derev_amt, float sub_align_amt) {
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
            gm_hpss_process_hop(c, g_vocal, g_harm, g_perc, back_width, pae_amt,
                                veil_amt, dirac3d_amt, bwe_amt, soothe_amt, derev_amt, sub_align_amt);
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
        jfloat gVocal, jfloat gHarm, jfloat gPerc, jfloat backWidth, jfloat paeAmt,
        jfloat veilAmt, jfloat dirac3dAmt, jfloat bweAmt,
        jfloat sootheAmt, jfloat derevAmt, jfloat subAlignAmt) {
    (void)cls;
    gm_hpss_ctx_t *c = (gm_hpss_ctx_t *)(uintptr_t)handle;
    if (!c || !jL || !jR || frames <= 0) return;
    jdouble *l = (*env)->GetDoubleArrayElements(env, jL, NULL);
    jdouble *r = (*env)->GetDoubleArrayElements(env, jR, NULL);
    if (l && r) gm_hpss_process_double(c, l, r, frames, gVocal, gHarm, gPerc, backWidth, paeAmt,
                                       veilAmt, dirac3dAmt, bweAmt, sootheAmt, derevAmt, subAlignAmt);
    if (l) (*env)->ReleaseDoubleArrayElements(env, jL, l, 0);
    if (r) (*env)->ReleaseDoubleArrayElements(env, jR, r, 0);
}

#endif /* GMUSIC_HPSS_H */

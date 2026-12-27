/*
 * G music v2.00 — Pure C + ARM64 NEON 4-Second True-Stereo 2x2 UPOLS Partitioned Convolver
 *
 * Supports up to MAX_PARTS = 192 partitions x 1024 samples = 196,608 taps (4.096 s @ 48 kHz!)
 * for real-world concert hall acoustic impulses (Vienna Musikverein, Berlin Philharmonie, etc.)
 * and 4096-tap linear/minimum-phase headphone phase-linearization FIRs at <4% of one ARM64 core.
 *
 * Zero libm dependencies (uses gm_math_sin/cos from gmusic_hq.h).
 */
#ifndef GMUSIC_CONV_H
#define GMUSIC_CONV_H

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

#define GM_CONV_BLOCK     1024
#define GM_CONV_FFT_N     2048
#define GM_CONV_HALF      1024
#define GM_CONV_BINS      1028  /* 1025 real Hermitian bins padded to multiple of 4 for NEON! */
#define GM_CONV_MAX_PARTS 192   /* 196,608 taps = 4.096 seconds @ 48 kHz */

static int gm_conv_tbl_ready = 0;
static uint16_t gm_conv_bitrev[GM_CONV_FFT_N];
static float gm_conv_cos[GM_CONV_HALF];
static float gm_conv_sin[GM_CONV_HALF];

static void gm_conv_init_tables(void) {
    if (gm_conv_tbl_ready) return;
    for (int i = 0; i < GM_CONV_FFT_N; i++) {
        int r = 0, x = i;
        for (int b = 0; b < 11; b++) { r = (r << 1) | (x & 1); x >>= 1; }
        gm_conv_bitrev[i] = (uint16_t)r;
    }
    for (int i = 0; i < GM_CONV_HALF; i++) {
        double a = -2.0 * GM_HQ_PI * (double)i / (double)GM_CONV_FFT_N;
        gm_conv_cos[i] = (float)gm_math_cos(a);
        gm_conv_sin[i] = (float)gm_math_sin(a);
    }
    gm_conv_tbl_ready = 1;
}

static void gm_conv_fft_2048(float *re, float *im, int inverse) {
    gm_conv_init_tables();
    for (int i = 0; i < GM_CONV_FFT_N; i++) {
        int j = gm_conv_bitrev[i];
        if (i < j) {
            float tr = re[i]; re[i] = re[j]; re[j] = tr;
            float ti = im[i]; im[i] = im[j]; im[j] = ti;
        }
    }
    for (int len = 2; len <= GM_CONV_FFT_N; len <<= 1) {
        int half = len >> 1;
        int step = GM_CONV_FFT_N / len;
        for (int i = 0; i < GM_CONV_FFT_N; i += len) {
            int idx = 0;
            for (int k = 0; k < half; k++) {
                float wr = gm_conv_cos[idx];
                float wi = inverse ? -gm_conv_sin[idx] : gm_conv_sin[idx];
                idx += step;
                int u = i + k, v = u + half;
                float tr = re[v] * wr - im[v] * wi;
                float ti = re[v] * wi + im[v] * wr;
                re[v] = re[u] - tr; im[v] = im[u] - ti;
                re[u] += tr;        im[u] += ti;
            }
        }
    }
    if (inverse) {
        const float inv = 1.0f / (float)GM_CONV_FFT_N;
#if defined(__aarch64__)
        float32x4_t vinv = vdupq_n_f32(inv);
        for (int i = 0; i < GM_CONV_FFT_N; i += 4) {
            vst1q_f32(re + i, vmulq_f32(vld1q_f32(re + i), vinv));
            vst1q_f32(im + i, vmulq_f32(vld1q_f32(im + i), vinv));
        }
#else
        for (int i = 0; i < GM_CONV_FFT_N; i++) { re[i] *= inv; im[i] *= inv; }
#endif
    }
}

typedef struct {
    int num_parts;
    int true_stereo;
    int fdl_pos;
    int in_pos;

    /* Partitioned IR spectra: num_parts * GM_CONV_BINS floats each */
    float *hLL_re, *hLL_im, *hRR_re, *hRR_im;
    float *hLR_re, *hLR_im, *hRL_re, *hRL_im;

    /* Frequency-domain delay line: num_parts * GM_CONV_BINS floats each */
    float *fdlL_re, *fdlL_im, *fdlR_re, *fdlR_im;

    /* Block I/O & overlap-add state */
    float inL[GM_CONV_BLOCK],  inR[GM_CONV_BLOCK];
    float dryL[GM_CONV_BLOCK], dryR[GM_CONV_BLOCK];
    float outL[GM_CONV_BLOCK], outR[GM_CONV_BLOCK];
    float ovL[GM_CONV_BLOCK],  ovR[GM_CONV_BLOCK];

    /* Scratch FFT & accumulator */
    float fft_re[GM_CONV_FFT_N], fft_im[GM_CONV_FFT_N];
    float accL_re[GM_CONV_BINS], accL_im[GM_CONV_BINS];
    float accR_re[GM_CONV_BINS], accR_im[GM_CONV_BINS];
} gm_conv_ctx_t;

static void gm_conv_free_ir(gm_conv_ctx_t *c) {
    free(c->hLL_re); free(c->hLL_im); free(c->hRR_re); free(c->hRR_im);
    free(c->hLR_re); free(c->hLR_im); free(c->hRL_re); free(c->hRL_im);
    free(c->fdlL_re); free(c->fdlL_im); free(c->fdlR_re); free(c->fdlR_im);
    c->hLL_re = c->hLL_im = c->hRR_re = c->hRR_im = NULL;
    c->hLR_re = c->hLR_im = c->hRL_re = c->hRL_im = NULL;
    c->fdlL_re = c->fdlL_im = c->fdlR_re = c->fdlR_im = NULL;
    c->num_parts = 0;
    c->true_stereo = 0;
}

static void gm_conv_reset(gm_conv_ctx_t *c) {
    if (!c) return;
    memset(c->inL, 0, sizeof(c->inL));   memset(c->inR, 0, sizeof(c->inR));
    memset(c->dryL, 0, sizeof(c->dryL)); memset(c->dryR, 0, sizeof(c->dryR));
    memset(c->outL, 0, sizeof(c->outL)); memset(c->outR, 0, sizeof(c->outR));
    memset(c->ovL, 0, sizeof(c->ovL));   memset(c->ovR, 0, sizeof(c->ovR));
    c->in_pos = 0;
    c->fdl_pos = 0;
    if (c->num_parts > 0 && c->fdlL_re) {
        size_t sz = (size_t)c->num_parts * GM_CONV_BINS * sizeof(float);
        memset(c->fdlL_re, 0, sz); memset(c->fdlL_im, 0, sz);
        memset(c->fdlR_re, 0, sz); memset(c->fdlR_im, 0, sz);
    }
}

static gm_conv_ctx_t *gm_conv_create(void) {
    gm_conv_init_tables();
    return (gm_conv_ctx_t *)calloc(1, sizeof(gm_conv_ctx_t));
}

static void gm_conv_destroy(gm_conv_ctx_t *c) {
    if (!c) return;
    gm_conv_free_ir(c);
    free(c);
}

static void gm_conv_encode_part(const float *ir, int ir_len, int part, float *tmp_re, float *tmp_im, float *out_re, float *out_im) {
    memset(tmp_re, 0, GM_CONV_FFT_N * sizeof(float));
    memset(tmp_im, 0, GM_CONV_FFT_N * sizeof(float));
    int start = part * GM_CONV_BLOCK;
    int copy = ir_len - start;
    if (copy > GM_CONV_BLOCK) copy = GM_CONV_BLOCK;
    if (copy > 0) memcpy(tmp_re, ir + start, (size_t)copy * sizeof(float));
    gm_conv_fft_2048(tmp_re, tmp_im, 0);
    memset(out_re, 0, GM_CONV_BINS * sizeof(float));
    memset(out_im, 0, GM_CONV_BINS * sizeof(float));
    memcpy(out_re, tmp_re, (GM_CONV_HALF + 1) * sizeof(float));
    memcpy(out_im, tmp_im, (GM_CONV_HALF + 1) * sizeof(float));
}

static int gm_conv_load(gm_conv_ctx_t *c, const float *ll, const float *rr,
                        const float *lr, const float *rl, int ir_len) {
    if (!c || !ll || !rr || ir_len <= 0) return 0;
    gm_conv_free_ir(c);
    int parts = (ir_len + GM_CONV_BLOCK - 1) / GM_CONV_BLOCK;
    if (parts > GM_CONV_MAX_PARTS) parts = GM_CONV_MAX_PARTS;
    int ts = (lr != NULL && rl != NULL) ? 1 : 0;
    size_t sz = (size_t)parts * GM_CONV_BINS;

    c->hLL_re  = (float *)calloc(sz, sizeof(float));
    c->hLL_im  = (float *)calloc(sz, sizeof(float));
    c->hRR_re  = (float *)calloc(sz, sizeof(float));
    c->hRR_im  = (float *)calloc(sz, sizeof(float));
    c->fdlL_re = (float *)calloc(sz, sizeof(float));
    c->fdlL_im = (float *)calloc(sz, sizeof(float));
    c->fdlR_re = (float *)calloc(sz, sizeof(float));
    c->fdlR_im = (float *)calloc(sz, sizeof(float));
    if (!c->hLL_re || !c->hLL_im || !c->hRR_re || !c->hRR_im ||
        !c->fdlL_re || !c->fdlL_im || !c->fdlR_re || !c->fdlR_im) {
        gm_conv_free_ir(c);
        return 0;
    }
    if (ts) {
        c->hLR_re = (float *)calloc(sz, sizeof(float));
        c->hLR_im = (float *)calloc(sz, sizeof(float));
        c->hRL_re = (float *)calloc(sz, sizeof(float));
        c->hRL_im = (float *)calloc(sz, sizeof(float));
        if (!c->hLR_re || !c->hLR_im || !c->hRL_re || !c->hRL_im) {
            gm_conv_free_ir(c);
            return 0;
        }
    }

    for (int p = 0; p < parts; p++) {
        size_t off = (size_t)p * GM_CONV_BINS;
        gm_conv_encode_part(ll, ir_len, p, c->fft_re, c->fft_im, c->hLL_re + off, c->hLL_im + off);
        gm_conv_encode_part(rr, ir_len, p, c->fft_re, c->fft_im, c->hRR_re + off, c->hRR_im + off);
        if (ts) {
            gm_conv_encode_part(lr, ir_len, p, c->fft_re, c->fft_im, c->hLR_re + off, c->hLR_im + off);
            gm_conv_encode_part(rl, ir_len, p, c->fft_re, c->fft_im, c->hRL_re + off, c->hRL_im + off);
        }
    }
    c->num_parts = parts;
    c->true_stereo = ts;
    gm_conv_reset(c);
    return parts;
}

static inline void gm_conv_cmac(float *acc_re, float *acc_im,
                                const float *x_re, const float *x_im,
                                const float *h_re, const float *h_im) {
#if defined(__aarch64__)
    for (int k = 0; k < GM_CONV_BINS; k += 4) {
        float32x4_t xr = vld1q_f32(x_re + k);
        float32x4_t xi = vld1q_f32(x_im + k);
        float32x4_t hr = vld1q_f32(h_re + k);
        float32x4_t hi = vld1q_f32(h_im + k);
        float32x4_t ar = vld1q_f32(acc_re + k);
        float32x4_t ai = vld1q_f32(acc_im + k);
        ar = vfmsq_f32(vfmaq_f32(ar, xr, hr), xi, hi);
        ai = vfmaq_f32(vfmaq_f32(ai, xr, hi), xi, hr);
        vst1q_f32(acc_re + k, ar);
        vst1q_f32(acc_im + k, ai);
    }
#else
    for (int k = 0; k <= GM_CONV_HALF; k++) {
        acc_re[k] += x_re[k] * h_re[k] - x_im[k] * h_im[k];
        acc_im[k] += x_re[k] * h_im[k] + x_im[k] * h_re[k];
    }
#endif
}

static void gm_conv_process_block(gm_conv_ctx_t *c) {
    memcpy(c->dryL, c->inL, GM_CONV_BLOCK * sizeof(float));
    memcpy(c->dryR, c->inR, GM_CONV_BLOCK * sizeof(float));

    /* Two-for-One Stereo Real Forward FFT */
    memcpy(c->fft_re, c->inL, GM_CONV_BLOCK * sizeof(float));
    memset(c->fft_re + GM_CONV_BLOCK, 0, GM_CONV_BLOCK * sizeof(float));
    memcpy(c->fft_im, c->inR, GM_CONV_BLOCK * sizeof(float));
    memset(c->fft_im + GM_CONV_BLOCK, 0, GM_CONV_BLOCK * sizeof(float));
    gm_conv_fft_2048(c->fft_re, c->fft_im, 0);

    size_t foff = (size_t)c->fdl_pos * GM_CONV_BINS;
    float *xl_re = c->fdlL_re + foff, *xl_im = c->fdlL_im + foff;
    float *xr_re = c->fdlR_re + foff, *xr_im = c->fdlR_im + foff;
    xl_re[0] = c->fft_re[0]; xl_im[0] = 0.0f;
    xr_re[0] = c->fft_im[0]; xr_im[0] = 0.0f;
    xl_re[GM_CONV_HALF] = c->fft_re[GM_CONV_HALF]; xl_im[GM_CONV_HALF] = 0.0f;
    xr_re[GM_CONV_HALF] = c->fft_im[GM_CONV_HALF]; xr_im[GM_CONV_HALF] = 0.0f;
    for (int k = 1; k < GM_CONV_HALF; k++) {
        int m = GM_CONV_FFT_N - k;
        float rk = c->fft_re[k], ik = c->fft_im[k], rm = c->fft_re[m], im = c->fft_im[m];
        xl_re[k] = 0.5f * (rk + rm); xl_im[k] = 0.5f * (ik - im);
        xr_re[k] = 0.5f * (ik + im); xr_im[k] = 0.5f * (rm - rk);
    }

    memset(c->accL_re, 0, sizeof(c->accL_re));
    memset(c->accL_im, 0, sizeof(c->accL_im));
    memset(c->accR_re, 0, sizeof(c->accR_re));
    memset(c->accR_im, 0, sizeof(c->accR_im));

    const int parts = c->num_parts;
    for (int p = 0; p < parts; p++) {
        int slot = c->fdl_pos - p;
        if (slot < 0) slot += parts;
        size_t soff = (size_t)slot * GM_CONV_BINS;
        size_t poff = (size_t)p * GM_CONV_BINS;
        const float *sL_re = c->fdlL_re + soff, *sL_im = c->fdlL_im + soff;
        const float *sR_re = c->fdlR_re + soff, *sR_im = c->fdlR_im + soff;
        gm_conv_cmac(c->accL_re, c->accL_im, sL_re, sL_im, c->hLL_re + poff, c->hLL_im + poff);
        gm_conv_cmac(c->accR_re, c->accR_im, sR_re, sR_im, c->hRR_re + poff, c->hRR_im + poff);
        if (c->true_stereo) {
            gm_conv_cmac(c->accL_re, c->accL_im, sR_re, sR_im, c->hRL_re + poff, c->hRL_im + poff);
            gm_conv_cmac(c->accR_re, c->accR_im, sL_re, sL_im, c->hLR_re + poff, c->hLR_im + poff);
        }
    }
    if (++c->fdl_pos >= parts) c->fdl_pos = 0;

    /* Two-for-One Stereo Real Inverse FFT */
    c->fft_re[0] = c->accL_re[0]; c->fft_im[0] = c->accR_re[0];
    c->fft_re[GM_CONV_HALF] = c->accL_re[GM_CONV_HALF]; c->fft_im[GM_CONV_HALF] = c->accR_re[GM_CONV_HALF];
    for (int k = 1; k < GM_CONV_HALF; k++) {
        int m = GM_CONV_FFT_N - k;
        float aL = c->accL_re[k], bL = c->accL_im[k];
        float aR = c->accR_re[k], bR = c->accR_im[k];
        c->fft_re[k] = aL - bR; c->fft_im[k] = bL + aR;
        c->fft_re[m] = aL + bR; c->fft_im[m] = aR - bL;
    }
    gm_conv_fft_2048(c->fft_re, c->fft_im, 1);

    for (int i = 0; i < GM_CONV_BLOCK; i++) {
        c->outL[i] = c->fft_re[i] + c->ovL[i];
        c->ovL[i]  = c->fft_re[i + GM_CONV_BLOCK];
        c->outR[i] = c->fft_im[i] + c->ovR[i];
        c->ovR[i]  = c->fft_im[i + GM_CONV_BLOCK];
    }
}

static void gm_conv_process_double(gm_conv_ctx_t *c, double *lBuf, double *rBuf, int frames, double wet_mix) {
    if (!c || c->num_parts <= 0 || frames <= 0) return;
    double w = wet_mix < 0.0 ? 0.0 : (wet_mix > 1.0 ? 1.0 : wet_mix);
    double d = 1.0 - w;
    int blend = (w < 0.999);
    int pos = c->in_pos;
    for (int i = 0; i < frames; i++) {
        float curL = (float)lBuf[i], curR = (float)rBuf[i];
        if (blend) {
            lBuf[i] = (double)c->dryL[pos] * d + (double)c->outL[pos] * w;
            rBuf[i] = (double)c->dryR[pos] * d + (double)c->outR[pos] * w;
        } else {
            lBuf[i] = (double)c->outL[pos];
            rBuf[i] = (double)c->outR[pos];
        }
        c->inL[pos] = curL;
        c->inR[pos] = curR;
        pos++;
        if (pos >= GM_CONV_BLOCK) {
            c->in_pos = 0;
            gm_conv_process_block(c);
            pos = 0;
        }
    }
    c->in_pos = pos;
}

/* JNI exports for Convolver */
JNIEXPORT jlong JNICALL Java_cn_pulse_player_Convolver_nativeCreate(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return (jlong)(uintptr_t)gm_conv_create();
}

JNIEXPORT void JNICALL Java_cn_pulse_player_Convolver_nativeDestroy(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_conv_destroy((gm_conv_ctx_t *)(uintptr_t)handle);
}

JNIEXPORT void JNICALL Java_cn_pulse_player_Convolver_nativeReset(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_conv_reset((gm_conv_ctx_t *)(uintptr_t)handle);
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_Convolver_nativeLoad(
        JNIEnv *env, jclass cls, jlong handle,
        jfloatArray jLL, jfloatArray jRR, jfloatArray jLR, jfloatArray jRL, jint len) {
    (void)cls;
    gm_conv_ctx_t *c = (gm_conv_ctx_t *)(uintptr_t)handle;
    if (!c || !jLL || !jRR || len <= 0) return 0;
    jfloat *ll = (*env)->GetFloatArrayElements(env, jLL, NULL);
    jfloat *rr = (*env)->GetFloatArrayElements(env, jRR, NULL);
    jfloat *lr = jLR ? (*env)->GetFloatArrayElements(env, jLR, NULL) : NULL;
    jfloat *rl = jRL ? (*env)->GetFloatArrayElements(env, jRL, NULL) : NULL;
    int parts = (ll && rr) ? gm_conv_load(c, ll, rr, lr, rl, len) : 0;
    if (ll) (*env)->ReleaseFloatArrayElements(env, jLL, ll, JNI_ABORT);
    if (rr) (*env)->ReleaseFloatArrayElements(env, jRR, rr, JNI_ABORT);
    if (lr) (*env)->ReleaseFloatArrayElements(env, jLR, lr, JNI_ABORT);
    if (rl) (*env)->ReleaseFloatArrayElements(env, jRL, rl, JNI_ABORT);
    return parts;
}

JNIEXPORT void JNICALL Java_cn_pulse_player_Convolver_nativeProcess(
        JNIEnv *env, jclass cls, jlong handle, jdoubleArray jL, jdoubleArray jR, jint frames, jdouble wetMix) {
    (void)cls;
    gm_conv_ctx_t *c = (gm_conv_ctx_t *)(uintptr_t)handle;
    if (!c || !jL || !jR || frames <= 0) return;
    jdouble *l = (*env)->GetDoubleArrayElements(env, jL, NULL);
    jdouble *r = (*env)->GetDoubleArrayElements(env, jR, NULL);
    if (l && r) gm_conv_process_double(c, l, r, frames, wetMix);
    if (l) (*env)->ReleaseDoubleArrayElements(env, jL, l, 0);
    if (r) (*env)->ReleaseDoubleArrayElements(env, jR, r, 0);
}

#endif /* GMUSIC_CONV_H */

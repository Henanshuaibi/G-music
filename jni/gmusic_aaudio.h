/*
 * G music v2.00 — Native C AAudio MMAP Exclusive Low-Jitter Audio Output Engine
 *
 * Dynamically loads Android's libaaudio.so via dlopen/dlsym (zero link-time dependency,
 * API 26+ safe) and requests AAUDIO_SHARING_MODE_EXCLUSIVE + AAUDIO_PERFORMANCE_MODE_LOW_LATENCY
 * so wired headphones and phone DACs bypass Android's AudioFlinger mixer via kernel MMAP DMA.
 */
#ifndef GMUSIC_AAUDIO_H
#define GMUSIC_AAUDIO_H

#include <stdint.h>
#include <stddef.h>
#if defined(__has_include) && __has_include(<stdlib.h>)
#include <stdlib.h>
#include <string.h>
#endif
#include <stdatomic.h>
#include <jni.h>

#if defined(__has_include) && __has_include(<dlfcn.h>)
#include <dlfcn.h>
#else
#define RTLD_NOW 2
extern void *dlopen(const char *filename, int flag);
extern void *dlsym(void *handle, const char *symbol);
extern int dlclose(void *handle);
#endif

/* Official Android NDK AAudio ABI constants */
#define GM_AA_OK                           0
#define GM_AA_DIRECTION_OUTPUT             0
#define GM_AA_FORMAT_PCM_I16               1
#define GM_AA_FORMAT_PCM_FLOAT             2
#define GM_AA_SHARING_MODE_EXCLUSIVE       0
#define GM_AA_SHARING_MODE_SHARED          1
#define GM_AA_PERF_LOW_LATENCY             12
#define GM_AA_USAGE_MEDIA                  1
#define GM_AA_CONTENT_TYPE_MUSIC           2
#define GM_AA_CALLBACK_CONTINUE            0

typedef int32_t gm_aa_result_t;
typedef struct AAudioStreamBuilder gm_aa_builder_t;
typedef struct AAudioStream        gm_aa_stream_t;

typedef int32_t (*gm_aa_data_cb_t)(gm_aa_stream_t *stream, void *userData, void *audioData, int32_t numFrames);
typedef void    (*gm_aa_err_cb_t)(gm_aa_stream_t *stream, void *userData, gm_aa_result_t error);

typedef struct {
    void *so;
    gm_aa_result_t (*createBuilder)(gm_aa_builder_t **);
    gm_aa_result_t (*deleteBuilder)(gm_aa_builder_t *);
    void (*setDirection)(gm_aa_builder_t *, int32_t);
    void (*setSampleRate)(gm_aa_builder_t *, int32_t);
    void (*setChannelCount)(gm_aa_builder_t *, int32_t);
    void (*setFormat)(gm_aa_builder_t *, int32_t);
    void (*setSharingMode)(gm_aa_builder_t *, int32_t);
    void (*setPerformanceMode)(gm_aa_builder_t *, int32_t);
    void (*setUsage)(gm_aa_builder_t *, int32_t);
    void (*setContentType)(gm_aa_builder_t *, int32_t);
    void (*setDeviceId)(gm_aa_builder_t *, int32_t);
    void (*setDataCallback)(gm_aa_builder_t *, gm_aa_data_cb_t, void *);
    void (*setErrorCallback)(gm_aa_builder_t *, gm_aa_err_cb_t, void *);
    gm_aa_result_t (*openStream)(gm_aa_builder_t *, gm_aa_stream_t **);
    gm_aa_result_t (*requestStart)(gm_aa_stream_t *);
    gm_aa_result_t (*requestPause)(gm_aa_stream_t *);
    gm_aa_result_t (*requestStop)(gm_aa_stream_t *);
    gm_aa_result_t (*closeStream)(gm_aa_stream_t *);
    int32_t (*getSampleRate)(gm_aa_stream_t *);
    int32_t (*getChannelCount)(gm_aa_stream_t *);
    int32_t (*getFormat)(gm_aa_stream_t *);
    int32_t (*getSharingMode)(gm_aa_stream_t *);
    int32_t (*getPerformanceMode)(gm_aa_stream_t *);
    int32_t (*getFramesPerBurst)(gm_aa_stream_t *);
    int32_t (*setBufferSizeInFrames)(gm_aa_stream_t *, int32_t);
    int32_t (*isMMapUsed)(gm_aa_stream_t *); /* optional API / vendor symbol */
    int loaded;
} gm_aa_api_t;

static gm_aa_api_t gm_aa_api = {0};

static int gm_aa_load_api(void) {
    if (gm_aa_api.loaded == 1) return 1;
    if (gm_aa_api.loaded == -1) return 0;
    void *so = dlopen("libaaudio.so", RTLD_NOW);
    if (!so) {
        gm_aa_api.loaded = -1;
        return 0;
    }
    gm_aa_api.so = so;
    gm_aa_api.createBuilder = (gm_aa_result_t (*)(gm_aa_builder_t **))dlsym(so, "AAudio_createStreamBuilder");
    gm_aa_api.deleteBuilder = (gm_aa_result_t (*)(gm_aa_builder_t *))dlsym(so, "AAudioStreamBuilder_delete");
    gm_aa_api.setDirection = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setDirection");
    gm_aa_api.setSampleRate = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setSampleRate");
    gm_aa_api.setChannelCount = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setChannelCount");
    gm_aa_api.setFormat = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setFormat");
    gm_aa_api.setSharingMode = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setSharingMode");
    gm_aa_api.setPerformanceMode = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setPerformanceMode");
    gm_aa_api.setUsage = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setUsage");
    gm_aa_api.setContentType = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setContentType");
    gm_aa_api.setDeviceId = (void (*)(gm_aa_builder_t *, int32_t))dlsym(so, "AAudioStreamBuilder_setDeviceId");
    gm_aa_api.setDataCallback = (void (*)(gm_aa_builder_t *, gm_aa_data_cb_t, void *))dlsym(so, "AAudioStreamBuilder_setDataCallback");
    gm_aa_api.setErrorCallback = (void (*)(gm_aa_builder_t *, gm_aa_err_cb_t, void *))dlsym(so, "AAudioStreamBuilder_setErrorCallback");
    gm_aa_api.openStream = (gm_aa_result_t (*)(gm_aa_builder_t *, gm_aa_stream_t **))dlsym(so, "AAudioStreamBuilder_openStream");
    gm_aa_api.requestStart = (gm_aa_result_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_requestStart");
    gm_aa_api.requestPause = (gm_aa_result_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_requestPause");
    gm_aa_api.requestStop = (gm_aa_result_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_requestStop");
    gm_aa_api.closeStream = (gm_aa_result_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_close");
    gm_aa_api.getSampleRate = (int32_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_getSampleRate");
    gm_aa_api.getChannelCount = (int32_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_getChannelCount");
    gm_aa_api.getFormat = (int32_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_getFormat");
    gm_aa_api.getSharingMode = (int32_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_getSharingMode");
    gm_aa_api.getPerformanceMode = (int32_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_getPerformanceMode");
    gm_aa_api.getFramesPerBurst = (int32_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_getFramesPerBurst");
    gm_aa_api.setBufferSizeInFrames = (int32_t (*)(gm_aa_stream_t *, int32_t))dlsym(so, "AAudioStream_setBufferSizeInFrames");
    gm_aa_api.isMMapUsed = (int32_t (*)(gm_aa_stream_t *))dlsym(so, "AAudioStream_isMMapUsed");

    if (!gm_aa_api.createBuilder || !gm_aa_api.deleteBuilder || !gm_aa_api.openStream ||
        !gm_aa_api.requestStart || !gm_aa_api.requestStop || !gm_aa_api.closeStream ||
        !gm_aa_api.setDataCallback || !gm_aa_api.getSampleRate || !gm_aa_api.getFormat) {
        dlclose(so);
        gm_aa_api.so = NULL;
        gm_aa_api.loaded = -1;
        return 0;
    }
    gm_aa_api.loaded = 1;
    return 1;
}

#define GM_AA_ERROR_DISCONNECTED           (-899)

#define GM_AA_RING_FRAMES 32768 /* power of 2: ~682ms @ 48kHz, ~341ms @ 96kHz */
#define GM_AA_RING_MASK   (GM_AA_RING_FRAMES - 1)

typedef struct {
    gm_aa_stream_t *stream;
    int32_t sample_rate;
    int32_t channels;
    int32_t format;          /* GM_AA_FORMAT_PCM_FLOAT or PCM_I16 */
    int32_t sharing_mode;    /* 0 = EXCLUSIVE, 1 = SHARED */
    int32_t perf_mode;
    int32_t frames_per_burst;
    int32_t mmap_used;

    float *ring;             /* GM_AA_RING_FRAMES * channels floats */
    _Atomic uint64_t wpos;   /* monotonic frames written */
    _Atomic uint64_t rpos;   /* monotonic frames consumed */
    _Atomic uint64_t played; /* real audio frames emitted */
    _Atomic uint64_t underruns;
    _Atomic int playing;
    _Atomic int stream_started; /* 1 while AAudio stream is started, 0 while paused */
    _Atomic int cb_idle;        /* 1 once fade-out finished and callback is silent */
    _Atomic int reset_ramp;     /* set by flush so callback resets envelope cleanly */
    _Atomic int error_code;
    _Atomic float gain;

    /* Callback-thread-only 5ms de-click envelope state */
    int ramp_len;
    int fade_in_pos;
    int fade_out_pos;
    int was_streaming;
    float last_out[2];
} gm_aa_ctx_t;

static inline float gm_aa_smoothstep(float t) {
    if (t <= 0.0f) return 0.0f;
    if (t >= 1.0f) return 1.0f;
    return t * t * (3.0f - 2.0f * t);
}

static inline void gm_aa_emit_frame(void *audioData, int format, int ch, int32_t f, const float *vals) {
    if (format == GM_AA_FORMAT_PCM_FLOAT) {
        float *dst = (float *)audioData + (size_t)f * (size_t)ch;
        for (int k = 0; k < ch; k++) dst[k] = vals[k];
    } else {
        int16_t *dst = (int16_t *)audioData + (size_t)f * (size_t)ch;
        for (int k = 0; k < ch; k++) {
            float v = vals[k];
            if (v > 1.0f) v = 1.0f;
            else if (v < -1.0f) v = -1.0f;
            dst[k] = (int16_t)(v * 32767.0f);
        }
    }
}

static inline void gm_aa_zero_frames(void *audioData, int format, int ch, int32_t startFrame, int32_t count) {
    if (count <= 0) return;
    size_t elem = (format == GM_AA_FORMAT_PCM_FLOAT) ? sizeof(float) : sizeof(int16_t);
    memset((uint8_t *)audioData + (size_t)startFrame * (size_t)ch * elem, 0, (size_t)count * (size_t)ch * elem);
}

static inline int32_t gm_aa_decay_tail(gm_aa_ctx_t *c, void *audioData, int32_t startFrame, int32_t maxFrames) {
    int32_t n = maxFrames < 64 ? maxFrames : 64;
    if (n <= 0) return 0;
    const int ch = c->channels;
    float vals[2];
    for (int32_t f = 0; f < n; f++) {
        float env = gm_aa_smoothstep(1.0f - (float)(f + 1) / (float)n);
        for (int k = 0; k < ch; k++) vals[k] = c->last_out[k] * env;
        gm_aa_emit_frame(audioData, c->format, ch, startFrame + f, vals);
    }
    c->last_out[0] = 0.0f;
    c->last_out[1] = 0.0f;
    return n;
}

static int32_t gm_aa_data_cb(gm_aa_stream_t *stream, void *userData, void *audioData, int32_t numFrames) {
    (void)stream;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)userData;
    if (!c || !audioData || numFrames <= 0) return GM_AA_CALLBACK_CONTINUE;
    const int ch = c->channels;
    const float g = atomic_load_explicit(&c->gain, memory_order_relaxed);

    if (atomic_exchange_explicit(&c->reset_ramp, 0, memory_order_acq_rel)) {
        c->fade_in_pos = 0;
        c->fade_out_pos = -1;
        c->was_streaming = 0;
        c->last_out[0] = 0.0f;
        c->last_out[1] = 0.0f;
    }

    const int is_playing = atomic_load_explicit(&c->playing, memory_order_acquire);
    const uint64_t wp = atomic_load_explicit(&c->wpos, memory_order_acquire);
    const uint64_t rp = atomic_load_explicit(&c->rpos, memory_order_relaxed);
    const uint64_t avail = (wp >= rp) ? (wp - rp) : 0;

    if (is_playing) {
        atomic_store_explicit(&c->cb_idle, 0, memory_order_relaxed);
        if (c->fade_out_pos >= 0) {
            c->fade_in_pos = (c->fade_out_pos < c->ramp_len) ? (c->ramp_len - 1 - c->fade_out_pos) : 0;
            c->fade_out_pos = -1;
        }
        int32_t take = (avail < (uint64_t)numFrames) ? (int32_t)avail : numFrames;
        const int underrun = (take < numFrames);
        const int32_t ur_fade = (underrun && take > 1) ? (take < 64 ? take : 64) : 0;
        const int32_t ur_start = take - ur_fade;

        float vals[2];
        for (int32_t f = 0; f < take; f++) {
            float env = 1.0f;
            if (c->fade_in_pos < c->ramp_len) {
                env = gm_aa_smoothstep((float)(c->fade_in_pos + 1) / (float)c->ramp_len);
                c->fade_in_pos++;
            }
            if (ur_fade > 0 && f >= ur_start) {
                env *= gm_aa_smoothstep(1.0f - (float)(f - ur_start + 1) / (float)ur_fade);
            }
            size_t idx = (size_t)((rp + (uint64_t)f) & GM_AA_RING_MASK) * (size_t)ch;
            for (int k = 0; k < ch; k++) {
                float v = c->ring[idx + (size_t)k] * g * env;
                vals[k] = v;
                c->last_out[k] = v;
            }
            gm_aa_emit_frame(audioData, c->format, ch, f, vals);
        }

        if (take > 0) {
            atomic_store_explicit(&c->rpos, rp + (uint64_t)take, memory_order_release);
            atomic_fetch_add_explicit(&c->played, (uint64_t)take, memory_order_relaxed);
        }
        if (underrun) {
            int32_t zstart = take;
            if (take == 0 && c->was_streaming) {
                zstart += gm_aa_decay_tail(c, audioData, 0, numFrames);
            }
            gm_aa_zero_frames(audioData, c->format, ch, zstart, numFrames - zstart);
            c->last_out[0] = 0.0f;
            c->last_out[1] = 0.0f;
            c->fade_in_pos = 0;
            c->fade_out_pos = -1;
            c->was_streaming = 0;
            atomic_fetch_add_explicit(&c->underruns, 1, memory_order_relaxed);
        } else {
            c->was_streaming = 1;
        }
        return GM_AA_CALLBACK_CONTINUE;
    }

    /* Paused: complete smooth 5ms de-click fade-out before signaling cb_idle=1 for hardware pause */
    if (c->was_streaming && avail > 0) {
        if (c->fade_out_pos < 0) c->fade_out_pos = 0;
        int rem_fade = c->ramp_len - c->fade_out_pos;
        int32_t take = (avail < (uint64_t)numFrames) ? (int32_t)avail : numFrames;
        if (rem_fade <= 0) take = 0;
        else if (take > rem_fade) take = rem_fade;

        float vals[2];
        for (int32_t f = 0; f < take; f++) {
            float env = gm_aa_smoothstep(1.0f - (float)(c->fade_out_pos + 1) / (float)c->ramp_len);
            c->fade_out_pos++;
            size_t idx = (size_t)((rp + (uint64_t)f) & GM_AA_RING_MASK) * (size_t)ch;
            for (int k = 0; k < ch; k++) {
                float v = c->ring[idx + (size_t)k] * g * env;
                vals[k] = v;
                c->last_out[k] = v;
            }
            gm_aa_emit_frame(audioData, c->format, ch, f, vals);
        }
        if (take > 0) {
            atomic_store_explicit(&c->rpos, rp + (uint64_t)take, memory_order_release);
            atomic_fetch_add_explicit(&c->played, (uint64_t)take, memory_order_relaxed);
        }
        int32_t zstart = take;
        int finished = (c->fade_out_pos >= c->ramp_len);
        int ran_dry = (avail <= (uint64_t)take);
        if (ran_dry && !finished && zstart < numFrames) {
            zstart += gm_aa_decay_tail(c, audioData, zstart, numFrames - zstart);
        }
        gm_aa_zero_frames(audioData, c->format, ch, zstart, numFrames - zstart);
        if (finished || ran_dry) {
            c->was_streaming = 0;
            c->fade_out_pos = -1;
            c->fade_in_pos = 0;
            c->last_out[0] = 0.0f;
            c->last_out[1] = 0.0f;
            atomic_store_explicit(&c->cb_idle, 1, memory_order_release);
        }
        return GM_AA_CALLBACK_CONTINUE;
    }
    if (c->was_streaming) {
        int32_t n = gm_aa_decay_tail(c, audioData, 0, numFrames);
        gm_aa_zero_frames(audioData, c->format, ch, n, numFrames - n);
        c->was_streaming = 0;
        c->fade_out_pos = -1;
        c->fade_in_pos = 0;
        atomic_store_explicit(&c->cb_idle, 1, memory_order_release);
        return GM_AA_CALLBACK_CONTINUE;
    }

    gm_aa_zero_frames(audioData, c->format, ch, 0, numFrames);
    atomic_store_explicit(&c->cb_idle, 1, memory_order_release);
    return GM_AA_CALLBACK_CONTINUE;
}

static void gm_aa_err_cb(gm_aa_stream_t *stream, void *userData, gm_aa_result_t error) {
    (void)stream;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)userData;
    if (c) atomic_store_explicit(&c->error_code, (int)(error != 0 ? error : -1), memory_order_release);
}

static gm_aa_ctx_t *gm_aa_open(int sample_rate, int channels, int device_id) {
    if (!gm_aa_load_api()) return NULL;
    if (channels < 1 || channels > 2 || sample_rate < 8000) return NULL;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)calloc(1, sizeof(gm_aa_ctx_t));
    if (!c) return NULL;
    c->channels = channels;
    c->ring = (float *)calloc((size_t)GM_AA_RING_FRAMES * (size_t)channels, sizeof(float));
    if (!c->ring) { free(c); return NULL; }
    atomic_init(&c->wpos, 0);
    atomic_init(&c->rpos, 0);
    atomic_init(&c->played, 0);
    atomic_init(&c->underruns, 0);
    atomic_init(&c->playing, 0);
    atomic_init(&c->stream_started, 0);
    atomic_init(&c->cb_idle, 1);
    atomic_init(&c->reset_ramp, 0);
    atomic_init(&c->error_code, 0);
    atomic_init(&c->gain, 1.0f);
    c->fade_out_pos = -1;

    /* Try FLOAT + EXCLUSIVE first; fallback to PCM_I16 + EXCLUSIVE if hardware MMAP requires I16 */
    const int formats[2] = { GM_AA_FORMAT_PCM_FLOAT, GM_AA_FORMAT_PCM_I16 };
    gm_aa_stream_t *stream = NULL;
    for (int attempt = 0; attempt < 2 && !stream; attempt++) {
        gm_aa_builder_t *b = NULL;
        if (gm_aa_api.createBuilder(&b) != GM_AA_OK || !b) break;
        if (gm_aa_api.setDirection)       gm_aa_api.setDirection(b, GM_AA_DIRECTION_OUTPUT);
        if (gm_aa_api.setSampleRate)      gm_aa_api.setSampleRate(b, sample_rate);
        if (gm_aa_api.setChannelCount)    gm_aa_api.setChannelCount(b, channels);
        if (gm_aa_api.setFormat)          gm_aa_api.setFormat(b, formats[attempt]);
        if (gm_aa_api.setSharingMode)     gm_aa_api.setSharingMode(b, GM_AA_SHARING_MODE_EXCLUSIVE);
        if (gm_aa_api.setPerformanceMode) gm_aa_api.setPerformanceMode(b, GM_AA_PERF_LOW_LATENCY);
        if (gm_aa_api.setUsage)           gm_aa_api.setUsage(b, GM_AA_USAGE_MEDIA);
        if (gm_aa_api.setContentType)     gm_aa_api.setContentType(b, GM_AA_CONTENT_TYPE_MUSIC);
        if (device_id > 0 && gm_aa_api.setDeviceId) gm_aa_api.setDeviceId(b, device_id);
        gm_aa_api.setDataCallback(b, gm_aa_data_cb, c);
        if (gm_aa_api.setErrorCallback)   gm_aa_api.setErrorCallback(b, gm_aa_err_cb, c);

        gm_aa_stream_t *st = NULL;
        gm_aa_result_t r = gm_aa_api.openStream(b, &st);
        gm_aa_api.deleteBuilder(b);
        if (r == GM_AA_OK && st) {
            int got_fmt = gm_aa_api.getFormat(st);
            if (got_fmt == GM_AA_FORMAT_PCM_FLOAT || got_fmt == GM_AA_FORMAT_PCM_I16) {
                stream = st;
            } else {
                gm_aa_api.closeStream(st);
            }
        }
    }
    if (!stream) {
        free(c->ring); free(c);
        return NULL;
    }

    c->stream = stream;
    c->sample_rate = gm_aa_api.getSampleRate(stream);
    c->channels = gm_aa_api.getChannelCount ? gm_aa_api.getChannelCount(stream) : channels;
    c->format = gm_aa_api.getFormat(stream);
    c->sharing_mode = gm_aa_api.getSharingMode ? gm_aa_api.getSharingMode(stream) : GM_AA_SHARING_MODE_SHARED;
    c->perf_mode = gm_aa_api.getPerformanceMode ? gm_aa_api.getPerformanceMode(stream) : 0;
    c->frames_per_burst = gm_aa_api.getFramesPerBurst ? gm_aa_api.getFramesPerBurst(stream) : 192;
    c->mmap_used = gm_aa_api.isMMapUsed ? (gm_aa_api.isMMapUsed(stream) ? 1 : 0)
                                        : (c->sharing_mode == GM_AA_SHARING_MODE_EXCLUSIVE ? 1 : 0);
    c->ramp_len = (c->sample_rate * 5) / 1000;
    if (c->ramp_len < 64) c->ramp_len = 64;
    if (c->ramp_len > 2048) c->ramp_len = 2048;

    if (gm_aa_api.setBufferSizeInFrames && c->frames_per_burst > 0) {
        /* 3 bursts gives rock-solid glitch-free playback while keeping hardware jitter minimal */
        gm_aa_api.setBufferSizeInFrames(stream, c->frames_per_burst * 3);
    }
    if (gm_aa_api.requestStart(stream) != GM_AA_OK) {
        gm_aa_api.closeStream(stream);
        free(c->ring); free(c);
        return NULL;
    }
    atomic_store_explicit(&c->stream_started, 1, memory_order_release);
    return c;
}

/* Called from audio worker thread (never UI/callback): pauses MMAP stream once 5ms fade finishes, restarts on play. */
static int gm_aa_sync_power(gm_aa_ctx_t *c) {
    if (!c || !c->stream) return -1;
    if (atomic_load_explicit(&c->error_code, memory_order_acquire) != 0) return -1;
    int want = atomic_load_explicit(&c->playing, memory_order_acquire);
    int started = atomic_load_explicit(&c->stream_started, memory_order_acquire);
    if (want && !started) {
        gm_aa_result_t r = gm_aa_api.requestStart(c->stream);
        if (r == GM_AA_OK) {
            atomic_store_explicit(&c->stream_started, 1, memory_order_release);
            return 1;
        }
        atomic_store_explicit(&c->error_code, (int)(r != 0 ? r : -1), memory_order_release);
        return -1;
    }
    if (!want && started) {
        if (!atomic_load_explicit(&c->cb_idle, memory_order_acquire)) {
            return 1; /* Wait one burst (~4-10ms) for 5ms smoothstep fade-out to reach exact zero */
        }
        gm_aa_result_t r = gm_aa_api.requestPause ? gm_aa_api.requestPause(c->stream) : -1;
        if (r != GM_AA_OK && gm_aa_api.requestStop) {
            r = gm_aa_api.requestStop(c->stream);
        }
        if (r == GM_AA_OK) {
            atomic_store_explicit(&c->stream_started, 0, memory_order_release);
            return 0;
        }
        if (r == GM_AA_ERROR_DISCONNECTED) {
            atomic_store_explicit(&c->error_code, (int)r, memory_order_release);
            return -1;
        }
        return 1;
    }
    return started;
}

static void gm_aa_close(gm_aa_ctx_t *c) {
    if (!c) return;
    atomic_store_explicit(&c->playing, 0, memory_order_release);
    if (c->stream) {
        if (gm_aa_api.requestStop) gm_aa_api.requestStop(c->stream);
        if (gm_aa_api.closeStream) gm_aa_api.closeStream(c->stream);
    }
    free(c->ring);
    free(c);
}

/* JNI exports for AAudioOutput */
JNIEXPORT jboolean JNICALL Java_cn_pulse_player_AAudioOutput_nativeAvailable(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return gm_aa_load_api() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL Java_cn_pulse_player_AAudioOutput_nativeOpen(
        JNIEnv *env, jclass cls, jint sampleRate, jint channels, jint deviceId, jintArray infoOut) {
    (void)cls;
    gm_aa_ctx_t *c = gm_aa_open(sampleRate, channels, deviceId);
    if (!c) return 0;
    if (infoOut) {
        jint tmp[6] = {
            c->sample_rate, c->channels, c->format,
            c->sharing_mode, c->mmap_used, c->frames_per_burst
        };
        (*env)->SetIntArrayRegion(env, infoOut, 0, 6, tmp);
    }
    return (jlong)(uintptr_t)c;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_AAudioOutput_nativeWrite(
        JNIEnv *env, jclass cls, jlong handle, jfloatArray jData, jint offsetFloats, jint frames) {
    (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    if (!c || !jData || frames <= 0) return 0;
    if (atomic_load_explicit(&c->error_code, memory_order_acquire) != 0) return -1;

    uint64_t wp = atomic_load_explicit(&c->wpos, memory_order_relaxed);
    uint64_t rp = atomic_load_explicit(&c->rpos, memory_order_acquire);
    uint64_t used = (wp >= rp) ? (wp - rp) : 0;
    uint64_t free_f = (used < GM_AA_RING_FRAMES - 1) ? (GM_AA_RING_FRAMES - 1 - used) : 0;
    int put = (free_f < (uint64_t)frames) ? (int)free_f : frames;
    if (put <= 0) return 0;

    jfloat *src = (*env)->GetFloatArrayElements(env, jData, NULL);
    if (!src) return 0;
    const int ch = c->channels;
    const float *in = src + offsetFloats;
    for (int f = 0; f < put; f++) {
        size_t idx = (size_t)((wp + (uint64_t)f) & GM_AA_RING_MASK) * (size_t)ch;
        for (int k = 0; k < ch; k++) c->ring[idx + (size_t)k] = in[(size_t)f * (size_t)ch + (size_t)k];
    }
    (*env)->ReleaseFloatArrayElements(env, jData, src, JNI_ABORT);
    atomic_store_explicit(&c->wpos, wp + (uint64_t)put, memory_order_release);
    return put;
}

JNIEXPORT void JNICALL Java_cn_pulse_player_AAudioOutput_nativeSetPlaying(JNIEnv *env, jclass cls, jlong handle, jboolean play) {
    (void)env; (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    if (!c) return;
    if (play) {
        atomic_store_explicit(&c->cb_idle, 0, memory_order_release);
        atomic_store_explicit(&c->playing, 1, memory_order_release);
    } else {
        atomic_store_explicit(&c->playing, 0, memory_order_release);
    }
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_AAudioOutput_nativeSyncPower(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    return gm_aa_sync_power((gm_aa_ctx_t *)(uintptr_t)handle);
}

JNIEXPORT void JNICALL Java_cn_pulse_player_AAudioOutput_nativeSetGain(JNIEnv *env, jclass cls, jlong handle, jfloat gain) {
    (void)env; (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    if (c) atomic_store_explicit(&c->gain, gain < 0.0f ? 0.0f : (gain > 1.0f ? 1.0f : gain), memory_order_relaxed);
}

JNIEXPORT void JNICALL Java_cn_pulse_player_AAudioOutput_nativeFlush(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    if (!c) return;
    uint64_t wp = atomic_load_explicit(&c->wpos, memory_order_acquire);
    atomic_store_explicit(&c->rpos, wp, memory_order_release);
    atomic_store_explicit(&c->played, 0, memory_order_release);
    atomic_store_explicit(&c->reset_ramp, 1, memory_order_release);
}

JNIEXPORT jlong JNICALL Java_cn_pulse_player_AAudioOutput_nativePlayedFrames(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    return c ? (jlong)atomic_load_explicit(&c->played, memory_order_relaxed) : 0;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_AAudioOutput_nativeBufferedFrames(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    if (!c) return 0;
    uint64_t wp = atomic_load_explicit(&c->wpos, memory_order_acquire);
    uint64_t rp = atomic_load_explicit(&c->rpos, memory_order_acquire);
    return (wp >= rp) ? (jint)(wp - rp) : 0;
}

JNIEXPORT jlong JNICALL Java_cn_pulse_player_AAudioOutput_nativeUnderruns(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    return c ? (jlong)atomic_load_explicit(&c->underruns, memory_order_relaxed) : 0;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_AAudioOutput_nativeStatus(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_aa_ctx_t *c = (gm_aa_ctx_t *)(uintptr_t)handle;
    return c ? atomic_load_explicit(&c->error_code, memory_order_acquire) : -1;
}

JNIEXPORT void JNICALL Java_cn_pulse_player_AAudioOutput_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    gm_aa_close((gm_aa_ctx_t *)(uintptr_t)handle);
}

#endif /* GMUSIC_AAUDIO_H */

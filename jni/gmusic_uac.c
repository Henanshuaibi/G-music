#include <stdint.h>
#include <stddef.h>
#include <stdatomic.h>
#include <jni.h>

#if defined(__has_include) && __has_include(<pthread.h>)
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <pthread.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <time.h>
#define gmusic_timespec timespec
#define GM_ERRNO errno
#else
/* Android Bionic LP64 libc declarations (linked directly against /system/lib64/libc.so) */
typedef long pthread_t;
typedef struct { int32_t __private[10]; } pthread_mutex_t;

extern void *malloc(size_t size);
extern void *calloc(size_t nmemb, size_t size);
extern void *realloc(void *ptr, size_t size);
extern void free(void *ptr);
extern void *memcpy(void *dst, const void *src, size_t n);
extern void *memmove(void *dst, const void *src, size_t n);
extern void *memset(void *s, int c, size_t n);
extern int ioctl(int fd, int op, ...);
extern int *__errno(void);
extern int pthread_create(pthread_t *thread, const void *attr, void *(*start_routine)(void *), void *arg);
extern int pthread_join(pthread_t thread, void **retval);
extern int pthread_mutex_init(pthread_mutex_t *mutex, const void *attr);
extern int pthread_mutex_destroy(pthread_mutex_t *mutex);
extern int pthread_mutex_lock(pthread_mutex_t *mutex);
extern int pthread_mutex_unlock(pthread_mutex_t *mutex);
extern int setpriority(int which, int who, int prio);
struct gmusic_timespec { long tv_sec; long tv_nsec; };
extern int nanosleep(const struct gmusic_timespec *req, struct gmusic_timespec *rem);
#define GM_ERRNO (*__errno())
#endif

#define GM_EINTR 4
#define GM_EAGAIN 11
#define GM_ENODEV 19
#define GM_ESHUTDOWN 108

#define _GM_IOC(dir,type,nr,size) (((unsigned int)(dir) << 30) | ((unsigned int)(type) << 8) | ((unsigned int)(nr)) | ((unsigned int)(size) << 16))
#define _GM_IO(type,nr) _GM_IOC(0U, (type), (nr), 0U)
#define _GM_IOR(type,nr,sz) _GM_IOC(2U, (type), (nr), sizeof(sz))
#define _GM_IOW(type,nr,sz) _GM_IOC(1U, (type), (nr), sizeof(sz))
#define _GM_IOWR(type,nr,sz) _GM_IOC(3U, (type), (nr), sizeof(sz))

struct usbdevfs_setinterface {
    unsigned int interface;
    unsigned int altsetting;
};

struct usbdevfs_iso_packet_desc {
    unsigned int length;
    unsigned int actual_length;
    unsigned int status;
};

struct usbdevfs_urb {
    unsigned char type;
    unsigned char endpoint;
    int status;
    unsigned int flags;
    void *buffer;
    int buffer_length;
    int actual_length;
    int start_frame;
    union {
        int number_of_packets;
        unsigned int stream_id;
    };
    int error_count;
    unsigned int signr;
    void *usercontext;
    struct usbdevfs_iso_packet_desc iso_frame_desc[];
};

struct usbdevfs_ioctl {
    int ifno;
    int ioctl_code;
    void *data;
};

#define USBDEVFS_MAXDRIVERNAME 255
struct usbdevfs_disconnect_claim {
    unsigned int interface;
    unsigned int flags;
    char driver[USBDEVFS_MAXDRIVERNAME + 1];
};

#define USBDEVFS_URB_ISO_ASAP 0x02
#define USBDEVFS_URB_TYPE_ISO 0

#define USBDEVFS_SETINTERFACE     ((int)_GM_IOR('U', 4, struct usbdevfs_setinterface))
#define USBDEVFS_SUBMITURB        ((int)_GM_IOR('U', 10, struct usbdevfs_urb))
#define USBDEVFS_DISCARDURB       ((int)_GM_IO('U', 11))
#define USBDEVFS_REAPURB          ((int)_GM_IOW('U', 12, void *))
#define USBDEVFS_REAPURBNDELAY    ((int)_GM_IOW('U', 13, void *))
#define USBDEVFS_CLAIMINTERFACE   ((int)_GM_IOR('U', 15, unsigned int))
#define USBDEVFS_RELEASEINTERFACE ((int)_GM_IOR('U', 16, unsigned int))
#define USBDEVFS_IOCTL            ((int)_GM_IOWR('U', 18, struct usbdevfs_ioctl))
#define USBDEVFS_CLEAR_HALT       ((int)_GM_IOR('U', 21, unsigned int))
#define USBDEVFS_DISCONNECT       ((int)_GM_IO('U', 22))
#define USBDEVFS_CONNECT          ((int)_GM_IO('U', 23))
#define USBDEVFS_DISCONNECT_CLAIM ((int)_GM_IOR('U', 27, struct usbdevfs_disconnect_claim))
#define USBDEVFS_GET_SPEED        ((int)_GM_IO('U', 31))
#define USBDEVFS_FORBID_SUSPEND   ((int)_GM_IO('U', 33))
#define USBDEVFS_ALLOW_SUSPEND    ((int)_GM_IO('U', 34))

/* 12 in-flight isochronous URBs give extra kernel scheduling margin during screen-off Doze/big.LITTLE core sleep. */
#define NUM_OUT_URBS 12
#define NUM_FB_URBS 2
#define FB_TAG_BASE 0xFB00

typedef struct {
    int fd;
    int ep_out;
    int ep_fb_in;
    int nominal_rate;
    int frame_bytes;
    int channels;
    int sub_bytes;
    int is_float;
    int max_pkt_bytes;
    int max_frames_per_pkt;
    int packets_per_sec;
    int fb_base_hz;
    int pkts_per_urb;

    uint8_t *ring;
    int ring_cap_frames;
    int ring_read;
    int ring_write;
    int ring_count;
    pthread_mutex_t ring_lock;
    pthread_mutex_t urb_lock;

    uint64_t rate_rem;
    uint64_t q16_rem;
    int ramp_len;
    int fade_in_pos;
    int fade_out_pos;
    int was_streaming;

    atomic_int playing;
    atomic_int stopping;
    atomic_int error_code;
    atomic_ullong fb_pkt_q16;
    atomic_int fb_locked;
    atomic_llong played_frames;
    atomic_llong underrun_count;

    struct usbdevfs_urb *out_urbs[NUM_OUT_URBS];
    uint8_t *out_bufs[NUM_OUT_URBS];
    atomic_int out_submitted[NUM_OUT_URBS];

    struct usbdevfs_urb *fb_urbs[NUM_FB_URBS];
    uint8_t *fb_bufs[NUM_FB_URBS];
    atomic_int fb_submitted[NUM_FB_URBS];

    pthread_t thread;
    int thread_started;
} UacStream;

static int claim_interface_force(int fd, int ifno) {
    if (ifno < 0) return 0;
    struct usbdevfs_disconnect_claim dc;
    memset(&dc, 0, sizeof(dc));
    dc.interface = (unsigned int)ifno;
    dc.flags = 0;
    if (ioctl(fd, USBDEVFS_DISCONNECT_CLAIM, &dc) == 0) return 0;

    struct usbdevfs_ioctl dis;
    dis.ifno = ifno;
    dis.ioctl_code = USBDEVFS_DISCONNECT;
    dis.data = NULL;
    ioctl(fd, USBDEVFS_IOCTL, &dis);

    unsigned int u = (unsigned int)ifno;
    if (ioctl(fd, USBDEVFS_CLAIMINTERFACE, &u) == 0) return 0;
    return -GM_ERRNO;
}

static void release_and_reconnect(int fd, int ifno) {
    if (ifno < 0) return;
    unsigned int u = (unsigned int)ifno;
    ioctl(fd, USBDEVFS_RELEASEINTERFACE, &u);
    struct usbdevfs_ioctl conn;
    conn.ifno = ifno;
    conn.ioctl_code = USBDEVFS_CONNECT;
    conn.data = NULL;
    ioctl(fd, USBDEVFS_IOCTL, &conn);
}

/* Click-free cross-packet ~5ms micro-ramp used ONLY on pause/resume/underrun edges; steady-state PCM is 100% bit-exact untouched. */
static void apply_pcm_ramp_span(uint8_t *buf, int frames, int channels, int sub_bytes, int is_float, int pos, int total, int fade_out) {
    if (frames <= 0 || total <= 1 || channels <= 0 || sub_bytes < 2 || sub_bytes > 4) return;
    int fb = channels * sub_bytes;
    for (int i = 0; i < frames; i++) {
        int step = pos + i;
        if (!fade_out && step >= total) break;
        int num = fade_out ? (step >= total ? 0 : (total - 1 - step)) : step;
        uint8_t *fp = buf + (size_t)i * fb;
        for (int c = 0; c < channels; c++) {
            uint8_t *sp = fp + (size_t)c * sub_bytes;
            if (is_float && sub_bytes == 4) {
                union { uint32_t u; float f; } v;
                v.u = (uint32_t)sp[0] | ((uint32_t)sp[1] << 8) | ((uint32_t)sp[2] << 16) | ((uint32_t)sp[3] << 24);
                v.f = v.f * ((float)num / (float)total);
                sp[0] = (uint8_t)(v.u & 0xffU);
                sp[1] = (uint8_t)((v.u >> 8) & 0xffU);
                sp[2] = (uint8_t)((v.u >> 16) & 0xffU);
                sp[3] = (uint8_t)((v.u >> 24) & 0xffU);
            } else if (sub_bytes == 2) {
                int16_t s = (int16_t)((uint16_t)sp[0] | ((uint16_t)sp[1] << 8));
                int32_t scaled = ((int32_t)s * num) / total;
                sp[0] = (uint8_t)(scaled & 0xff);
                sp[1] = (uint8_t)((scaled >> 8) & 0xff);
            } else if (sub_bytes == 3) {
                int32_t s = (int32_t)sp[0] | ((int32_t)sp[1] << 8) | ((int32_t)(int8_t)sp[2] << 16);
                int32_t scaled = (int32_t)(((int64_t)s * num) / total);
                sp[0] = (uint8_t)(scaled & 0xff);
                sp[1] = (uint8_t)((scaled >> 8) & 0xff);
                sp[2] = (uint8_t)((scaled >> 16) & 0xff);
            } else if (sub_bytes == 4) {
                int32_t s = (int32_t)((uint32_t)sp[0] | ((uint32_t)sp[1] << 8) | ((uint32_t)sp[2] << 16) | ((uint32_t)sp[3] << 24));
                int32_t scaled = (int32_t)(((int64_t)s * num) / total);
                sp[0] = (uint8_t)(scaled & 0xff);
                sp[1] = (uint8_t)((scaled >> 8) & 0xff);
                sp[2] = (uint8_t)((scaled >> 16) & 0xff);
                sp[3] = (uint8_t)((scaled >> 24) & 0xff);
            }
        }
    }
}

static void fill_out_urb(UacStream *s, struct usbdevfs_urb *urb) {
    uint64_t pkt_q16 = atomic_load(&s->fb_pkt_q16);
    int use_fb = atomic_load(&s->fb_locked) && pkt_q16 > 0;
    int is_playing = atomic_load(&s->playing);
    int fb = s->frame_bytes;
    uint8_t *base = (uint8_t *)urb->buffer;
    int tot_bytes = 0;
    long long consumed_total = 0;

    pthread_mutex_lock(&s->ring_lock);
    for (int p = 0; p < s->pkts_per_urb; p++) {
        int frames;
        if (use_fb) {
            s->q16_rem += pkt_q16;
            frames = (int)(s->q16_rem >> 16);
            s->q16_rem &= 0xFFFFULL;
        } else {
            s->rate_rem += (uint64_t)s->nominal_rate;
            frames = (int)(s->rate_rem / (uint64_t)s->packets_per_sec);
            s->rate_rem %= (uint64_t)s->packets_per_sec;
        }
        if (frames > s->max_frames_per_pkt) frames = s->max_frames_per_pkt;

        uint8_t *dst = base + tot_bytes;
        int pkt_bytes = frames * fb;

        if (is_playing && frames > 0 && s->ring_count > 0) {
            if (s->fade_out_pos >= 0) {
                s->fade_in_pos = s->fade_out_pos < s->ramp_len ? (s->ramp_len - 1 - s->fade_out_pos) : 0;
                s->fade_out_pos = -1;
            }
            int take = frames < s->ring_count ? frames : s->ring_count;
            int first = s->ring_cap_frames - s->ring_read;
            if (first > take) first = take;
            memcpy(dst, s->ring + (size_t)s->ring_read * fb, (size_t)first * fb);
            int second = take - first;
            if (second > 0) {
                memcpy(dst + (size_t)first * fb, s->ring, (size_t)second * fb);
            }
            s->ring_read = (s->ring_read + take) % s->ring_cap_frames;
            s->ring_count -= take;
            consumed_total += take;

            if (s->fade_in_pos < s->ramp_len) {
                apply_pcm_ramp_span(dst, take, s->channels, s->sub_bytes, s->is_float, s->fade_in_pos, s->ramp_len, 0);
                s->fade_in_pos += take;
            }
            if (take < frames) {
                /* Momentary underrun: smooth fade-out tail instead of hard step to zero */
                if (take > 1) apply_pcm_ramp_span(dst, take, s->channels, s->sub_bytes, s->is_float, 0, take, 1);
                memset(dst + (size_t)take * fb, 0, (size_t)(frames - take) * fb);
                s->fade_in_pos = 0;
                s->fade_out_pos = -1;
                atomic_fetch_add(&s->underrun_count, 1LL);
            }
            s->was_streaming = 1;
        } else if (!is_playing && s->was_streaming && frames > 0 && s->ring_count > 0) {
            /* Smooth ~5ms cross-packet hardware-edge fade-out on pause so high-sensitivity IEMs never click */
            if (s->fade_out_pos < 0) s->fade_out_pos = 0;
            int rem_fade = s->ramp_len - s->fade_out_pos;
            int take = frames < s->ring_count ? frames : s->ring_count;
            if (rem_fade > 0 && take > rem_fade) take = rem_fade;
            if (rem_fade <= 0) take = 0;
            if (take > 0) {
                int first = s->ring_cap_frames - s->ring_read;
                if (first > take) first = take;
                memcpy(dst, s->ring + (size_t)s->ring_read * fb, (size_t)first * fb);
                int second = take - first;
                if (second > 0) memcpy(dst + (size_t)first * fb, s->ring, (size_t)second * fb);
                s->ring_read = (s->ring_read + take) % s->ring_cap_frames;
                s->ring_count -= take;
                consumed_total += take;
                apply_pcm_ramp_span(dst, take, s->channels, s->sub_bytes, s->is_float, s->fade_out_pos, s->ramp_len, 1);
                s->fade_out_pos += take;
            }
            if (take < frames) memset(dst + (size_t)take * fb, 0, (size_t)(frames - take) * fb);
            if (s->fade_out_pos >= s->ramp_len || s->ring_count == 0) {
                s->was_streaming = 0;
                s->fade_out_pos = -1;
                s->fade_in_pos = 0;
            }
        } else if (pkt_bytes > 0) {
            if (is_playing && s->was_streaming && s->ring_count == 0) {
                atomic_fetch_add(&s->underrun_count, 1LL);
                s->fade_in_pos = 0;
                s->fade_out_pos = -1;
            } else if (!is_playing) {
                s->was_streaming = 0;
                s->fade_in_pos = 0;
                s->fade_out_pos = -1;
            }
            memset(dst, 0, (size_t)pkt_bytes);
        }

        urb->iso_frame_desc[p].length = (unsigned int)pkt_bytes;
        urb->iso_frame_desc[p].actual_length = 0;
        urb->iso_frame_desc[p].status = 0;
        tot_bytes += pkt_bytes;
    }
    if (consumed_total > 0) {
        atomic_fetch_add(&s->played_frames, consumed_total);
    }
    pthread_mutex_unlock(&s->ring_lock);

    urb->buffer_length = tot_bytes;
    urb->actual_length = 0;
    urb->status = 0;
    urb->error_count = 0;
    urb->flags = USBDEVFS_URB_ISO_ASAP;
}

static void handle_feedback_urb(UacStream *s, int fb_idx) {
    struct usbdevfs_urb *urb = s->fb_urbs[fb_idx];
    atomic_store(&s->fb_submitted[fb_idx], 0);
    if (urb->status == 0 && urb->iso_frame_desc[0].status == 0) {
        unsigned int alen = urb->iso_frame_desc[0].actual_length;
        const uint8_t *b = (const uint8_t *)urb->buffer;
        uint64_t q16 = 0;
        if (alen >= 4) {
            q16 = (uint64_t)b[0] | ((uint64_t)b[1] << 8) | ((uint64_t)b[2] << 16) | ((uint64_t)b[3] << 24);
        } else if (alen == 3) {
            /* UAC 1.0 Full-Speed 10.14 format -> shift left 2 bits to Q16.16 */
            q16 = ((uint64_t)b[0] | ((uint64_t)b[1] << 8) | ((uint64_t)b[2] << 16)) << 2;
        }
        if (q16 > 0 && s->packets_per_sec > 0) {
            int64_t lo = ((int64_t)s->nominal_rate * 98) / 100;
            int64_t hi = ((int64_t)s->nominal_rate * 102) / 100;
            uint64_t target_pkt_q16 = 0;
            /* UAC 2.0 High-Speed spec 5.12.4.2: feedback is always samples per 125us microframe (fb_base_hz=8000), regardless of bInterval! */
            int64_t hz_base = (int64_t)((q16 * (uint64_t)s->fb_base_hz + 32768ULL) >> 16);
            if (hz_base >= lo && hz_base <= hi) {
                target_pkt_q16 = (q16 * (uint64_t)s->fb_base_hz + (uint64_t)(s->packets_per_sec / 2)) / (uint64_t)s->packets_per_sec;
            } else {
                /* Fallback for quirk DACs that report samples per OUT packet interval or shifted 10.14 */
                int64_t hz_pkt = (int64_t)((q16 * (uint64_t)s->packets_per_sec + 32768ULL) >> 16);
                if (hz_pkt >= lo && hz_pkt <= hi) {
                    target_pkt_q16 = q16;
                } else {
                    uint64_t q16_alt = q16 << 2;
                    int64_t hz_alt = (int64_t)((q16_alt * (uint64_t)s->fb_base_hz + 32768ULL) >> 16);
                    if (hz_alt >= lo && hz_alt <= hi) {
                        target_pkt_q16 = (q16_alt * (uint64_t)s->fb_base_hz + (uint64_t)(s->packets_per_sec / 2)) / (uint64_t)s->packets_per_sec;
                    }
                }
            }
            if (target_pkt_q16 > 0) {
                uint64_t prev = atomic_load(&s->fb_pkt_q16);
                uint64_t smoothed = (prev == 0 || !atomic_load(&s->fb_locked))
                    ? target_pkt_q16
                    : ((prev * 3ULL + target_pkt_q16 + 2ULL) >> 2);
                atomic_store(&s->fb_pkt_q16, smoothed);
                atomic_store(&s->fb_locked, 1);
            }
        }
    }
    if (!atomic_load(&s->stopping)) {
        memset(urb->buffer, 0, 8);
        urb->iso_frame_desc[0].length = 4;
        urb->iso_frame_desc[0].actual_length = 0;
        urb->iso_frame_desc[0].status = 0;
        urb->buffer_length = 4;
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        pthread_mutex_lock(&s->urb_lock);
        if (!atomic_load(&s->stopping) && ioctl(s->fd, USBDEVFS_SUBMITURB, urb) == 0) {
            atomic_store(&s->fb_submitted[fb_idx], 1);
        }
        pthread_mutex_unlock(&s->urb_lock);
    }
}

static int submit_pending_out_urbs(UacStream *s) {
    int in_flight = 0;
    for (int i = 0; i < NUM_OUT_URBS; i++) {
        if (atomic_load(&s->out_submitted[i])) {
            in_flight++;
            continue;
        }
        fill_out_urb(s, s->out_urbs[i]);
        pthread_mutex_lock(&s->urb_lock);
        if (atomic_load(&s->stopping)) {
            pthread_mutex_unlock(&s->urb_lock);
            return -GM_ESHUTDOWN;
        }
        if (ioctl(s->fd, USBDEVFS_SUBMITURB, s->out_urbs[i]) == 0) {
            atomic_store(&s->out_submitted[i], 1);
            in_flight++;
            pthread_mutex_unlock(&s->urb_lock);
        } else {
            int err = GM_ERRNO;
            pthread_mutex_unlock(&s->urb_lock);
            if (err == GM_ENODEV || err == GM_ESHUTDOWN) return -err;
        }
    }
    return in_flight;
}

static void *uac_iso_worker(void *arg) {
    UacStream *s = (UacStream *)arg;
    setpriority(0, 0, -19);

    int in_flight = submit_pending_out_urbs(s);
    if (in_flight <= 0) {
        atomic_store(&s->error_code, in_flight < 0 ? in_flight : -GM_ERRNO);
        return NULL;
    }

    if (s->ep_fb_in > 0) {
        for (int i = 0; i < NUM_FB_URBS; i++) {
            s->fb_urbs[i]->iso_frame_desc[0].length = 4;
            s->fb_urbs[i]->iso_frame_desc[0].actual_length = 0;
            s->fb_urbs[i]->iso_frame_desc[0].status = 0;
            s->fb_urbs[i]->buffer_length = 4;
            s->fb_urbs[i]->flags = USBDEVFS_URB_ISO_ASAP;
            pthread_mutex_lock(&s->urb_lock);
            if (!atomic_load(&s->stopping) && ioctl(s->fd, USBDEVFS_SUBMITURB, s->fb_urbs[i]) == 0) {
                atomic_store(&s->fb_submitted[i], 1);
            }
            pthread_mutex_unlock(&s->urb_lock);
        }
    }

    int consec_err = 0;
    while (!atomic_load(&s->stopping)) {
        in_flight = submit_pending_out_urbs(s);
        if (in_flight < 0) {
            atomic_store(&s->error_code, in_flight);
            break;
        }
        if (in_flight == 0) {
            if (++consec_err > 100) {
                atomic_store(&s->error_code, -GM_EAGAIN);
                break;
            }
            struct gmusic_timespec ts = { 0, 2000000L };
            nanosleep(&ts, NULL);
            continue;
        }

        struct usbdevfs_urb *reaped = NULL;
        int rc = ioctl(s->fd, USBDEVFS_REAPURB, &reaped);
        if (rc < 0) {
            int err = GM_ERRNO;
            if (err == GM_EINTR || err == GM_EAGAIN) continue;
            if (err == GM_ENODEV || err == GM_ESHUTDOWN || ++consec_err > 60) {
                atomic_store(&s->error_code, -err);
                break;
            }
            struct gmusic_timespec ts = { 0, 1000000L };
            nanosleep(&ts, NULL);
            continue;
        }
        consec_err = 0;
        if (reaped == NULL) continue;

        uintptr_t tag = (uintptr_t)reaped->usercontext;
        if (atomic_load(&s->stopping)) {
            if (tag >= FB_TAG_BASE && tag < FB_TAG_BASE + NUM_FB_URBS) {
                atomic_store(&s->fb_submitted[(int)(tag - FB_TAG_BASE)], 0);
            } else if (tag >= 1 && tag <= NUM_OUT_URBS) {
                atomic_store(&s->out_submitted[(int)(tag - 1)], 0);
            }
            continue;
        }
        if (tag >= FB_TAG_BASE && tag < FB_TAG_BASE + NUM_FB_URBS) {
            handle_feedback_urb(s, (int)(tag - FB_TAG_BASE));
        } else if (tag >= 1 && tag <= NUM_OUT_URBS) {
            int idx = (int)(tag - 1);
            atomic_store(&s->out_submitted[idx], 0);
            fill_out_urb(s, reaped);
            pthread_mutex_lock(&s->urb_lock);
            if (atomic_load(&s->stopping)) {
                pthread_mutex_unlock(&s->urb_lock);
                break;
            }
            if (ioctl(s->fd, USBDEVFS_SUBMITURB, reaped) == 0) {
                atomic_store(&s->out_submitted[idx], 1);
                pthread_mutex_unlock(&s->urb_lock);
            } else {
                int err = GM_ERRNO;
                pthread_mutex_unlock(&s->urb_lock);
                if (err == GM_ENODEV || err == GM_ESHUTDOWN) {
                    atomic_store(&s->error_code, -err);
                    break;
                }
            }
        }
    }
    return NULL;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_UsbDacDriver_nativeGetSpeed(JNIEnv *env, jclass cls, jint fd) {
    (void)env; (void)cls;
    if (fd < 0) return 0;
    int sp = ioctl(fd, USBDEVFS_GET_SPEED, 0);
    return sp < 0 ? 0 : sp;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_UsbDacDriver_nativeClaim(JNIEnv *env, jclass cls, jint fd, jint acIf, jint asIf) {
    (void)env; (void)cls;
    if (fd < 0) return -1;
    int r = claim_interface_force(fd, acIf);
    if (r < 0) return r;
    if (asIf >= 0 && asIf != acIf) {
        r = claim_interface_force(fd, asIf);
        if (r < 0) {
            release_and_reconnect(fd, acIf);
            return r;
        }
    }
    ioctl(fd, USBDEVFS_FORBID_SUSPEND, 0);
    return 0;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_UsbDacDriver_nativeSetAlt(JNIEnv *env, jclass cls, jint fd, jint asIf, jint alt) {
    (void)env; (void)cls;
    struct usbdevfs_setinterface si;
    si.interface = (unsigned int)asIf;
    si.altsetting = (unsigned int)alt;
    return ioctl(fd, USBDEVFS_SETINTERFACE, &si) == 0 ? 0 : -GM_ERRNO;
}

JNIEXPORT void JNICALL Java_cn_pulse_player_UsbDacDriver_nativeRelease(JNIEnv *env, jclass cls, jint fd, jint acIf, jint asIf) {
    (void)env; (void)cls;
    if (fd < 0) return;
    if (asIf >= 0) {
        struct usbdevfs_setinterface si = { (unsigned int)asIf, 0U };
        ioctl(fd, USBDEVFS_SETINTERFACE, &si);
    }
    ioctl(fd, USBDEVFS_ALLOW_SUSPEND, 0);
    release_and_reconnect(fd, asIf);
    if (acIf >= 0 && acIf != asIf) {
        release_and_reconnect(fd, acIf);
    }
}

JNIEXPORT jlong JNICALL Java_cn_pulse_player_UsbDacDriver_nativeOpen(
        JNIEnv *env, jclass cls, jint fd, jint epOut, jint epFbIn,
        jint sampleRate, jint frameBytes, jint maxPktBytes, jint packetsPerSec,
        jint fbBaseHz, jint channels, jboolean isFloat) {
    (void)env; (void)cls;
    if (fd < 0 || sampleRate <= 0 || sampleRate > 1536000 || frameBytes < 2 || frameBytes > 16 || maxPktBytes < frameBytes || packetsPerSec < 125) {
        return 0;
    }
    UacStream *s = (UacStream *)calloc(1, sizeof(UacStream));
    if (!s) return 0;

    s->fd = fd;
    s->ep_out = epOut & 0xff;
    s->ep_fb_in = epFbIn > 0 ? (epFbIn & 0xff) : 0;
    s->nominal_rate = sampleRate;
    s->frame_bytes = frameBytes;
    s->channels = channels > 0 ? channels : 2;
    s->sub_bytes = frameBytes / s->channels;
    s->is_float = isFloat ? 1 : 0;
    s->max_pkt_bytes = maxPktBytes;
    s->max_frames_per_pkt = maxPktBytes / frameBytes;
    s->packets_per_sec = packetsPerSec;
    s->fb_base_hz = fbBaseHz >= 1000 ? fbBaseHz : packetsPerSec;
    s->pkts_per_urb = packetsPerSec >= 4000 ? 32 : 8;
    s->ramp_len = sampleRate / 200; /* ~5ms smooth cross-packet ramp */
    if (s->ramp_len < 64) s->ramp_len = 64;
    if (s->ramp_len > 1024) s->ramp_len = 1024;
    s->fade_in_pos = 0;
    s->fade_out_pos = -1;
    /* 1.8-second anti-stutter ring buffer so screen-off CPU sleep/GC or network hiccups never underrun */
    s->ring_cap_frames = (int)(((int64_t)sampleRate * 9) / 5);
    if (s->ring_cap_frames < 44100) s->ring_cap_frames = 44100;

    pthread_mutex_init(&s->ring_lock, NULL);
    pthread_mutex_init(&s->urb_lock, NULL);
    s->ring = (uint8_t *)calloc((size_t)s->ring_cap_frames, (size_t)frameBytes);
    if (!s->ring) {
        pthread_mutex_destroy(&s->ring_lock);
        pthread_mutex_destroy(&s->urb_lock);
        free(s);
        return 0;
    }

    /* Per USB 2.0/3.0 §9.4.5, isochronous endpoints do not support ENDPOINT_HALT; never issue CLEAR_HALT here. */

    size_t urb_sz = sizeof(struct usbdevfs_urb) + (size_t)s->pkts_per_urb * sizeof(struct usbdevfs_iso_packet_desc);
    size_t buf_sz = (size_t)s->pkts_per_urb * (size_t)maxPktBytes;
    for (int i = 0; i < NUM_OUT_URBS; i++) {
        s->out_urbs[i] = (struct usbdevfs_urb *)calloc(1, urb_sz);
        s->out_bufs[i] = (uint8_t *)calloc(1, buf_sz);
        if (!s->out_urbs[i] || !s->out_bufs[i]) goto fail;
        s->out_urbs[i]->type = USBDEVFS_URB_TYPE_ISO;
        s->out_urbs[i]->endpoint = (unsigned char)s->ep_out;
        s->out_urbs[i]->flags = USBDEVFS_URB_ISO_ASAP;
        s->out_urbs[i]->buffer = s->out_bufs[i];
        s->out_urbs[i]->number_of_packets = s->pkts_per_urb;
        s->out_urbs[i]->usercontext = (void *)(uintptr_t)(i + 1);
    }

    if (s->ep_fb_in > 0) {
        size_t fb_urb_sz = sizeof(struct usbdevfs_urb) + sizeof(struct usbdevfs_iso_packet_desc);
        for (int i = 0; i < NUM_FB_URBS; i++) {
            s->fb_urbs[i] = (struct usbdevfs_urb *)calloc(1, fb_urb_sz);
            s->fb_bufs[i] = (uint8_t *)calloc(1, 16);
            if (!s->fb_urbs[i] || !s->fb_bufs[i]) goto fail;
            s->fb_urbs[i]->type = USBDEVFS_URB_TYPE_ISO;
            s->fb_urbs[i]->endpoint = (unsigned char)s->ep_fb_in;
            s->fb_urbs[i]->flags = USBDEVFS_URB_ISO_ASAP;
            s->fb_urbs[i]->buffer = s->fb_bufs[i];
            s->fb_urbs[i]->number_of_packets = 1;
            s->fb_urbs[i]->usercontext = (void *)(uintptr_t)(FB_TAG_BASE + i);
        }
    }

    if (pthread_create(&s->thread, NULL, uac_iso_worker, s) != 0) goto fail;
    s->thread_started = 1;
    return (jlong)(uintptr_t)s;

fail:
    for (int i = 0; i < NUM_OUT_URBS; i++) { free(s->out_urbs[i]); free(s->out_bufs[i]); }
    for (int i = 0; i < NUM_FB_URBS; i++) { free(s->fb_urbs[i]); free(s->fb_bufs[i]); }
    free(s->ring);
    pthread_mutex_destroy(&s->ring_lock);
    pthread_mutex_destroy(&s->urb_lock);
    free(s);
    return 0;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_UsbDacDriver_nativeWrite(
        JNIEnv *env, jclass cls, jlong handle, jbyteArray data, jint offsetBytes, jint frames) {
    (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    if (!s || data == NULL || offsetBytes < 0 || frames <= 0 || atomic_load(&s->error_code) < 0) return -1;

    jsize arr_len = (*env)->GetArrayLength(env, data);
    int fb = s->frame_bytes;
    if (offsetBytes >= arr_len) return 0;

    pthread_mutex_lock(&s->ring_lock);
    int space = s->ring_cap_frames - s->ring_count;
    int max_fit = (int)(((int64_t)arr_len - (int64_t)offsetBytes) / fb);
    int to_write = frames < space ? frames : space;
    if (to_write > max_fit) to_write = max_fit;
    if (to_write > 0) {
        int first = s->ring_cap_frames - s->ring_write;
        if (first > to_write) first = to_write;
        (*env)->GetByteArrayRegion(env, data, offsetBytes, first * fb, (jbyte *)(s->ring + (size_t)s->ring_write * fb));
        if ((*env)->ExceptionCheck(env)) {
            pthread_mutex_unlock(&s->ring_lock);
            return -1;
        }
        int second = to_write - first;
        if (second > 0) {
            (*env)->GetByteArrayRegion(env, data, offsetBytes + first * fb, second * fb, (jbyte *)s->ring);
            if ((*env)->ExceptionCheck(env)) {
                pthread_mutex_unlock(&s->ring_lock);
                return -1;
            }
        }
        s->ring_write = (s->ring_write + to_write) % s->ring_cap_frames;
        s->ring_count += to_write;
    }
    pthread_mutex_unlock(&s->ring_lock);
    return to_write;
}

JNIEXPORT void JNICALL Java_cn_pulse_player_UsbDacDriver_nativeSetPlaying(JNIEnv *env, jclass cls, jlong handle, jboolean play) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    if (s) atomic_store(&s->playing, play ? 1 : 0);
}

JNIEXPORT void JNICALL Java_cn_pulse_player_UsbDacDriver_nativeFlush(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    if (!s) return;
    pthread_mutex_lock(&s->ring_lock);
    s->ring_read = 0;
    s->ring_write = 0;
    s->ring_count = 0;
    s->was_streaming = 0;
    s->fade_in_pos = 0;
    s->fade_out_pos = -1;
    atomic_store(&s->played_frames, 0LL);
    pthread_mutex_unlock(&s->ring_lock);
}

JNIEXPORT jlong JNICALL Java_cn_pulse_player_UsbDacDriver_nativePlayedFrames(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    return s ? (jlong)atomic_load(&s->played_frames) : 0LL;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_UsbDacDriver_nativeBufferedFrames(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    if (!s) return 0;
    pthread_mutex_lock(&s->ring_lock);
    int c = s->ring_count;
    pthread_mutex_unlock(&s->ring_lock);
    return c;
}

JNIEXPORT jlong JNICALL Java_cn_pulse_player_UsbDacDriver_nativeUnderruns(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    return s ? (jlong)atomic_load(&s->underrun_count) : 0LL;
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_UsbDacDriver_nativeFeedbackRateX10(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    if (!s || !atomic_load(&s->fb_locked)) return 0;
    uint64_t q16 = atomic_load(&s->fb_pkt_q16);
    if (q16 == 0) return 0;
    return (jint)((q16 * (uint64_t)s->packets_per_sec * 10ULL + 32768ULL) >> 16);
}

JNIEXPORT jint JNICALL Java_cn_pulse_player_UsbDacDriver_nativeStatus(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    if (!s) return -1;
    int err = atomic_load(&s->error_code);
    if (err < 0) return err;
    if (atomic_load(&s->fb_locked)) {
        uint64_t q16 = atomic_load(&s->fb_pkt_q16);
        if (q16 > 0) return (jint)((q16 * (uint64_t)s->packets_per_sec + 32768ULL) >> 16);
    }
    return s->nominal_rate;
}

static int count_submitted_urbs(UacStream *s) {
    int n = 0;
    for (int i = 0; i < NUM_OUT_URBS; i++) if (atomic_load(&s->out_submitted[i])) n++;
    for (int i = 0; i < NUM_FB_URBS; i++) if (atomic_load(&s->fb_submitted[i])) n++;
    return n;
}

JNIEXPORT void JNICALL Java_cn_pulse_player_UsbDacDriver_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    UacStream *s = (UacStream *)(uintptr_t)handle;
    if (!s) return;
    atomic_store(&s->playing, 0);
    pthread_mutex_lock(&s->urb_lock);
    atomic_store(&s->stopping, 1);
    for (int i = 0; i < NUM_OUT_URBS; i++) {
        if (atomic_load(&s->out_submitted[i]) && s->out_urbs[i]) ioctl(s->fd, USBDEVFS_DISCARDURB, s->out_urbs[i]);
    }
    for (int i = 0; i < NUM_FB_URBS; i++) {
        if (atomic_load(&s->fb_submitted[i]) && s->fb_urbs[i]) ioctl(s->fd, USBDEVFS_DISCARDURB, s->fb_urbs[i]);
    }
    pthread_mutex_unlock(&s->urb_lock);
    if (s->thread_started) {
        pthread_join(s->thread, NULL);
    }
    /* Wait briefly so asynchronous kernel URB discards finish reaping before free() and SETINTERFACE(0). */
    for (int tries = 0; tries < 120 && count_submitted_urbs(s) > 0; tries++) {
        struct usbdevfs_urb *reaped = NULL;
        while (ioctl(s->fd, USBDEVFS_REAPURBNDELAY, &reaped) == 0 && reaped != NULL) {
            uintptr_t tag = (uintptr_t)reaped->usercontext;
            if (tag >= FB_TAG_BASE && tag < FB_TAG_BASE + NUM_FB_URBS) {
                atomic_store(&s->fb_submitted[(int)(tag - FB_TAG_BASE)], 0);
            } else if (tag >= 1 && tag <= NUM_OUT_URBS) {
                atomic_store(&s->out_submitted[(int)(tag - 1)], 0);
            }
        }
        int err = GM_ERRNO;
        if (count_submitted_urbs(s) <= 0) break;
        if (err == GM_ENODEV || err == GM_ESHUTDOWN) break;
        struct gmusic_timespec ts = { 0, 1000000L };
        nanosleep(&ts, NULL);
    }
    for (int i = 0; i < NUM_OUT_URBS; i++) { free(s->out_urbs[i]); free(s->out_bufs[i]); }
    for (int i = 0; i < NUM_FB_URBS; i++) { free(s->fb_urbs[i]); free(s->fb_bufs[i]); }
    free(s->ring);
    pthread_mutex_destroy(&s->ring_lock);
    pthread_mutex_destroy(&s->urb_lock);
    free(s);
}

#include "gmusic_dec.h"
#include "gmusic_hq.h"
#include "gmusic_conv.h"
#include "gmusic_hpss.h"
#include "gmusic_aaudio.h"

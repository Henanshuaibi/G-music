/*
 * G-music Native Pure-C Bit-Exact Lossless Decoder & DSD64/128 LUT Decimator
 * Included directly by jni/gmusic_uac.c into libgmusic_uac.so (zero libm/external deps, -Wl,--no-undefined clean).
 *
 * 1. RFC 9639 Bit-Exact FLAC Frame Decoder (16/24-bit, FIXED 0..4, LPC 1..32, RICE/RICE2, L/R/M-S, CRC-8 & CRC-16)
 * 2. 128-Tap Symmetric Kaiser-Bessel DSD64/128 -> 32-bit Float PCM Byte-LUT Decimator (-83.5 dB @ 100kHz, -98.4 dB @ 150kHz)
 */
#ifndef GMUSIC_DEC_H
#define GMUSIC_DEC_H

#include <stdint.h>
#include <stddef.h>

/* --- Precomputed 128-tap symmetric Kaiser-Bessel LPF (64 half-coeffs, fc=37kHz @ 2.8224MHz, beta=7.8) --- */
static const float gm_dsd_half[64] = {
    -0.00001291f, -0.00002101f, -0.00003153f, -0.00004477f, -0.00006101f, -0.00008046f, -0.00010324f, -0.00012939f,
    -0.00015883f, -0.00019130f, -0.00022640f, -0.00026352f, -0.00030182f, -0.00034024f, -0.00037746f, -0.00041187f,
    -0.00044162f, -0.00046455f, -0.00047821f, -0.00047992f, -0.00046671f, -0.00043538f, -0.00038254f, -0.00030462f,
    -0.00019793f, -0.00005872f,  0.00011680f,  0.00033235f,  0.00059154f,  0.00089779f,  0.00125426f,  0.00166379f,
     0.00212877f,  0.00265114f,  0.00323226f,  0.00387289f,  0.00457309f,  0.00533220f,  0.00614879f,  0.00702062f,
     0.00794462f,  0.00891691f,  0.00993277f,  0.01098668f,  0.01207237f,  0.01318284f,  0.01431043f,  0.01544692f,
     0.01658358f,  0.01771132f,  0.01882073f,  0.01990226f,  0.02094633f,  0.02194343f,  0.02288426f,  0.02375989f,
     0.02456184f,  0.02528222f,  0.02591388f,  0.02645044f,  0.02688646f,  0.02721747f,  0.02744007f,  0.02755195f
};

static int gm_dsd_tables_ready = 0;
static float gm_dsd_lut[8][256];
static uint8_t gm_bitrev[256];

static void gm_dsd_init_tables(void) {
    if (gm_dsd_tables_ready) return;
    for (int b = 0; b < 256; b++) {
        uint8_t r = 0;
        for (int k = 0; k < 8; k++) {
            if (b & (1 << k)) r |= (uint8_t)(1u << (7 - k));
        }
        gm_bitrev[b] = r;
    }
    /* Each byte holds 8 MSB-first DSD bits: bit 7 is earliest in time within that byte */
    for (int j = 0; j < 8; j++) {
        for (int b = 0; b < 256; b++) {
            float acc = 0.0f;
            for (int k = 0; k < 8; k++) {
                float bit_val = ((b >> (7 - k)) & 1) ? 1.0f : -1.0f;
                acc += bit_val * gm_dsd_half[j * 8 + k];
            }
            gm_dsd_lut[j][b] = acc;
        }
    }
    gm_dsd_tables_ready = 1;
}

static inline float gm_bq_step(float x, float b0, float b1, float b2, float a1, float a2, float *z1, float *z2) {
    float y = b0 * x + *z1;
    *z1 = b1 * x - a1 * y + *z2;
    *z2 = b2 * x - a2 * y;
    return y;
}

/*
 * Decimates stereo planar DSD bytes (4 bytes = 32 DSD bits per PCM output sample) -> interleaved float L/R.
 * dsd_l / dsd_r: planar input byte arrays of length >= out_frames * 4.
 * lsb_first: 1 for .dsf (LSB-first per byte), 0 for .dff (MSB-first per byte).
 * state_bytes: 32-byte persistent shift register (16 bytes L + 16 bytes R), initialized to 0x69 (DSD silence).
 * bq_state: optional 8-float persistent state for 4th-order Butterworth ultrasonic Sigma-Delta LPF (26.5kHz @ 88.2kHz).
 */
static int gm_dsd_decimate_stereo(
    const uint8_t *dsd_l, const uint8_t *dsd_r,
    int out_frames, int lsb_first,
    uint8_t *state_bytes, float *bq_state, float *out_pcm
) {
    gm_dsd_init_tables();
    if (!dsd_l || !dsd_r || !state_bytes || !out_pcm || out_frames <= 0) return 0;
    uint8_t *stL = state_bytes;
    uint8_t *stR = state_bytes + 16;
    for (int f = 0; f < out_frames; f++) {
        /* Shift 16-byte sliding window left by 4 bytes and push 4 new MSB-first bytes */
        for (int i = 0; i < 12; i++) {
            stL[i] = stL[i + 4];
            stR[i] = stR[i + 4];
        }
        int base = f * 4;
        for (int i = 0; i < 4; i++) {
            uint8_t bl = dsd_l[base + i];
            uint8_t br = dsd_r[base + i];
            stL[12 + i] = lsb_first ? gm_bitrev[bl] : bl;
            stR[12 + i] = lsb_first ? gm_bitrev[br] : br;
        }
        float accL = 0.0f, accR = 0.0f;
        for (int j = 0; j < 8; j++) {
            accL += gm_dsd_lut[j][stL[j]] + gm_dsd_lut[j][gm_bitrev[stL[15 - j]]];
            accR += gm_dsd_lut[j][stR[j]] + gm_dsd_lut[j][gm_bitrev[stR[15 - j]]];
        }
        /* +3 dB gentle SACD gain alignment (standard SACD 0 dBFS = 50% modulation depth -> 0.707 peak) */
        float yL = accL * 1.41421356f;
        float yR = accR * 1.41421356f;
        if (bq_state) {
            /* 4th-order Butterworth ultrasonic Sigma-Delta noise cleanup (fc = 0.30 * pcmRate: 26.5 kHz @ 88.2 kHz) */
            yL = gm_bq_step(yL, 0.34839083f, 0.69678167f, 0.34839083f, 0.32897568f, 0.06458765f, &bq_state[0], &bq_state[1]);
            yL = gm_bq_step(yL, 0.47986127f, 0.95972254f, 0.47986127f, 0.45311952f, 0.46632557f, &bq_state[2], &bq_state[3]);
            yR = gm_bq_step(yR, 0.34839083f, 0.69678167f, 0.34839083f, 0.32897568f, 0.06458765f, &bq_state[4], &bq_state[5]);
            yR = gm_bq_step(yR, 0.47986127f, 0.95972254f, 0.47986127f, 0.45311952f, 0.46632557f, &bq_state[6], &bq_state[7]);
        }
        out_pcm[f * 2]     = yL;
        out_pcm[f * 2 + 1] = yR;
    }
    return out_frames;
}

/* ==================== RFC 9639 Pure-C Bit-Exact 16/24-bit FLAC Frame Decoder ==================== */

static uint8_t gm_crc8(const uint8_t *data, int len) {
    uint8_t crc = 0;
    for (int i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) {
            crc = (crc & 0x80u) ? (uint8_t)((crc << 1) ^ 0x07u) : (uint8_t)(crc << 1);
        }
    }
    return crc;
}

static uint16_t gm_crc16(const uint8_t *data, int len) {
    uint16_t crc = 0;
    for (int i = 0; i < len; i++) {
        crc ^= (uint16_t)((uint16_t)data[i] << 8);
        for (int b = 0; b < 8; b++) {
            crc = (crc & 0x8000u) ? (uint16_t)((crc << 1) ^ 0x8005u) : (uint16_t)(crc << 1);
        }
    }
    return crc;
}

typedef struct {
    const uint8_t *buf;
    int len;
    int byte_pos;
    int bit_pos; /* 0..7 MSB-first inside buf[byte_pos] */
    int err;
} gm_br_t;

static inline uint32_t gm_br_read_u(gm_br_t *br, int n) {
    if (n <= 0) return 0;
    if (n > 32) { br->err = 1; return 0; }
    uint32_t val = 0;
    int rem = n;
    while (rem > 0) {
        if (br->byte_pos >= br->len) { br->err = 1; return 0; }
        int avail = 8 - br->bit_pos;
        int take = rem < avail ? rem : avail;
        uint32_t mask = (1u << take) - 1u;
        uint32_t bits = ((uint32_t)br->buf[br->byte_pos] >> (avail - take)) & mask;
        val = (val << take) | bits;
        br->bit_pos += take;
        if (br->bit_pos >= 8) { br->bit_pos = 0; br->byte_pos++; }
        rem -= take;
    }
    return val;
}

static inline int32_t gm_br_read_s(gm_br_t *br, int n) {
    uint32_t u = gm_br_read_u(br, n);
    if (n >= 32 || n <= 0) return (int32_t)u;
    uint32_t sign = 1u << (n - 1);
    return (int32_t)((u ^ sign) - sign);
}

static inline uint32_t gm_br_read_unary(gm_br_t *br) {
    uint32_t q = 0;
    while (br->byte_pos < br->len) {
        uint8_t cur = (uint8_t)(br->buf[br->byte_pos] << br->bit_pos);
        if (cur != 0) {
            while ((cur & 0x80u) == 0) {
                q++;
                cur <<= 1;
                br->bit_pos++;
            }
            br->bit_pos++;
            if (br->bit_pos >= 8) { br->bit_pos = 0; br->byte_pos++; }
            return q;
        }
        q += (uint32_t)(8 - br->bit_pos);
        br->bit_pos = 0;
        br->byte_pos++;
        if (q > 100000u) { br->err = 1; return 0; }
    }
    br->err = 1;
    return 0;
}

static int gm_flac_read_utf8(gm_br_t *br, uint64_t *out) {
    uint32_t b0 = gm_br_read_u(br, 8);
    if (br->err) return -1;
    if ((b0 & 0x80u) == 0) { *out = b0; return 0; }
    int extra = 0;
    uint64_t val = 0;
    if ((b0 & 0xE0u) == 0xC0u)      { extra = 1; val = b0 & 0x1Fu; }
    else if ((b0 & 0xF0u) == 0xE0u) { extra = 2; val = b0 & 0x0Fu; }
    else if ((b0 & 0xF8u) == 0xF0u) { extra = 3; val = b0 & 0x07u; }
    else if ((b0 & 0xFCu) == 0xF8u) { extra = 4; val = b0 & 0x03u; }
    else if ((b0 & 0xFEu) == 0xFCu) { extra = 5; val = b0 & 0x01u; }
    else if (b0 == 0xFEu)           { extra = 6; val = 0; }
    else return -1;
    for (int i = 0; i < extra; i++) {
        uint32_t bx = gm_br_read_u(br, 8);
        if (br->err || (bx & 0xC0u) != 0x80u) return -1;
        val = (val << 6) | (bx & 0x3Fu);
    }
    *out = val;
    return 0;
}

static int gm_flac_decode_residual(gm_br_t *br, int blocksize, int pred_order, int32_t *out) {
    uint32_t method = gm_br_read_u(br, 2);
    if (br->err || method > 1u) return -1;
    int param_bits = (method == 0u) ? 4 : 5;
    uint32_t esc_val = (method == 0u) ? 15u : 31u;
    int part_order = (int)gm_br_read_u(br, 4);
    if (br->err || part_order > 15) return -1;
    int num_parts = 1 << part_order;
    if ((blocksize % num_parts) != 0) return -1;
    int part_samples = blocksize / num_parts;
    if (part_samples < pred_order) return -1;

    int idx = pred_order;
    for (int p = 0; p < num_parts; p++) {
        int count = (p == 0) ? (part_samples - pred_order) : part_samples;
        uint32_t param = gm_br_read_u(br, param_bits);
        if (br->err) return -1;
        if (param == esc_val) {
            int raw_bits = (int)gm_br_read_u(br, 5);
            if (br->err || raw_bits > 32) return -1;
            for (int i = 0; i < count; i++) {
                out[idx++] = raw_bits == 0 ? 0 : gm_br_read_s(br, raw_bits);
            }
        } else {
            for (int i = 0; i < count; i++) {
                uint32_t q = gm_br_read_unary(br);
                uint32_t r = param > 0 ? gm_br_read_u(br, (int)param) : 0u;
                if (br->err) return -1;
                uint32_t u = (q << param) | r;
                out[idx++] = (int32_t)((u >> 1) ^ (uint32_t)(-(int32_t)(u & 1u)));
            }
        }
        if (br->err) return -1;
    }
    return 0;
}

static int gm_flac_decode_subframe(gm_br_t *br, int blocksize, int bps, int32_t *out) {
    if (gm_br_read_u(br, 1) != 0u) return -1; /* mandatory 0 pad bit */
    uint32_t type = gm_br_read_u(br, 6);
    int wasted = 0;
    if (gm_br_read_u(br, 1) != 0u) {
        wasted = (int)gm_br_read_unary(br) + 1;
        if (br->err || wasted >= bps) return -1;
        bps -= wasted;
    }
    if (br->err || bps <= 0 || bps > 32) return -1;

    if (type == 0u) {
        /* CONSTANT */
        int32_t c = gm_br_read_s(br, bps);
        if (br->err) return -1;
        for (int i = 0; i < blocksize; i++) out[i] = c;
    } else if (type == 1u) {
        /* VERBATIM */
        for (int i = 0; i < blocksize; i++) out[i] = gm_br_read_s(br, bps);
        if (br->err) return -1;
    } else if (type >= 8u && type <= 12u) {
        /* FIXED order 0..4 */
        int order = (int)(type - 8u);
        if (order > blocksize) return -1;
        for (int i = 0; i < order; i++) out[i] = gm_br_read_s(br, bps);
        if (br->err) return -1;
        if (gm_flac_decode_residual(br, blocksize, order, out) != 0) return -1;
        if (order == 1) {
            for (int i = 1; i < blocksize; i++) out[i] = (int32_t)((int64_t)out[i] + out[i - 1]);
        } else if (order == 2) {
            for (int i = 2; i < blocksize; i++) out[i] = (int32_t)((int64_t)out[i] + 2LL * out[i - 1] - out[i - 2]);
        } else if (order == 3) {
            for (int i = 3; i < blocksize; i++) out[i] = (int32_t)((int64_t)out[i] + 3LL * out[i - 1] - 3LL * out[i - 2] + out[i - 3]);
        } else if (order == 4) {
            for (int i = 4; i < blocksize; i++) out[i] = (int32_t)((int64_t)out[i] + 4LL * out[i - 1] - 6LL * out[i - 2] + 4LL * out[i - 3] - out[i - 4]);
        }
    } else if (type >= 32u) {
        /* LPC order 1..32 */
        int order = (int)(type - 31u);
        if (order < 1 || order > 32 || order > blocksize) return -1;
        for (int i = 0; i < order; i++) out[i] = gm_br_read_s(br, bps);
        int qlp_prec = (int)gm_br_read_u(br, 4) + 1;
        if (br->err || qlp_prec >= 16) return -1;
        int qlp_shift = (int)gm_br_read_s(br, 5);
        if (br->err || qlp_shift < 0) return -1;
        int32_t coeffs[32];
        for (int i = 0; i < order; i++) coeffs[i] = gm_br_read_s(br, qlp_prec);
        if (br->err) return -1;
        if (gm_flac_decode_residual(br, blocksize, order, out) != 0) return -1;
        for (int i = order; i < blocksize; i++) {
            int64_t acc = 0;
            for (int j = 0; j < order; j++) {
                acc += (int64_t)coeffs[j] * (int64_t)out[i - 1 - j];
            }
            out[i] = (int32_t)((int64_t)out[i] + (acc >> qlp_shift));
        }
    } else {
        return -1;
    }

    if (wasted > 0) {
        for (int i = 0; i < blocksize; i++) {
            out[i] = (int32_t)((uint32_t)out[i] << wasted);
        }
    }
    return 0;
}

/*
 * Decodes one complete RFC 9639 FLAC frame starting at buf[0..len-1].
 * out_meta[0] = bytes_consumed, out_meta[1] = decoded_frames, out_meta[2] = channels,
 * out_meta[3] = sample_rate, out_meta[4] = bits_per_sample.
 * Returns >= 0 (decoded_frames) on success, -2 if buffer needs more bytes, -1 on invalid/corrupt frame.
 */
static int gm_flac_decode_frame(
    const uint8_t *buf, int len,
    int def_rate, int def_bps,
    float *out_pcm, int max_out_samples,
    int32_t *scratch_ch, int max_blocksize,
    int *out_meta
) {
    if (!buf || len < 16 || !out_pcm || !scratch_ch || !out_meta) return -2;
    if (buf[0] != 0xFFu || (buf[1] & 0xFCu) != 0xF8u) return -1;

    gm_br_t br;
    br.buf = buf; br.len = len; br.byte_pos = 2; br.bit_pos = 0; br.err = 0;

    int bs_code = (int)gm_br_read_u(&br, 4);
    int sr_code = (int)gm_br_read_u(&br, 4);
    int ch_code = (int)gm_br_read_u(&br, 4);
    int ss_code = (int)gm_br_read_u(&br, 3);
    if (gm_br_read_u(&br, 1) != 0u || br.err) return -1;

    uint64_t frame_or_sample_no = 0;
    if (gm_flac_read_utf8(&br, &frame_or_sample_no) != 0) return -1;

    int blocksize = 0;
    if (bs_code == 1) blocksize = 192;
    else if (bs_code >= 2 && bs_code <= 5) blocksize = 576 << (bs_code - 2);
    else if (bs_code == 6) blocksize = (int)gm_br_read_u(&br, 8) + 1;
    else if (bs_code == 7) blocksize = (int)gm_br_read_u(&br, 16) + 1;
    else if (bs_code >= 8 && bs_code <= 15) blocksize = 256 << (bs_code - 8);
    else return -1;

    static const int SR_TBL[12] = { 0, 88200, 176400, 192000, 8000, 16000, 22050, 24000, 32000, 44100, 48000, 96000 };
    int sample_rate = def_rate;
    if (sr_code >= 1 && sr_code <= 11) sample_rate = SR_TBL[sr_code];
    else if (sr_code == 12) sample_rate = (int)gm_br_read_u(&br, 8) * 1000;
    else if (sr_code == 13) sample_rate = (int)gm_br_read_u(&br, 16);
    else if (sr_code == 14) sample_rate = (int)gm_br_read_u(&br, 16) * 10;
    else if (sr_code == 15) return -1;

    static const int SS_TBL[8] = { 0, 8, 12, -1, 16, 20, 24, 32 };
    int bps = ss_code == 0 ? def_bps : SS_TBL[ss_code];
    if (bps <= 0 || bps > 32) return -1;

    int channels = (ch_code <= 7) ? (ch_code + 1) : ((ch_code <= 10) ? 2 : -1);
    if (channels <= 0 || channels > 2) return -1; /* stereo/mono fast-path; >2ch falls back cleanly to MediaCodec */

    int hdr_bytes = br.byte_pos;
    uint8_t expect_crc8 = (uint8_t)gm_br_read_u(&br, 8);
    if (br.err) return -2;
    if (gm_crc8(buf, hdr_bytes) != expect_crc8) return -1;

    if (blocksize <= 0 || blocksize > max_blocksize || blocksize * channels > max_out_samples) return -1;

    for (int ch = 0; ch < channels; ch++) {
        int sub_bps = bps;
        if ((ch_code == 8 && ch == 1) || (ch_code == 9 && ch == 0) || (ch_code == 10 && ch == 1)) {
            sub_bps = bps + 1;
        }
        if (gm_flac_decode_subframe(&br, blocksize, sub_bps, scratch_ch + ch * max_blocksize) != 0) {
            return br.err ? -2 : -1;
        }
    }

    /* Zero-pad to next byte boundary and verify frame CRC-16 */
    if (br.bit_pos != 0) {
        if (gm_br_read_u(&br, 8 - br.bit_pos) != 0u) return -1;
    }
    int payload_end = br.byte_pos;
    if (payload_end + 2 > len) return -2;
    uint16_t file_crc16 = (uint16_t)(((uint16_t)buf[payload_end] << 8) | buf[payload_end + 1]);
    if (gm_crc16(buf, payload_end) != file_crc16) return -1;

    int32_t *c0 = scratch_ch;
    int32_t *c1 = scratch_ch + max_blocksize;
    if (channels == 2) {
        if (ch_code == 8) {
            /* Left-Side: R = L - S */
            for (int i = 0; i < blocksize; i++) c1[i] = c0[i] - c1[i];
        } else if (ch_code == 9) {
            /* Right-Side: L = R + S */
            for (int i = 0; i < blocksize; i++) c0[i] = c0[i] + c1[i];
        } else if (ch_code == 10) {
            /* Mid-Side exact RFC 9639 reconstruction */
            for (int i = 0; i < blocksize; i++) {
                int64_t mid = (int64_t)c0[i];
                int64_t side = (int64_t)c1[i];
                mid = (mid * 2LL) + (side & 1LL);
                c0[i] = (int32_t)((mid + side) >> 1);
                c1[i] = (int32_t)((mid - side) >> 1);
            }
        }
    }

    double inv_scale = 1.0 / (double)(1ULL << (bps - 1));
    if (channels == 2) {
        for (int i = 0; i < blocksize; i++) {
            out_pcm[i * 2]     = (float)(c0[i] * inv_scale);
            out_pcm[i * 2 + 1] = (float)(c1[i] * inv_scale);
        }
    } else {
        for (int i = 0; i < blocksize; i++) {
            out_pcm[i] = (float)(c0[i] * inv_scale);
        }
    }

    out_meta[0] = payload_end + 2;
    out_meta[1] = blocksize;
    out_meta[2] = channels;
    out_meta[3] = sample_rate;
    out_meta[4] = bps;
    return blocksize;
}

#ifdef JNIEXPORT
JNIEXPORT jint JNICALL
Java_cn_pulse_player_NativeLosslessDecoder_nativeDsdToPcm(
    JNIEnv *env, jclass cls,
    jbyteArray jDsdL, jbyteArray jDsdR,
    jint outFrames, jboolean lsbFirst,
    jbyteArray jState, jfloatArray jBqState, jfloatArray jOutPcm
) {
    (void)cls;
    if (!jDsdL || !jDsdR || !jState || !jOutPcm || outFrames <= 0) return 0;
    if ((*env)->GetArrayLength(env, jDsdL) < outFrames * 4 ||
        (*env)->GetArrayLength(env, jDsdR) < outFrames * 4 ||
        (*env)->GetArrayLength(env, jState) < 32 ||
        (*env)->GetArrayLength(env, jOutPcm) < outFrames * 2) return -1;
    jbyte *l = (*env)->GetByteArrayElements(env, jDsdL, NULL);
    jbyte *r = (*env)->GetByteArrayElements(env, jDsdR, NULL);
    jbyte *st = (*env)->GetByteArrayElements(env, jState, NULL);
    jfloat *bq = (jBqState && (*env)->GetArrayLength(env, jBqState) >= 8) ? (*env)->GetFloatArrayElements(env, jBqState, NULL) : NULL;
    jfloat *out = (*env)->GetFloatArrayElements(env, jOutPcm, NULL);
    int res = -1;
    if (l && r && st && out) {
        res = gm_dsd_decimate_stereo((const uint8_t *)l, (const uint8_t *)r, (int)outFrames, lsbFirst ? 1 : 0, (uint8_t *)st, (float *)bq, (float *)out);
    }
    if (l) (*env)->ReleaseByteArrayElements(env, jDsdL, l, JNI_ABORT);
    if (r) (*env)->ReleaseByteArrayElements(env, jDsdR, r, JNI_ABORT);
    if (st) (*env)->ReleaseByteArrayElements(env, jState, st, 0);
    if (bq) (*env)->ReleaseFloatArrayElements(env, jBqState, bq, 0);
    if (out) (*env)->ReleaseFloatArrayElements(env, jOutPcm, out, 0);
    return (jint)res;
}

JNIEXPORT jint JNICALL
Java_cn_pulse_player_NativeLosslessDecoder_nativeDecodeFlacFrame(
    JNIEnv *env, jclass cls,
    jbyteArray jBuf, jint offset, jint len,
    jint defRate, jint defBps,
    jfloatArray jOutPcm, jintArray jScratch, jintArray jMeta
) {
    (void)cls;
    if (!jBuf || !jOutPcm || !jScratch || !jMeta || offset < 0 || len < 16) return -2;
    jsize bufLen = (*env)->GetArrayLength(env, jBuf);
    if (offset + len > bufLen) return -2;
    jsize maxOut = (*env)->GetArrayLength(env, jOutPcm);
    jsize scrLen = (*env)->GetArrayLength(env, jScratch);
    if (scrLen < 32768 || (*env)->GetArrayLength(env, jMeta) < 5) return -1;

    jbyte *buf = (*env)->GetByteArrayElements(env, jBuf, NULL);
    jfloat *out = (*env)->GetFloatArrayElements(env, jOutPcm, NULL);
    jint *scr = (*env)->GetIntArrayElements(env, jScratch, NULL);
    int meta[5] = { 0, 0, 0, 0, 0 };
    int res = -1;
    if (buf && out && scr) {
        res = gm_flac_decode_frame(
            (const uint8_t *)(buf + offset), (int)len,
            (int)defRate, (int)defBps,
            (float *)out, (int)maxOut,
            (int32_t *)scr, (int)(scrLen / 2),
            meta
        );
    }
    if (buf) (*env)->ReleaseByteArrayElements(env, jBuf, buf, JNI_ABORT);
    if (out) (*env)->ReleaseFloatArrayElements(env, jOutPcm, out, 0);
    if (scr) (*env)->ReleaseIntArrayElements(env, jScratch, scr, JNI_ABORT);
    if (res > 0) {
        jint jmeta[5] = { meta[0], meta[1], meta[2], meta[3], meta[4] };
        (*env)->SetIntArrayRegion(env, jMeta, 0, 5, jmeta);
    }
    return (jint)res;
}
#endif /* JNIEXPORT */

#endif /* GMUSIC_DEC_H */

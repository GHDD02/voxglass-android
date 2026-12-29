#include "audio_dsp.h"

#include <math.h>
#include <stdlib.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

struct VoxGlassDspState {
    double hpf_b0;
    double hpf_b1;
    double hpf_b2;
    double hpf_a1;
    double hpf_a2;
    double hpf_z1;
    double hpf_z2;

    float rms_env;
    float cur_gain;

    float mid_env;
    float side_env;
    float cinema_gain;
};

static inline float sanitize_sample(float x) {
    if (!isfinite(x)) {
        return 0.0f;
    }
    return x;
}

static inline float clampf(float x, float lo, float hi) {
    if (x < lo) return lo;
    if (x > hi) return hi;
    return x;
}

static void init_hpf_coeffs(VoxGlassDspState *st, double fc_hz, double fs_hz) {
    const double k = tan(M_PI * fc_hz / fs_hz);
    const double sqrt2 = 1.41421356237309504880;
    const double norm = 1.0 / (1.0 + sqrt2 * k + k * k);
    st->hpf_b0 = norm;
    st->hpf_b1 = -2.0 * norm;
    st->hpf_b2 = norm;
    st->hpf_a1 = 2.0 * (k * k - 1.0) * norm;
    st->hpf_a2 = (1.0 - sqrt2 * k + k * k) * norm;
}

VoxGlassDspState *voxglass_dsp_create(void) {
    VoxGlassDspState *st = (VoxGlassDspState *)calloc(1, sizeof(VoxGlassDspState));
    if (!st) {
        return NULL;
    }
    init_hpf_coeffs(st, 85.0, 16000.0);
    voxglass_dsp_reset(st);
    return st;
}

void voxglass_dsp_reset(VoxGlassDspState *st) {
    if (!st) {
        return;
    }
    st->hpf_z1 = 0.0;
    st->hpf_z2 = 0.0;
    st->rms_env = 0.0f;
    st->cur_gain = 1.0f;
    st->mid_env = 0.0f;
    st->side_env = 0.0f;
    st->cinema_gain = 1.0f;
}

void voxglass_dsp_free(VoxGlassDspState *st) {
    free(st);
}

void voxglass_dsp_stereo_cinema_to_mono(
    VoxGlassDspState *st,
    const float *stereo_interleaved,
    float *mono_out,
    size_t frames,
    int sample_rate
) {
    if (!st || !stereo_interleaved || !mono_out || frames == 0) {
        return;
    }

    float fs = (sample_rate >= 8000) ? (float)sample_rate : 16000.0f;
    float alpha = 1.0f - expf(-1.0f / (0.015f * fs));
    if (!isfinite(alpha) || alpha < 0.0001f) {
        alpha = 0.004f;
    } else if (alpha > 0.25f) {
        alpha = 0.25f;
    }
    float gain_alpha = 1.0f - expf(-1.0f / (0.020f * fs));
    if (!isfinite(gain_alpha) || gain_alpha < 0.0001f) {
        gain_alpha = 0.003f;
    } else if (gain_alpha > 0.25f) {
        gain_alpha = 0.25f;
    }

    float mid_env = st->mid_env;
    float side_env = st->side_env;
    float cinema_gain = st->cinema_gain;

    for (size_t i = 0; i < frames; i++) {
        float l = sanitize_sample(stereo_interleaved[2 * i]);
        float r = sanitize_sample(stereo_interleaved[2 * i + 1]);
        float mid = 0.5f * (l + r);
        float side = 0.5f * (l - r);

        float mid_e = mid * mid;
        float side_e = side * side;
        mid_env += alpha * (mid_e - mid_env);
        side_env += alpha * (side_e - side_env);

        /* Centered dialogue keeps side ~= 0 => gain = 1.0. Wide stereo music/SFX smoothly ducks. */
        float g = mid_env / (mid_env + 0.65f * side_env + 1e-7f);
        g = clampf(g, 0.35f, 1.0f);
        cinema_gain += gain_alpha * (g - cinema_gain);

        mono_out[i] = clampf(mid * cinema_gain, -1.0f, 1.0f);
    }

    st->mid_env = mid_env;
    st->side_env = side_env;
    st->cinema_gain = cinema_gain;
}

void voxglass_dsp_process_mono(
    VoxGlassDspState *st,
    float *pcm16k,
    size_t n,
    int cinema_mode
) {
    if (!st || !pcm16k || n == 0) {
        return;
    }

    const double b0 = st->hpf_b0;
    const double b1 = st->hpf_b1;
    const double b2 = st->hpf_b2;
    const double a1 = st->hpf_a1;
    const double a2 = st->hpf_a2;
    double z1 = st->hpf_z1;
    double z2 = st->hpf_z2;

    double sum_sq = 0.0;
    for (size_t i = 0; i < n; i++) {
        double x = (double)sanitize_sample(pcm16k[i]);
        double y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        float yf = isfinite(y) ? (float)y : 0.0f;
        pcm16k[i] = yf;
        sum_sq += (double)yf * (double)yf;
    }

    st->hpf_z1 = z1;
    st->hpf_z2 = z2;

    float chunk_rms = (float)sqrt(sum_sq / (double)n);
    if (!isfinite(chunk_rms) || chunk_rms < 0.0f) {
        chunk_rms = 0.0f;
    }

    float rms_env = st->rms_env;
    float dt = (float)n / 16000.0f;
    float tau = (chunk_rms > rms_env) ? 0.08f : 0.35f;
    float env_alpha = 1.0f - expf(-dt / tau);
    if (!isfinite(env_alpha) || env_alpha < 0.02f) {
        env_alpha = 0.02f;
    } else if (env_alpha > 0.85f) {
        env_alpha = 0.85f;
    }
    rms_env += env_alpha * (chunk_rms - rms_env);
    st->rms_env = rms_env;

    float target_gain = 1.0f;
    if (rms_env > 0.003f) {
        float target_rms = cinema_mode ? 0.13f : 0.12f;
        target_gain = clampf(target_rms / rms_env, 0.35f, 4.5f);
    }

    float cur_gain = st->cur_gain;
    for (size_t i = 0; i < n; i++) {
        cur_gain += 0.004f * (target_gain - cur_gain);
        float v = pcm16k[i] * cur_gain;
        if (v > 0.85f) {
            v = 0.85f + 0.15f * tanhf((v - 0.85f) / 0.15f);
        } else if (v < -0.85f) {
            v = -0.85f + 0.15f * tanhf((v + 0.85f) / 0.15f);
        }
        pcm16k[i] = clampf(sanitize_sample(v), -1.0f, 1.0f);
    }
    st->cur_gain = cur_gain;
}

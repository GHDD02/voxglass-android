#ifndef VOXGLASS_AUDIO_DSP_H
#define VOXGLASS_AUDIO_DSP_H

#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct VoxGlassDspState VoxGlassDspState;

/* Allocates and initializes a real-time speech DSP state for 16 kHz processing. */
VoxGlassDspState *voxglass_dsp_create(void);

/* Resets all filter and envelope states (call between independent streams). */
void voxglass_dsp_reset(VoxGlassDspState *st);

/* Frees a DSP state previously created by voxglass_dsp_create. */
void voxglass_dsp_free(VoxGlassDspState *st);

/*
 * Converts interleaved stereo PCM (L, R, L, R...) into mono while attenuating
 * wide-panned stereo music/effects and preserving centered dialogue (Mid-Side).
 * Safe if mono_out aliases stereo_interleaved.
 */
void voxglass_dsp_stereo_cinema_to_mono(
    VoxGlassDspState *st,
    const float *stereo_interleaved,
    float *mono_out,
    size_t frames,
    int sample_rate
);

/*
 * Processes 16 kHz mono PCM in-place:
 *   1. Non-finite sanitization
 *   2. 2nd-order Butterworth 85 Hz high-pass filter (removes rumble/sub-bass)
 *   3. Noise-floor-gated soft RMS compressor
 *   4. Soft tanh knee limiter bounded strictly to [-1.0, 1.0]
 */
void voxglass_dsp_process_mono(
    VoxGlassDspState *st,
    float *pcm16k,
    size_t n,
    int cinema_mode
);

#ifdef __cplusplus
}
#endif

#endif /* VOXGLASS_AUDIO_DSP_H */

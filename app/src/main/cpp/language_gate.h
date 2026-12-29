#ifndef VOXGLASS_LANGUAGE_GATE_H
#define VOXGLASS_LANGUAGE_GATE_H

#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    GATE_OK = 0,
    GATE_NO_SPEECH = 1,
    GATE_UNSUPPORTED_LANGUAGE = 2
} VoxGlassGateStatus;

typedef struct {
    VoxGlassGateStatus status;
    char lang[16];      /* "ru", "en", or "" when rejected */
    char top_lang[32];  /* raw top-1 language code from tinylid */
    float p_ru;
    float p_en;
    float top_prob;
    float best_foreign_prob;
    float speech_sec;
} VoxGlassGateResult;

const char *voxglass_gate_status_str(VoxGlassGateStatus status);

/* Strictly evaluates raw tinylid probabilities (without sister-language redistribution).
 * Only "ru" and "en" are allowed. Foreign languages (including "uk", "tg", "fr", "de",
 * "ar", "zh", "other", etc.) are rejected with GATE_UNSUPPORTED_LANGUAGE. */
void voxglass_eval_language_gate(
    const char *const *langs,
    const float *probs,
    size_t n_langs,
    float speech_sec,
    const char *mode,
    VoxGlassGateResult *out
);

#ifdef __cplusplus
}
#endif

#endif

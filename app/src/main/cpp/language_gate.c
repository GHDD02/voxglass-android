#include "language_gate.h"

#include <ctype.h>
#include <math.h>
#include <string.h>

static int eq_ascii_ci(const char *a, const char *b) {
    if (!a || !b) {
        return 0;
    }
    while (*a && *b) {
        if (tolower((unsigned char)*a) != tolower((unsigned char)*b)) {
            return 0;
        }
        a++;
        b++;
    }
    return *a == '\0' && *b == '\0';
}

static void copy_str(char *dst, size_t dst_len, const char *src) {
    if (!dst || dst_len == 0) {
        return;
    }
    if (!src) {
        dst[0] = '\0';
        return;
    }
    size_t n = strlen(src);
    if (n >= dst_len) {
        n = dst_len - 1;
    }
    memcpy(dst, src, n);
    dst[n] = '\0';
}

static float sanitize_prob(float p) {
    if (!isfinite(p) || p < 0.0f) {
        return 0.0f;
    }
    if (p > 1.0f) {
        return 1.0f;
    }
    return p;
}

const char *voxglass_gate_status_str(VoxGlassGateStatus status) {
    switch (status) {
        case GATE_OK:
            return "OK";
        case GATE_NO_SPEECH:
            return "NO_SPEECH";
        case GATE_UNSUPPORTED_LANGUAGE:
        default:
            return "UNSUPPORTED_LANGUAGE";
    }
}

void voxglass_eval_language_gate(
    const char *const *langs,
    const float *probs,
    size_t n_langs,
    float speech_sec,
    const char *mode,
    VoxGlassGateResult *out
) {
    if (!out) {
        return;
    }
    memset(out, 0, sizeof(*out));
    out->status = GATE_UNSUPPORTED_LANGUAGE;
    out->speech_sec = isfinite(speech_sec) && speech_sec > 0.0f ? speech_sec : 0.0f;

    if (out->speech_sec < 0.40f) {
        out->status = GATE_NO_SPEECH;
        return;
    }

    if (!langs || !probs || n_langs == 0) {
        out->status = GATE_UNSUPPORTED_LANGUAGE;
        return;
    }

    float p_ru = 0.0f;
    float p_en = 0.0f;
    float top_prob = -1.0f;
    const char *top_lang = "";
    float best_foreign = 0.0f;

    for (size_t i = 0; i < n_langs; i++) {
        const char *code = langs[i] ? langs[i] : "";
        float p = sanitize_prob(probs[i]);
        if (eq_ascii_ci(code, "ru")) {
            p_ru = p;
        } else if (eq_ascii_ci(code, "en")) {
            p_en = p;
        } else if (p > best_foreign) {
            best_foreign = p;
        }

        if (p > top_prob) {
            top_prob = p;
            top_lang = code;
        }
    }

    if (top_prob < 0.0f) {
        top_prob = 0.0f;
    }

    out->p_ru = p_ru;
    out->p_en = p_en;
    out->top_prob = top_prob;
    out->best_foreign_prob = best_foreign;
    copy_str(out->top_lang, sizeof(out->top_lang), top_lang);

    int is_short = (out->speech_sec < 2.2f);
    int top_is_ru = eq_ascii_ci(top_lang, "ru");
    int top_is_en = eq_ascii_ci(top_lang, "en");
    float sum_allowed = p_ru + p_en;

    const char *req_mode = (mode && mode[0] != '\0') ? mode : "auto";
    if (eq_ascii_ci(req_mode, "ru") || eq_ascii_ci(req_mode, "en")) {
        int want_ru = eq_ascii_ci(req_mode, "ru");
        float sel_p = want_ru ? p_ru : p_en;
        int top_is_selected = want_ru ? top_is_ru : top_is_en;
        int top_is_other_allowed = want_ru ? top_is_en : top_is_ru;

        float min_direct = is_short ? 0.35f : 0.45f;
        int allow_direct = top_is_selected && sel_p >= min_direct;
        int allow_bilingual = top_is_other_allowed && sel_p >= 0.25f && sum_allowed >= 0.65f;

        if (allow_direct || allow_bilingual) {
            out->status = GATE_OK;
            copy_str(out->lang, sizeof(out->lang), want_ru ? "ru" : "en");
        } else {
            out->status = GATE_UNSUPPORTED_LANGUAGE;
            out->lang[0] = '\0';
        }
        return;
    }

    /* Default: "auto" (strictly Russian or English only) */
    if (!top_is_ru && !top_is_en) {
        out->status = GATE_UNSUPPORTED_LANGUAGE;
        out->lang[0] = '\0';
        return;
    }

    float winner_p = top_is_ru ? p_ru : p_en;
    float min_winner = is_short ? 0.45f : 0.55f;
    float min_sum = is_short ? 0.58f : 0.68f;

    if (winner_p >= min_winner &&
        sum_allowed >= min_sum &&
        best_foreign < winner_p * 0.80f) {
        out->status = GATE_OK;
        copy_str(out->lang, sizeof(out->lang), top_is_ru ? "ru" : "en");
    } else {
        out->status = GATE_UNSUPPORTED_LANGUAGE;
        out->lang[0] = '\0';
    }
}

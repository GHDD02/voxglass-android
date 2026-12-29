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
        case GATE_NEED_MORE_SPEECH:
            return "NEED_MORE_SPEECH";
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
    int is_final,
    VoxGlassGateResult *out
) {
    if (!out) {
        return;
    }
    memset(out, 0, sizeof(*out));
    out->status = is_final ? GATE_UNSUPPORTED_LANGUAGE : GATE_NEED_MORE_SPEECH;
    out->speech_sec = isfinite(speech_sec) && speech_sec > 0.0f ? speech_sec : 0.0f;

    if (!is_final && out->speech_sec < 0.40f) {
        out->status = GATE_NEED_MORE_SPEECH;
        return;
    }
    if (out->speech_sec < 0.35f) {
        out->status = GATE_NO_SPEECH;
        return;
    }

    if (!langs || !probs || n_langs == 0) {
        out->status = is_final ? GATE_UNSUPPORTED_LANGUAGE : GATE_NEED_MORE_SPEECH;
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

    int top_is_ru = eq_ascii_ci(top_lang, "ru");
    int top_is_en = eq_ascii_ci(top_lang, "en");
    float sum_allowed = p_ru + p_en;

    const char *req_mode = (mode && mode[0] != '\0') ? mode : "auto";
    int is_manual = eq_ascii_ci(req_mode, "ru") || eq_ascii_ci(req_mode, "en");
    int want_ru = eq_ascii_ci(req_mode, "ru");

    if (!is_final && out->speech_sec < 2.60f) {
        if (out->speech_sec < 1.15f) {
            /* Early fast accept ONLY on high-confidence RU/EN; never reject yet. */
            if (is_manual) {
                float sel_p = want_ru ? p_ru : p_en;
                int top_match = want_ru ? top_is_ru : top_is_en;
                if (top_match && sel_p >= 0.70f && best_foreign < sel_p * 0.50f) {
                    out->status = GATE_OK;
                    copy_str(out->lang, sizeof(out->lang), want_ru ? "ru" : "en");
                    return;
                }
            } else if ((top_is_ru || top_is_en)) {
                float winner_p = top_is_ru ? p_ru : p_en;
                if (winner_p >= 0.70f && best_foreign < winner_p * 0.50f) {
                    out->status = GATE_OK;
                    copy_str(out->lang, sizeof(out->lang), top_is_ru ? "ru" : "en");
                    return;
                }
            }
            out->status = GATE_NEED_MORE_SPEECH;
            out->lang[0] = '\0';
            return;
        }

        /* 1.15s <= speech_sec < 2.60s */
        if (is_manual) {
            float sel_p = want_ru ? p_ru : p_en;
            int top_is_selected = want_ru ? top_is_ru : top_is_en;
            int top_is_other_allowed = want_ru ? top_is_en : top_is_ru;
            int allow_direct = top_is_selected && sel_p >= 0.30f && best_foreign < sel_p * 0.90f;
            int allow_bilingual = top_is_other_allowed && sel_p >= 0.18f && sum_allowed >= 0.55f;
            if (allow_direct || allow_bilingual) {
                out->status = GATE_OK;
                copy_str(out->lang, sizeof(out->lang), want_ru ? "ru" : "en");
                return;
            }
        } else if (top_is_ru || top_is_en) {
            float winner_p = top_is_ru ? p_ru : p_en;
            if (winner_p >= 0.40f && sum_allowed >= 0.44f && best_foreign < winner_p * 0.85f) {
                out->status = GATE_OK;
                copy_str(out->lang, sizeof(out->lang), top_is_ru ? "ru" : "en");
                return;
            }
        }

        /* Early reject only when clearly foreign over >= 1.60s of speech */
        if (out->speech_sec >= 1.60f &&
            !top_is_ru && !top_is_en &&
            top_prob >= 0.72f &&
            sum_allowed < 0.18f) {
            out->status = GATE_UNSUPPORTED_LANGUAGE;
            out->lang[0] = '\0';
            return;
        }

        out->status = GATE_NEED_MORE_SPEECH;
        out->lang[0] = '\0';
        return;
    }

    /* Final decision (is_final == 1 or speech_sec >= 2.60s) */
    int is_short = (out->speech_sec < 2.0f);
    if (is_manual) {
        float sel_p = want_ru ? p_ru : p_en;
        int top_is_selected = want_ru ? top_is_ru : top_is_en;
        int top_is_other_allowed = want_ru ? top_is_en : top_is_ru;

        float min_direct = is_short ? 0.25f : 0.35f;
        int allow_direct = top_is_selected && sel_p >= min_direct && best_foreign < sel_p * 0.90f;
        int allow_bilingual = top_is_other_allowed && sel_p >= 0.15f && sum_allowed >= 0.50f;

        if (allow_direct || allow_bilingual) {
            out->status = GATE_OK;
            copy_str(out->lang, sizeof(out->lang), want_ru ? "ru" : "en");
        } else {
            out->status = GATE_UNSUPPORTED_LANGUAGE;
            out->lang[0] = '\0';
        }
        return;
    }

    if (!top_is_ru && !top_is_en) {
        out->status = GATE_UNSUPPORTED_LANGUAGE;
        out->lang[0] = '\0';
        return;
    }

    float winner_p = top_is_ru ? p_ru : p_en;
    float min_winner = is_short ? 0.32f : 0.42f;
    float min_sum = is_short ? 0.35f : 0.48f;

    if (winner_p >= min_winner &&
        sum_allowed >= min_sum &&
        best_foreign < winner_p * 0.85f) {
        out->status = GATE_OK;
        copy_str(out->lang, sizeof(out->lang), top_is_ru ? "ru" : "en");
    } else {
        out->status = GATE_UNSUPPORTED_LANGUAGE;
        out->lang[0] = '\0';
    }
}

#define _GNU_SOURCE

#include <jni.h>
#include <math.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#ifdef __ANDROID__
#include <android/log.h>
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "VoxGlassJNI", __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "VoxGlassJNI", __VA_ARGS__)
#else
#define LOGE(...) fprintf(stderr, "[VoxGlassJNI ERROR] " __VA_ARGS__)
#define LOGI(...) do { } while (0)
#endif

#include "audio_dsp.h"
#include "language_gate.h"
#include "tinyasr.h"
#include "tinylid.h"

typedef struct {
    tinyasr_models *asr;
    TinylidModel *lid;
    uint32_t lid_lang_count;
    const char **lid_langs;
} VoxGlassModels;

static jclass g_string_class = NULL;
static jmethodID g_string_ctor = NULL;
static jstring g_utf8_name = NULL;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }
    jclass local_str = (*env)->FindClass(env, "java/lang/String");
    if (!local_str) {
        return JNI_ERR;
    }
    g_string_class = (jclass)(*env)->NewGlobalRef(env, local_str);
    (*env)->DeleteLocalRef(env, local_str);
    if (!g_string_class) {
        return JNI_ERR;
    }
    g_string_ctor = (*env)->GetMethodID(env, g_string_class, "<init>", "([BLjava/lang/String;)V");
    if (!g_string_ctor) {
        return JNI_ERR;
    }
    jstring local_utf8 = (*env)->NewStringUTF(env, "UTF-8");
    if (!local_utf8) {
        return JNI_ERR;
    }
    g_utf8_name = (jstring)(*env)->NewGlobalRef(env, local_utf8);
    (*env)->DeleteLocalRef(env, local_utf8);
    if (!g_utf8_name) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL JNI_OnUnload(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) == JNI_OK && env) {
        if (g_string_class) {
            (*env)->DeleteGlobalRef(env, g_string_class);
            g_string_class = NULL;
        }
        if (g_utf8_name) {
            (*env)->DeleteGlobalRef(env, g_utf8_name);
            g_utf8_name = NULL;
        }
    }
}

/* Converts standard UTF-8 (including 4-byte supplementary characters) into a Java String safely. */
static jstring utf8_to_jstring(JNIEnv *env, const char *s) {
    if (!s) {
        return NULL;
    }
    size_t len = strlen(s);
    if (g_string_class && g_string_ctor && g_utf8_name) {
        jbyteArray bytes = (*env)->NewByteArray(env, (jsize)len);
        if (!bytes) {
            return NULL;
        }
        if (len > 0) {
            (*env)->SetByteArrayRegion(env, bytes, 0, (jsize)len, (const jbyte *)s);
        }
        jstring result = (jstring)(*env)->NewObject(env, g_string_class, g_string_ctor, bytes, g_utf8_name);
        (*env)->DeleteLocalRef(env, bytes);
        return result;
    }
    return (*env)->NewStringUTF(env, s);
}

static double monotonic_clock(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0.0;
    }
    return (double)ts.tv_sec + (double)ts.tv_nsec * 1e-9;
}

/* Official tinyasr.h Android big-core pinning helper, clamped to [1, 4]. */
static int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE];
    int n = 0;
    int max_cap = 0;
    int big = 0;

    for (; n < CPU_SETSIZE; n++) {
        char path[80];
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (!f) {
            break;
        }
        if (fscanf(f, "%d", &cap[n]) != 1) {
            cap[n] = 0;
        }
        fclose(f);
        if (cap[n] > max_cap) {
            max_cap = cap[n];
        }
    }

    if (max_cap <= 0 || n <= 0) {
        return 0;
    }

    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) {
        if (cap[i] * 10 >= max_cap * 9) {
            CPU_SET(i, &set);
            big++;
            if (big >= 4) {
                break;
            }
        }
    }

    if (big > 0) {
        if (sched_setaffinity(0, sizeof(set), &set) != 0) {
            LOGE("sched_setaffinity failed");
            return 0;
        }
    }
    return big;
}

static uint8_t *read_entire_file(const char *path, size_t *out_len) {
    if (!path || !out_len) {
        return NULL;
    }
    *out_len = 0;
    FILE *f = fopen(path, "rb");
    if (!f) {
        return NULL;
    }
    if (fseek(f, 0, SEEK_END) != 0) {
        fclose(f);
        return NULL;
    }
    long sz = ftell(f);
    if (sz <= 0) {
        fclose(f);
        return NULL;
    }
    if (fseek(f, 0, SEEK_SET) != 0) {
        fclose(f);
        return NULL;
    }
    uint8_t *buf = (uint8_t *)malloc((size_t)sz);
    if (!buf) {
        fclose(f);
        return NULL;
    }
    size_t got = fread(buf, 1, (size_t)sz, f);
    fclose(f);
    if (got != (size_t)sz) {
        free(buf);
        return NULL;
    }
    *out_len = (size_t)sz;
    return buf;
}

static void json_escape(const char *src, char *dst, size_t dst_len) {
    if (!dst || dst_len == 0) {
        return;
    }
    size_t j = 0;
    if (src) {
        for (size_t i = 0; src[i] != '\0' && j + 2 < dst_len; i++) {
            unsigned char c = (unsigned char)src[i];
            if (c == '"' || c == '\\') {
                dst[j++] = '\\';
                dst[j++] = (char)c;
            } else if (c >= 0x20) {
                dst[j++] = (char)c;
            }
        }
    }
    dst[j] = '\0';
}

static float *copy_pcm_slice(JNIEnv *env, jfloatArray pcm, jint offset, jint length, size_t *out_len) {
    *out_len = 0;
    if (!pcm || offset < 0 || length < 0) {
        return NULL;
    }
    jsize total = (*env)->GetArrayLength(env, pcm);
    if (offset > total || length > total - offset) {
        return NULL;
    }
    if (length == 0) {
        return NULL;
    }
    float *buf = (float *)malloc((size_t)length * sizeof(float));
    if (!buf) {
        return NULL;
    }
    (*env)->GetFloatArrayRegion(env, pcm, offset, length, buf);
    if ((*env)->ExceptionCheck(env)) {
        free(buf);
        return NULL;
    }
    *out_len = (size_t)length;
    return buf;
}

static void free_models_internal(VoxGlassModels *vm) {
    if (!vm) {
        return;
    }
    free(vm->lid_langs);
    vm->lid_langs = NULL;
    if (vm->lid) {
        tinylid_free(vm->lid);
        vm->lid = NULL;
    }
    if (vm->asr) {
        tinyasr_free(vm->asr);
        vm->asr = NULL;
    }
    free(vm);
}

JNIEXPORT jint JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativePinCurrentThreadToBigCores(
    JNIEnv *env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
    return (jint)pin_to_big_cores();
}

JNIEXPORT jlong JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeLoadModels(
    JNIEnv *env,
    jobject thiz,
    jstring asr_path_j,
    jstring vad_path_j,
    jstring para_path_j,
    jstring lid_path_j,
    jint threads
) {
    (void)thiz;
    if (!asr_path_j || !vad_path_j || !lid_path_j) {
        return 0L;
    }

    const char *asr_path = (*env)->GetStringUTFChars(env, asr_path_j, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, vad_path_j, NULL);
    const char *para_path = para_path_j ? (*env)->GetStringUTFChars(env, para_path_j, NULL) : NULL;
    const char *lid_path = (*env)->GetStringUTFChars(env, lid_path_j, NULL);

    VoxGlassModels *vm = NULL;
    if (!asr_path || !vad_path || !lid_path) {
        goto cleanup;
    }

    vm = (VoxGlassModels *)calloc(1, sizeof(VoxGlassModels));
    if (!vm) {
        goto cleanup;
    }

    char err[512];
    err[0] = '\0';
    vm->asr = tinyasr_load_file(asr_path, vad_path, err, sizeof(err));
    if (!vm->asr) {
        LOGE("tinyasr_load_file failed: %s", err);
        free_models_internal(vm);
        vm = NULL;
        goto cleanup;
    }

    if (para_path && para_path[0] != '\0') {
        err[0] = '\0';
        if (!tinyasr_set_para_file(vm->asr, para_path, err, sizeof(err))) {
            LOGE("tinyasr_set_para_file failed (continuing without tinypar): %s", err);
        }
    }

    size_t lid_len = 0;
    uint8_t *lid_bytes = read_entire_file(lid_path, &lid_len);
    if (!lid_bytes) {
        LOGE("Failed to read tinylid model file");
        free_models_internal(vm);
        vm = NULL;
        goto cleanup;
    }
    vm->lid = tinylid_load(lid_bytes, lid_len);
    free(lid_bytes);
    if (!vm->lid) {
        LOGE("tinylid_load failed");
        free_models_internal(vm);
        vm = NULL;
        goto cleanup;
    }

    size_t vad_len = 0;
    uint8_t *vad_bytes = read_entire_file(vad_path, &vad_len);
    if (!vad_bytes) {
        LOGE("Failed to read silero_vad model file for tinylid");
        free_models_internal(vm);
        vm = NULL;
        goto cleanup;
    }
    int32_t vad_rc = tinylid_set_vad(vm->lid, vad_bytes, vad_len);
    free(vad_bytes);
    if (vad_rc != 0) {
        LOGE("tinylid_set_vad failed");
        free_models_internal(vm);
        vm = NULL;
        goto cleanup;
    }

    uint32_t n_langs = tinylid_num_languages(vm->lid);
    if (n_langs == 0) {
        LOGE("tinylid reported 0 languages");
        free_models_internal(vm);
        vm = NULL;
        goto cleanup;
    }
    vm->lid_langs = (const char **)calloc(n_langs, sizeof(const char *));
    if (!vm->lid_langs) {
        free_models_internal(vm);
        vm = NULL;
        goto cleanup;
    }
    vm->lid_lang_count = n_langs;
    for (uint32_t i = 0; i < n_langs; i++) {
        vm->lid_langs[i] = tinylid_language(vm->lid, i);
    }

    uint32_t use_threads = (threads > 0 && threads <= 8) ? (uint32_t)threads : 1u;
    tinyasr_set_threads(vm->asr, use_threads);
    tinylid_set_threads(vm->lid, use_threads);
    LOGI("VoxGlass models loaded (threads=%u, lid_langs=%u)", use_threads, n_langs);

cleanup:
    if (asr_path) (*env)->ReleaseStringUTFChars(env, asr_path_j, asr_path);
    if (vad_path) (*env)->ReleaseStringUTFChars(env, vad_path_j, vad_path);
    if (para_path && para_path_j) (*env)->ReleaseStringUTFChars(env, para_path_j, para_path);
    if (lid_path) (*env)->ReleaseStringUTFChars(env, lid_path_j, lid_path);

    return (jlong)(intptr_t)vm;
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFreeModels(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    VoxGlassModels *vm = (VoxGlassModels *)(intptr_t)handle;
    free_models_internal(vm);
}

static void soft_normalize_quiet_audio(float *audio, size_t n) {
    if (!audio || n == 0) {
        return;
    }
    float peak = 0.0f;
    for (size_t i = 0; i < n; i++) {
        float a = fabsf(audio[i]);
        if (isfinite(a) && a > peak) {
            peak = a;
        }
    }
    if (peak >= 0.004f && peak < 0.25f) {
        float gain = 0.45f / peak;
        if (gain > 6.0f) {
            gain = 6.0f;
        }
        for (size_t i = 0; i < n; i++) {
            float v = audio[i] * gain;
            if (v > 1.0f) v = 1.0f;
            else if (v < -1.0f) v = -1.0f;
            audio[i] = v;
        }
    }
}

JNIEXPORT jstring JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeDetectLanguage(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jfloatArray pcm_j,
    jint offset,
    jint length,
    jboolean exact,
    jboolean is_final,
    jstring mode_j
) {
    (void)thiz;
    VoxGlassModels *vm = (VoxGlassModels *)(intptr_t)handle;
    if (!vm || !vm->lid || vm->lid_lang_count == 0) {
        return utf8_to_jstring(env, "{\"status\":\"NO_SPEECH\",\"lang\":\"\",\"pRu\":0.0,\"pEn\":0.0,\"topLang\":\"\",\"topProb\":0.0,\"speechSec\":0.0}");
    }

    const char *mode = mode_j ? (*env)->GetStringUTFChars(env, mode_j, NULL) : "auto";
    size_t n = 0;
    float *audio = copy_pcm_slice(env, pcm_j, offset, length, &n);
    VoxGlassGateResult res;
    memset(&res, 0, sizeof(res));

    if (!audio || n == 0) {
        res.status = is_final ? GATE_NO_SPEECH : GATE_NEED_MORE_SPEECH;
        goto format_out;
    }

    soft_normalize_quiet_audio(audio, n);

    float *speech = (float *)malloc(n * sizeof(float));
    if (!speech) {
        free(audio);
        res.status = is_final ? GATE_NO_SPEECH : GATE_NEED_MORE_SPEECH;
        goto format_out;
    }

    int64_t speech_n = tinylid_speech(vm->lid, audio, n, speech);
    free(audio);

    if (speech_n < 0) {
        free(speech);
        res.status = is_final ? GATE_NO_SPEECH : GATE_NEED_MORE_SPEECH;
        goto format_out;
    }

    float speech_sec = (float)speech_n / 16000.0f;
    if (speech_sec < (is_final ? 0.35f : 0.40f)) {
        free(speech);
        voxglass_eval_language_gate(vm->lid_langs, NULL, 0, speech_sec, mode, is_final ? 1 : 0, &res);
        goto format_out;
    }

    float *probs = (float *)calloc(vm->lid_lang_count, sizeof(float));
    if (!probs) {
        free(speech);
        res.status = is_final ? GATE_UNSUPPORTED_LANGUAGE : GATE_NEED_MORE_SPEECH;
        goto format_out;
    }

    int32_t pred_rc = tinylid_predict_parallel(
        vm->lid,
        speech,
        (size_t)speech_n,
        16000u,
        exact ? 1 : 0,
        probs
    );
    free(speech);

    if (pred_rc != 0) {
        free(probs);
        res.status = is_final ? GATE_UNSUPPORTED_LANGUAGE : GATE_NEED_MORE_SPEECH;
        res.speech_sec = speech_sec;
        goto format_out;
    }

    voxglass_eval_language_gate(
        vm->lid_langs,
        probs,
        vm->lid_lang_count,
        speech_sec,
        mode,
        is_final ? 1 : 0,
        &res
    );
    free(probs);

format_out:
    if (mode_j && mode) {
        (*env)->ReleaseStringUTFChars(env, mode_j, mode);
    }

    char escaped_top[80];
    json_escape(res.top_lang, escaped_top, sizeof(escaped_top));

    char json[320];
    snprintf(
        json,
        sizeof(json),
        "{\"status\":\"%s\",\"lang\":\"%s\",\"pRu\":%.4f,\"pEn\":%.4f,\"topLang\":\"%s\",\"topProb\":%.4f,\"speechSec\":%.3f}",
        voxglass_gate_status_str(res.status),
        res.lang,
        res.p_ru,
        res.p_en,
        escaped_top,
        res.top_prob,
        res.speech_sec
    );
    return utf8_to_jstring(env, json);
}

JNIEXPORT jlong JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeSessionNew(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jstring lang_j,
    jint beam,
    jint low_cpu
) {
    (void)thiz;
    VoxGlassModels *vm = (VoxGlassModels *)(intptr_t)handle;
    if (!vm || !vm->asr || !lang_j) {
        return 0L;
    }
    const char *lang = (*env)->GetStringUTFChars(env, lang_j, NULL);
    if (!lang) {
        return 0L;
    }
    char err[512];
    err[0] = '\0';
    tinyasr_session *s = tinyasr_session_new(
        vm->asr,
        lang,
        monotonic_clock,
        beam > 0 ? (uint32_t)beam : 4u,
        low_cpu,
        err,
        sizeof(err)
    );
    (*env)->ReleaseStringUTFChars(env, lang_j, lang);
    if (!s) {
        LOGE("tinyasr_session_new failed: %s", err);
        return 0L;
    }
    return (jlong)(intptr_t)s;
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeSessionSetContext(
    JNIEnv *env,
    jobject thiz,
    jlong session_handle,
    jstring title_j,
    jstring description_j,
    jstring caption_j,
    jfloat score
) {
    (void)thiz;
    tinyasr_session *s = (tinyasr_session *)(intptr_t)session_handle;
    if (!s) {
        return;
    }
    const char *title = title_j ? (*env)->GetStringUTFChars(env, title_j, NULL) : NULL;
    const char *desc = description_j ? (*env)->GetStringUTFChars(env, description_j, NULL) : NULL;
    const char *cap = caption_j ? (*env)->GetStringUTFChars(env, caption_j, NULL) : NULL;

    tinyasr_session_set_context(s, title, desc, cap, score);

    if (title_j && title) (*env)->ReleaseStringUTFChars(env, title_j, title);
    if (description_j && desc) (*env)->ReleaseStringUTFChars(env, description_j, desc);
    if (caption_j && cap) (*env)->ReleaseStringUTFChars(env, caption_j, cap);
}

JNIEXPORT jstring JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeSessionPush(
    JNIEnv *env,
    jobject thiz,
    jlong session_handle,
    jfloatArray pcm_j,
    jint offset,
    jint length
) {
    (void)thiz;
    tinyasr_session *s = (tinyasr_session *)(intptr_t)session_handle;
    if (!s) {
        return utf8_to_jstring(env, "[]");
    }
    size_t n = 0;
    float *pcm = copy_pcm_slice(env, pcm_j, offset, length, &n);
    if (!pcm || n == 0) {
        free(pcm);
        return utf8_to_jstring(env, "[]");
    }
    const char *ev = tinyasr_session_push(s, pcm, n);
    free(pcm);
    return utf8_to_jstring(env, ev ? ev : "[]");
}

JNIEXPORT jstring JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeSessionFinish(
    JNIEnv *env,
    jobject thiz,
    jlong session_handle
) {
    (void)thiz;
    tinyasr_session *s = (tinyasr_session *)(intptr_t)session_handle;
    if (!s) {
        return utf8_to_jstring(env, "[]");
    }
    const char *ev = tinyasr_session_finish(s);
    return utf8_to_jstring(env, ev ? ev : "[]");
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeSessionFree(
    JNIEnv *env,
    jobject thiz,
    jlong session_handle
) {
    (void)env;
    (void)thiz;
    tinyasr_session *s = (tinyasr_session *)(intptr_t)session_handle;
    if (s) {
        tinyasr_session_free(s);
    }
}

JNIEXPORT jlong JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFileNew(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jstring lang_j,
    jint beam
) {
    (void)thiz;
    VoxGlassModels *vm = (VoxGlassModels *)(intptr_t)handle;
    if (!vm || !vm->asr || !lang_j) {
        return 0L;
    }
    const char *lang = (*env)->GetStringUTFChars(env, lang_j, NULL);
    if (!lang) {
        return 0L;
    }
    char err[512];
    err[0] = '\0';
    tinyasr_file *f = tinyasr_file_new(
        vm->asr,
        lang,
        beam > 0 ? (uint32_t)beam : 4u,
        err,
        sizeof(err)
    );
    (*env)->ReleaseStringUTFChars(env, lang_j, lang);
    if (!f) {
        LOGE("tinyasr_file_new failed: %s", err);
        return 0L;
    }
    return (jlong)(intptr_t)f;
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFileSetContext(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle,
    jstring title_j,
    jstring description_j,
    jstring caption_j,
    jfloat score
) {
    (void)thiz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (!f) {
        return;
    }
    const char *title = title_j ? (*env)->GetStringUTFChars(env, title_j, NULL) : NULL;
    const char *desc = description_j ? (*env)->GetStringUTFChars(env, description_j, NULL) : NULL;
    const char *cap = caption_j ? (*env)->GetStringUTFChars(env, caption_j, NULL) : NULL;

    tinyasr_file_set_context(f, title, desc, cap, score);

    if (title_j && title) (*env)->ReleaseStringUTFChars(env, title_j, title);
    if (description_j && desc) (*env)->ReleaseStringUTFChars(env, description_j, desc);
    if (caption_j && cap) (*env)->ReleaseStringUTFChars(env, caption_j, cap);
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFilePush(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle,
    jfloatArray pcm_j,
    jint offset,
    jint length
) {
    (void)thiz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (!f) {
        return;
    }
    size_t n = 0;
    float *pcm = copy_pcm_slice(env, pcm_j, offset, length, &n);
    if (pcm && n > 0) {
        tinyasr_file_push(f, pcm, n);
    }
    free(pcm);
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFileFinish(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)env;
    (void)thiz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (f) {
        tinyasr_file_finish(f);
    }
}

JNIEXPORT jstring JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFileNext(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)thiz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (!f) {
        return NULL;
    }
    const char *ws = tinyasr_file_next(f);
    if (!ws) {
        return NULL;
    }
    return utf8_to_jstring(env, ws);
}

JNIEXPORT jfloat JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFileProgress(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)env;
    (void)thiz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (!f) {
        return -1.0f;
    }
    return (jfloat)tinyasr_file_progress(f);
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeFileFree(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)env;
    (void)thiz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (f) {
        tinyasr_file_free(f);
    }
}

JNIEXPORT jlong JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeDspCreate(
    JNIEnv *env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
    return (jlong)(intptr_t)voxglass_dsp_create();
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeDspReset(
    JNIEnv *env,
    jobject thiz,
    jlong dsp_handle
) {
    (void)env;
    (void)thiz;
    VoxGlassDspState *st = (VoxGlassDspState *)(intptr_t)dsp_handle;
    if (st) {
        voxglass_dsp_reset(st);
    }
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeDspProcessMono(
    JNIEnv *env,
    jobject thiz,
    jlong dsp_handle,
    jfloatArray pcm_j,
    jint offset,
    jint length,
    jboolean cinema_mode
) {
    (void)thiz;
    VoxGlassDspState *st = (VoxGlassDspState *)(intptr_t)dsp_handle;
    if (!st || !pcm_j) {
        return;
    }
    size_t n = 0;
    float *buf = copy_pcm_slice(env, pcm_j, offset, length, &n);
    if (!buf || n == 0) {
        free(buf);
        return;
    }
    voxglass_dsp_process_mono(st, buf, n, cinema_mode ? 1 : 0);
    (*env)->SetFloatArrayRegion(env, pcm_j, offset, (jsize)n, buf);
    free(buf);
}

JNIEXPORT jfloatArray JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeDspStereoToMonoCinema(
    JNIEnv *env,
    jobject thiz,
    jlong dsp_handle,
    jfloatArray stereo_j,
    jint frames,
    jint sample_rate
) {
    (void)thiz;
    if (!stereo_j || frames <= 0) {
        return (*env)->NewFloatArray(env, 0);
    }
    jsize total = (*env)->GetArrayLength(env, stereo_j);
    if (frames > total / 2) {
        return (*env)->NewFloatArray(env, 0);
    }
    size_t stereo_len = 0;
    float *stereo = copy_pcm_slice(env, stereo_j, 0, frames * 2, &stereo_len);
    if (!stereo || stereo_len < (size_t)frames * 2u) {
        free(stereo);
        return (*env)->NewFloatArray(env, 0);
    }
    float *mono = (float *)malloc((size_t)frames * sizeof(float));
    if (!mono) {
        free(stereo);
        return (*env)->NewFloatArray(env, 0);
    }
    VoxGlassDspState *st = (VoxGlassDspState *)(intptr_t)dsp_handle;
    if (st) {
        voxglass_dsp_stereo_cinema_to_mono(st, stereo, mono, (size_t)frames, (int)sample_rate);
    } else {
        for (jint i = 0; i < frames; i++) {
            float v = 0.5f * (stereo[2 * i] + stereo[2 * i + 1]);
            if (!isfinite(v)) v = 0.0f;
            if (v > 1.0f) v = 1.0f;
            else if (v < -1.0f) v = -1.0f;
            mono[i] = v;
        }
    }
    free(stereo);

    jfloatArray out = (*env)->NewFloatArray(env, frames);
    if (out) {
        (*env)->SetFloatArrayRegion(env, out, 0, frames, mono);
    }
    free(mono);
    return out;
}

JNIEXPORT void JNICALL
Java_com_voxglass_app_engine_NativeBridge_nativeDspFree(
    JNIEnv *env,
    jobject thiz,
    jlong dsp_handle
) {
    (void)env;
    (void)thiz;
    VoxGlassDspState *st = (VoxGlassDspState *)(intptr_t)dsp_handle;
    if (st) {
        voxglass_dsp_free(st);
    }
}


/* JNI surface for com.highmolee.venomsymbiote.NativeBridge. */
#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <cstring>

#include "venom_bridge.h"

#define JLOG(...) __android_log_print(ANDROID_LOG_INFO, "venom-jni", __VA_ARGS__)
#define JERR(...) __android_log_print(ANDROID_LOG_ERROR, "venom-jni", __VA_ARGS__)

static JavaVM *g_vm = nullptr;
static jclass g_bridge_class = nullptr;
static jmethodID g_on_llm_request = nullptr;

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *)
{
    g_vm = vm;
    return JNI_VERSION_1_6;
}

/* Called by LLMClient inside venom_tick (render thread, already attached). */
static int android_llm_transport(const char *payload)
{
    if (!g_vm || !g_bridge_class || !g_on_llm_request || !payload) return 0;
    JNIEnv *env = nullptr;
    if (g_vm->GetEnv((void **)&env, JNI_VERSION_1_6) != JNI_OK || !env) return 0;
    jstring jp = env->NewStringUTF(payload);
    if (!jp) return 0;
    const jboolean ok = env->CallStaticBooleanMethod(g_bridge_class, g_on_llm_request, jp);
    env->DeleteLocalRef(jp);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return 0;
    }
    return ok ? 1 : 0;
}

static jstring utf(JNIEnv *env, const char *s)
{
    return env->NewStringUTF(s ? s : "");
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeInit(JNIEnv *env, jobject, jstring filesDir,
                                                           jint width, jint height)
{
    if (!g_bridge_class) {
        jclass cls = env->FindClass("com/highmolee/venomsymbiote/NativeBridge");
        if (cls) g_bridge_class = (jclass)env->NewGlobalRef(cls);
        if (g_bridge_class) {
            g_on_llm_request = env->GetStaticMethodID(g_bridge_class, "onLlmRequest",
                                                       "(Ljava/lang/String;)Z");
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    const char *dir = env->GetStringUTFChars(filesDir, nullptr);
    if (dir) {
        venom_set_files_dir(dir);
        env->ReleaseStringUTFChars(filesDir, dir);
    }
    venom_set_viewport((int)width, (int)height);
    venom_init();
    venom_set_llm_transport(g_on_llm_request ? android_llm_transport : nullptr);
    JLOG("nativeInit done");
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeSetViewport(JNIEnv *, jobject, jint width, jint height)
{
    venom_set_viewport((int)width, (int)height);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeFrameWidth(JNIEnv *, jobject)
{
    return venom_frame_width();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeFrameHeight(JNIEnv *, jobject)
{
    return venom_frame_height();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeLogicalWidth(JNIEnv *, jobject)
{
    return venom_logical_width();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeLogicalHeight(JNIEnv *, jobject)
{
    return venom_logical_height();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeArgbStep(JNIEnv *, jobject)
{
    return venom_export_step();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeTick(JNIEnv *, jobject,
                                                          jfloat dt, jfloat ax, jfloat ay, jfloat az)
{
    return venom_tick(dt, ax, ay, az);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeBlitFrame(JNIEnv *env, jobject, jobject bitmap)
{
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGB_565) {
        JERR("bitmap is not RGB_565 (format=%d)", (int)info.format);
        return JNI_FALSE;
    }
    if ((int)info.width != venom_frame_width() || (int)info.height != venom_frame_height()) {
        JERR("bitmap size mismatch: %ux%u vs %dx%d", info.width, info.height,
             venom_frame_width(), venom_frame_height());
        return JNI_FALSE;
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    const uint16_t *src = venom_frame_buffer();
    if (src && pixels) {
        const size_t row_bytes = (size_t)info.width * 2;
        for (uint32_t y = 0; y < info.height; ++y) {
            memcpy((uint8_t *)pixels + (size_t)y * info.stride, src + (size_t)y * info.width,
                   row_bytes);
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return (src && pixels) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeBlitFrameArgb(JNIEnv *env, jobject, jobject bitmap)
{
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        JERR("bitmap is not ARGB_8888 (format=%d)", (int)info.format);
        return JNI_FALSE;
    }
    const int fw = venom_frame_width();
    const int fh = venom_frame_height();
    const bool half = ((int)info.width == fw / 2 && (int)info.height == fh / 2);
    const bool third = ((int)info.width == fw / 3 && (int)info.height == fh / 3);
    if (!half && !third && ((int)info.width != fw || (int)info.height != fh)) {
        JERR("argb bitmap size mismatch: %ux%u vs %dx%d", info.width, info.height,
             fw, fh);
        return JNI_FALSE;
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    const int ok = pixels ? (third ? venom_export_argb_third((uint32_t *)pixels, (int)(info.stride / 4))
                                  : (half ? venom_export_argb_half((uint32_t *)pixels, (int)(info.stride / 4))
                                          : venom_export_argb((uint32_t *)pixels, (int)(info.stride / 4)))) : 0;
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeTouchBBox(JNIEnv *env, jobject, jintArray out)
{
    if (!out || env->GetArrayLength(out) < 4) return JNI_FALSE;
    int l = 0, t = 0, r = 0, b = 0;
    const int ok = venom_touch_bbox(&l, &t, &r, &b);
    const jint v[4] = {l, t, r, b};
    env->SetIntArrayRegion(out, 0, 4, v);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeHitTest(JNIEnv *, jobject, jint x, jint y)
{
    return venom_hit_test((int)x, (int)y) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeTapAt(JNIEnv *, jobject, jfloat x, jfloat y,
                                                           jint count)
{
    venom_tap_at(x, y, count);
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeToggleHudRepair(JNIEnv *, jobject)
{
    venom_toggle_hud_and_repair();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeHudMode(JNIEnv *, jobject)
{
    return venom_hud_mode();
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeNextTheme(JNIEnv *, jobject)
{
    venom_next_theme();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeTheme(JNIEnv *, jobject)
{
    return venom_theme();
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeTriggerImpactTest(JNIEnv *, jobject)
{
    venom_trigger_impact_test();
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeSetTheme(JNIEnv *, jobject, jint theme)
{
    venom_set_theme(theme);
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeEmitSymbol(JNIEnv *env, jobject, jstring type)
{
    const char *s = env->GetStringUTFChars(type, nullptr);
    if (s) {
        venom_emit_symbol(s);
        env->ReleaseStringUTFChars(type, s);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeFeedEcho(JNIEnv *env, jobject, jstring text)
{
    const char *s = env->GetStringUTFChars(text, nullptr);
    if (s) {
        venom_feed_echo(s);
        env->ReleaseStringUTFChars(text, s);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeHunt(JNIEnv *, jobject, jint action)
{
    venom_hunt(action);
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeLlmRequestNow(JNIEnv *, jobject)
{
    venom_llm_request_now();
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeStimContact(JNIEnv *, jobject)
{
    venom_stim_contact();
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeDemo(JNIEnv *env, jobject, jstring action)
{
    const char *s = env->GetStringUTFChars(action, nullptr);
    if (s) {
        venom_demo(s);
        env->ReleaseStringUTFChars(action, s);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeSpawnBug(JNIEnv *, jobject)
{
    venom_spawn_bug();
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativePushAudio(JNIEnv *env, jobject,
                                                                jshortArray samples, jint count)
{
    if (!samples || count <= 0) return;
    jsize len = env->GetArrayLength(samples);
    if (len < count) count = len;
    if (count > 128) count = 128;
    if (count < 128) return;
    jshort buf[128];
    env->GetShortArrayRegion(samples, 0, count, buf);
    venom_push_audio(reinterpret_cast<const int16_t *>(buf), count);
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeSetLlmReply(JNIEnv *env, jobject, jstring json)
{
    if (!json) {
        venom_llm_apply_reply(nullptr);
        return;
    }
    const char *s = env->GetStringUTFChars(json, nullptr);
    if (s) {
        venom_llm_apply_reply(s);
        env->ReleaseStringUTFChars(json, s);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeShutdown(JNIEnv *, jobject)
{
    venom_shutdown();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeStateName(JNIEnv *env, jobject)
{
    return utf(env, venom_state_name());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeLlmNotes(JNIEnv *env, jobject)
{
    return utf(env, venom_llm_notes());
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeEnergy(JNIEnv *, jobject)
{
    return venom_energy();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeSleeping(JNIEnv *, jobject)
{
    return venom_sleeping();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeStudentEmotion(JNIEnv *, jobject)
{
    return venom_student_emotion();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeStudentDesire(JNIEnv *, jobject)
{
    return venom_student_desire();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeStudentBehavior(JNIEnv *, jobject)
{
    return venom_student_behavior();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeFpsMilli(JNIEnv *, jobject)
{
    return venom_fps_milli();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_highmolee_venomsymbiote_NativeBridge_nativeAudioMilli(JNIEnv *, jobject)
{
    return venom_audio_level_milli();
}

/*
 * RTL-SDR USB-OTG JNI 桥。
 *
 * 通过 libusb_wrap_sys_device 复用 Android UsbDeviceConnection 的 fd，
 * 上层只需负责 USB 权限申请、打开设备并保持连接存活。
 */
#include <jni.h>
#include <android/log.h>
#include <stdint.h>
#include <stdlib.h>

#include "rtl-sdr.h"

#define TAG "RtlSdrJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

typedef struct {
    JavaVM *vm;
    jobject callback;
    jmethodID on_data;
    volatile int stopped;
} read_context_t;

static void read_callback(unsigned char *buf, uint32_t len, void *opaque)
{
    read_context_t *ctx = (read_context_t *) opaque;
    JNIEnv *env = NULL;
    int attached = 0;

    if (ctx == NULL || ctx->stopped) {
        return;
    }
    if ((*ctx->vm)->GetEnv(ctx->vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) {
        if ((*ctx->vm)->AttachCurrentThread(ctx->vm, &env, NULL) != JNI_OK) {
            return;
        }
        attached = 1;
    }

    jbyteArray array = (*env)->NewByteArray(env, (jsize) len);
    if (array != NULL) {
        (*env)->SetByteArrayRegion(env, array, 0, (jsize) len, (const jbyte *) buf);
        (*env)->CallVoidMethod(env, ctx->callback, ctx->on_data, array);
        (*env)->DeleteLocalRef(env, array);
    }
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
    if (attached) {
        (*ctx->vm)->DetachCurrentThread(ctx->vm);
    }
}

static rtlsdr_dev_t *as_dev(jlong handle)
{
    return (rtlsdr_dev_t *) (intptr_t) handle;
}

JNIEXPORT jlong JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeOpen(JNIEnv *env, jobject thiz, jint fd)
{
    rtlsdr_dev_t *dev = NULL;
    int r = rtlsdr_open(&dev, (int) fd);
    (void) env;
    (void) thiz;
    if (r < 0) {
        LOGE("rtlsdr_open failed: %d", r);
        return (jlong) r;
    }
    LOGI("rtlsdr_open ok, tuner=%d", (int) rtlsdr_get_tuner_type(dev));
    return (jlong) (intptr_t) dev;
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeClose(JNIEnv *env, jobject thiz, jlong handle)
{
    rtlsdr_dev_t *dev = as_dev(handle);
    (void) env;
    (void) thiz;
    if (dev == NULL) {
        return -1;
    }
    return (jint) rtlsdr_close(dev);
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeSetSampleRate(JNIEnv *env, jobject thiz,
                                                            jlong handle, jint rate)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return -1;
    return (jint) rtlsdr_set_sample_rate(as_dev(handle), (uint32_t) rate);
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeSetCenterFreq(JNIEnv *env, jobject thiz,
                                                            jlong handle, jlong hz)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return -1;
    return (jint) rtlsdr_set_center_freq(as_dev(handle), (uint32_t) hz);
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeSetGainMode(JNIEnv *env, jobject thiz,
                                                          jlong handle, jint manual)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return -1;
    return (jint) rtlsdr_set_tuner_gain_mode(as_dev(handle), (int) manual);
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeSetGain(JNIEnv *env, jobject thiz,
                                                      jlong handle, jint tenth_db)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return -1;
    return (jint) rtlsdr_set_tuner_gain(as_dev(handle), (int) tenth_db);
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeSetFreqCorrection(JNIEnv *env, jobject thiz,
                                                                jlong handle, jint ppm)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return -1;
    return (jint) rtlsdr_set_freq_correction(as_dev(handle), (int) ppm);
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeResetBuffer(JNIEnv *env, jobject thiz,
                                                          jlong handle)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return -1;
    return (jint) rtlsdr_reset_buffer(as_dev(handle));
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeGetTunerType(JNIEnv *env, jobject thiz,
                                                           jlong handle)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return 0;
    return (jint) rtlsdr_get_tuner_type(as_dev(handle));
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeGetActualSampleRate(JNIEnv *env, jobject thiz,
                                                                  jlong handle)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return 0;
    return (jint) rtlsdr_get_sample_rate(as_dev(handle));
}

JNIEXPORT jlong JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeGetActualCenterFreq(JNIEnv *env, jobject thiz,
                                                                  jlong handle)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return 0;
    return (jlong) rtlsdr_get_center_freq(as_dev(handle));
}

/*
 * 阻塞式异步读取：本函数在 Kotlin 工作线程中调用，数据通过回调送到 Java 层。
 * 停止时由另一线程调用 nativeCancel（rtlsdr_cancel_async）使其返回。
 */
JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeReadAsync(JNIEnv *env, jobject thiz,
                                                        jlong handle, jobject callback)
{
    rtlsdr_dev_t *dev = as_dev(handle);
    read_context_t ctx;
    jclass cls;
    int r;

    (void) thiz;
    if (dev == NULL || callback == NULL) {
        return -1;
    }

    ctx.vm = NULL;
    ctx.callback = NULL;
    ctx.on_data = NULL;
    ctx.stopped = 0;

    if ((*env)->GetJavaVM(env, &ctx.vm) != JNI_OK || ctx.vm == NULL) {
        return -2;
    }
    ctx.callback = (*env)->NewGlobalRef(env, callback);
    cls = (*env)->GetObjectClass(env, callback);
    ctx.on_data = (*env)->GetMethodID(env, cls, "onData", "([B)V");
    (*env)->DeleteLocalRef(env, cls);
    if (ctx.callback == NULL || ctx.on_data == NULL) {
        if (ctx.callback != NULL) {
            (*env)->DeleteGlobalRef(env, ctx.callback);
        }
        return -3;
    }

    r = rtlsdr_read_async(dev, read_callback, &ctx, 0, 0);

    ctx.stopped = 1;
    (*env)->DeleteGlobalRef(env, ctx.callback);
    return (jint) r;
}

JNIEXPORT jint JNICALL
Java_com_wc_cwtrainer_core_RtlSdrNative_nativeCancel(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) env;
    (void) thiz;
    if (as_dev(handle) == NULL) return -1;
    return (jint) rtlsdr_cancel_async(as_dev(handle));
}

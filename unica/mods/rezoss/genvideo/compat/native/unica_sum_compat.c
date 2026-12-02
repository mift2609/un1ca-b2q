// SPDX-License-Identifier: GPL-3.0-or-later
// App-local OpenCLPlugin -> stock SIMGP JNI adapter. No system library hooks.
#include <jni.h>
#include <android/log.h>
#define PREFIX Java_com_samsung_vcore_sum_core_plugin_OpenCLPlugin_
#define JOIN_(a,b) a##b
#define JOIN(a,b) JOIN_(a,b)
#define FN(x) JNIEXPORT JNICALL JOIN(PREFIX,x)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "UN1CA_SUM_COMPAT", __VA_ARGS__)
static const char *delegate_sig = "Lcom/samsung/vcore/sum/core/plugin/SimgpPlugin;";
static jclass backend(JNIEnv *env) {
    return (*env)->FindClass(env, "com/samsung/vcore/sum/core/plugin/SimgpPlugin");
}
static jfieldID field(JNIEnv *env, jobject self) {
    jclass cls = (*env)->GetObjectClass(env, self);
    if (!cls) return NULL;
    jfieldID id = (*env)->GetFieldID(env, cls, "unicaCompatDelegate", delegate_sig);
    (*env)->DeleteLocalRef(env, cls);
    return id;
}
static void fail(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass cls = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (cls) { (*env)->ThrowNew(env, cls, message); (*env)->DeleteLocalRef(env, cls); }
}
void FN(nativeInit)(JNIEnv *env, jclass unused) {
    (void)unused;
    jclass cls = backend(env); // Initializes stock backend and its native registration.
    if (!cls) return;
    (*env)->GetMethodID(env, cls, "nativeRun", "(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;Ljava/util/Map;Ljava/util/Map;)I");
    if (!(*env)->ExceptionCheck(env)) LOGI("stock SIMGP backend available; OpenCL calls use compatibility fallback");
    (*env)->DeleteLocalRef(env, cls);
}
void FN(nativeCreateUniImgp)(JNIEnv *env, jobject self, jstring operations, jstring options) {
    jfieldID id = field(env, self);
    if (!id) return;
    jobject previous = (*env)->GetObjectField(env, self, id);
    if (previous) { (*env)->DeleteLocalRef(env, previous); fail(env, "SUM compatibility context already exists"); return; }
    jclass cls = backend(env);
    if (!cls) return;
    jmethodID ctor = (*env)->GetMethodID(env, cls, "<init>", "()V");
    jmethodID create = (*env)->GetMethodID(env, cls, "nativeCreateUniImgp", "(Ljava/lang/String;Ljava/lang/String;)V");
    if (!ctor || !create || (*env)->ExceptionCheck(env)) { (*env)->DeleteLocalRef(env, cls); return; }
    jobject delegate = (*env)->NewObject(env, cls, ctor);
    if (!delegate) { (*env)->DeleteLocalRef(env, cls); return; }
    // Keep a Java-owned reference even on failure so normal release can clean up.
    (*env)->SetObjectField(env, self, id, delegate);
    (*env)->CallNonvirtualVoidMethod(env, delegate, cls, create, operations, options);
    if (!(*env)->ExceptionCheck(env)) LOGI("created stock SIMGP context");
    (*env)->DeleteLocalRef(env, delegate);
    (*env)->DeleteLocalRef(env, cls);
}
jint FN(nativeRun)(JNIEnv *env, jobject self, jstring in_json, jobject input, jstring out_json, jobject output, jobject in_map, jobject out_map) {
    jfieldID id = field(env, self);
    if (!id) return -1;
    jobject delegate = (*env)->GetObjectField(env, self, id);
    if (!delegate) { fail(env, "SUM compatibility context was not created"); return -1; }
    jclass cls = backend(env);
    if (!cls) { (*env)->DeleteLocalRef(env, delegate); return -1; }
    jmethodID run = (*env)->GetMethodID(env, cls, "nativeRun", "(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;Ljava/util/Map;Ljava/util/Map;)I");
    jint status = -1;
    if (run && !(*env)->ExceptionCheck(env)) {
        status = (*env)->CallNonvirtualIntMethod(env, delegate, cls, run, in_json, input, out_json, output, in_map, out_map);
        if (!(*env)->ExceptionCheck(env)) LOGI("stock SIMGP run status=%d", status);
    }
    (*env)->DeleteLocalRef(env, cls);
    (*env)->DeleteLocalRef(env, delegate);
    return status;
}
void FN(nativeClose)(JNIEnv *env, jobject self) {
    jfieldID id = field(env, self);
    if (!id) return;
    jobject delegate = (*env)->GetObjectField(env, self, id);
    if (!delegate) return;
    jclass cls = backend(env);
    if (!cls) { (*env)->DeleteLocalRef(env, delegate); return; }
    // Use the backend's release lifecycle (atomic release + nativeContext reset).
    jmethodID close = (*env)->GetMethodID(env, cls, "release", "()V");
    if (close && !(*env)->ExceptionCheck(env)) {
        (*env)->CallNonvirtualVoidMethod(env, delegate, cls, close);
        if (!(*env)->ExceptionCheck(env)) (*env)->SetObjectField(env, self, id, NULL);
    }
    (*env)->DeleteLocalRef(env, cls);
    (*env)->DeleteLocalRef(env, delegate);
}

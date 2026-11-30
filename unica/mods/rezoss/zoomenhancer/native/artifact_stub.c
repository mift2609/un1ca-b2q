// SPDX-License-Identifier: GPL-3.0-or-later
// Stub for libArtifactDetector_v1.camera.samsung.so used by PhotoRemasterService 9.5
// on dm3q. The S23U has no artifact-detector model, and the stock library aborts in
// cv::resize when no model is loaded. Every call reports "not available", so PRS's
// Java wrapper takes its null-result path instead of crashing.
#include <jni.h>
#include <android/log.h>

#define TAG "ArtifactDetectorStub"

JNIEXPORT jboolean JNICALL
Java_vizinsight_atl_artifactdetector_ArtifactDetector_initializeJNI(JNIEnv *env, jobject thiz, jint id, jstring path) {
    __android_log_print(ANDROID_LOG_INFO, TAG, "initializeJNI: stub, no artifact model on this device");
    return JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_vizinsight_atl_artifactdetector_ArtifactDetector_executeWithBtyeArrayJNI(JNIEnv *env, jobject thiz,
        jbyteArray data, jint w, jint h, jint a, jint b, jint c) {
    return JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_vizinsight_atl_artifactdetector_ArtifactDetector_executeWithBitmapJNI(JNIEnv *env, jobject thiz,
        jobject bitmap, jint a, jint b) {
    return JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_vizinsight_atl_artifactdetector_ArtifactDetector_getArtifactInfoJNI(JNIEnv *env, jobject thiz, jint id) {
    return (*env)->NewStringUTF(env, "");
}

JNIEXPORT jboolean JNICALL
Java_vizinsight_atl_artifactdetector_ArtifactDetector_releaseJNI(JNIEnv *env, jobject thiz, jint id) {
    return JNI_TRUE;
}

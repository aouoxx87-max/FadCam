#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#ifndef FADCAST_INTERNAL
#include "platform/probe.h"
JNIEXPORT jint JNICALL
Java_com_fadcam_fadrec_cast_probe_PionProbe_abi(JNIEnv *e, jclass c) {
  return FCProbeABI();
}
JNIEXPORT jlong JNICALL Java_com_fadcam_fadrec_cast_probe_PionProbe_reserve(
    JNIEnv *e, jclass c, jbyteArray config) {
  if (!config || (*e)->GetArrayLength(e, config) != 144)
    return 0;
  unsigned char buf[144];
  (*e)->GetByteArrayRegion(e, config, 0, 144, (jbyte *)buf);
  if ((*e)->ExceptionCheck(e))
    return 0;
  uint64_t h = FCProbeReserve(buf, sizeof(buf));
  memset(buf, 0, sizeof(buf));
  return (jlong)h;
}
JNIEXPORT jint JNICALL Java_com_fadcam_fadrec_cast_probe_PionProbe_op(
    JNIEnv *e, jclass c, jlong h, jint op, jbyteArray input, jbyteArray out) {
  jsize n = input ? (*e)->GetArrayLength(e, input) : 0,
        cap = out ? (*e)->GetArrayLength(e, out) : 0;
  if (n > 65536 || cap > 524288)
    return -1;
  void *b = n ? malloc(n) : NULL, *v = cap ? malloc(cap) : NULL;
  if ((n && !b) || (cap && !v)) {
    free(b);
    free(v);
    return -1;
  }
  if (n)
    (*e)->GetByteArrayRegion(e, input, 0, n, b);
  int r = (*e)->ExceptionCheck(e) ? -1 : FCProbeOp(h, op, b, n, v, cap);
  if (r > 0)
    (*e)->SetByteArrayRegion(e, out, 0, r, v);
  free(v);
  free(b);
  return r;
}
JNIEXPORT void JNICALL Java_com_fadcam_fadrec_cast_probe_PionProbe_close(
    JNIEnv *e, jclass c, jlong h) {
  FCProbeClose((uint64_t)h);
}

#else
#include "platform/screen.h"
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
JNIEXPORT jint JNICALL
Java_com_fadcam_fadrec_cast_screen_ScreenNative_abi(JNIEnv *e, jclass c) {
  return FCScreenABI();
}
JNIEXPORT jlong JNICALL Java_com_fadcam_fadrec_cast_screen_ScreenNative_reserve(
    JNIEnv *e, jclass c, jbyteArray config) {
  if (!config || (*e)->GetArrayLength(e, config) != 144)
    return 0;
  unsigned char buf[144];
  (*e)->GetByteArrayRegion(e, config, 0, 144, (jbyte *)buf);
  if ((*e)->ExceptionCheck(e))
    return 0;
  uint64_t h = FCScreenReserve(buf, sizeof(buf));
  memset(buf, 0, sizeof(buf));
  return (jlong)h;
}
JNIEXPORT jint JNICALL Java_com_fadcam_fadrec_cast_screen_ScreenNative_op(
    JNIEnv *e, jclass c, jlong h, jint op, jbyteArray input, jbyteArray out) {
  jsize n = input ? (*e)->GetArrayLength(e, input) : 0,
        cap = out ? (*e)->GetArrayLength(e, out) : 0;
  if (n > 65536 || cap > 65536)
    return -1;
  void *b = n ? malloc(n) : NULL, *v = cap ? malloc(cap) : NULL;
  if ((n && !b) || (cap && !v)) {
    free(b);
    free(v);
    return -1;
  }
  if (n)
    (*e)->GetByteArrayRegion(e, input, 0, n, b);
  int r = (*e)->ExceptionCheck(e) ? -1 : FCScreenOp(h, op, b, n, v, cap);
  if (r > 0)
    (*e)->SetByteArrayRegion(e, out, 0, r, v);
  free(v);
  free(b);
  return r;
}
JNIEXPORT void JNICALL Java_com_fadcam_fadrec_cast_screen_ScreenNative_close(
    JNIEnv *e, jclass c, jlong h) {
  FCScreenClose((uint64_t)h);
}

JNIEXPORT jint JNICALL Java_com_fadcam_fadrec_cast_screen_ScreenNative_push(
    JNIEnv *e, jclass c, jlong h, jlong pts, jbyteArray au) {
  if (!au)
    return -1;
  jsize n = (*e)->GetArrayLength(e, au);
  if (n < 5 || n > 2097152)
    return -1;
  jbyte *b = (*e)->GetByteArrayElements(e, au, NULL);
  if (!b)
    return -1;
  int r = FCScreenPush(h, pts, b, n);
  (*e)->ReleaseByteArrayElements(e, au, b, JNI_ABORT);
  return r;
}
#endif

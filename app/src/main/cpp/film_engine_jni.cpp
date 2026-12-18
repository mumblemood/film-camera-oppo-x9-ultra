// JNI bridge to the native film engine (see engine.h for codes).
// Progress: calls back NativeFilmEngine.onNativeProgress(float) on the calling
// object (thiz) at real stage completions — worker polls it into WorkManager progress.
#include <jni.h>
#include <android/log.h>

#include <cmath>
#include <new>
#include <string>

#include "engine.h"

#define LOG_TAG "filmcamera_engine"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::string jstr(JNIEnv* env, jstring s) {
  if (!s) return {};
  const char* c = env->GetStringUTFChars(s, nullptr);
  std::string out = c ? c : "";
  if (c) env->ReleaseStringUTFChars(s, c);
  return out;
}
}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_filmcamera_engine_NativeFilmEngine_nativeDevelop(
    JNIEnv* env, jobject thiz,
    jstring dngPath, jstring outputPath,
    jstring profileId, jstring paperProfileId,
    jfloat filmEv, jfloat appliedAeBiasEv, jfloat kDevice,
    jint gamut, jboolean png16, jstring assetsDir, jint rotationDegrees, jfloat sceneEv,
    jfloat halationScale, jfloat grainScale, jfloat bloomScale, jfloat caScale,
    jboolean autoPrintExposure, jfloat printExposureCompensationEv) {
  (void)paperProfileId;  // pack selection is by film profile dir; paper encoded in pack choice
  if (!dngPath || !outputPath || !profileId || !assetsDir) return -2;
  if (png16) {
    LOGE("16-bit PNG not supported yet (JPEG path only)");
    return -3;
  }
  std::string packDir = jstr(env, assetsDir) + "/packs/" + jstr(env, profileId);
  // Progress callback via thiz.onNativeProgress(float) — best effort.
  jmethodID progressMid = nullptr;
  {
    jclass cls = env->GetObjectClass(thiz);
    if (cls) progressMid = env->GetMethodID(cls, "onNativeProgress", "(F)V");
    if (env->ExceptionCheck()) { env->ExceptionClear(); progressMid = nullptr; }
  }
  fc::EngineParams params;
  auto fin = [](float v, float fallback) { return std::isfinite(v) ? v : fallback; };
  params.filmEv = fin(filmEv, 0.f);
  params.appliedAeBiasEv = fin(appliedAeBiasEv, -0.3f);
  params.kDevice = fin(kDevice, 1.f);
  if (params.kDevice <= 0.f) params.kDevice = 1.f;
  params.gamut = gamut;
  params.rotationDegrees = rotationDegrees;
  params.sceneEv = fin(sceneEv, 0.f);
  params.halationScale = fin(halationScale, 1.f);
  params.grainScale = fin(grainScale, 1.f);
  params.bloomScale = fin(bloomScale, 0.f);
  params.caScale = fin(caScale, 0.f);
  params.autoPrintExposure = autoPrintExposure != JNI_FALSE;
  params.printExposureCompensationEv = fin(printExposureCompensationEv, 0.f);
  auto cb = [&](float f) {
    if (progressMid) {
      env->CallVoidMethod(thiz, progressMid, (jfloat)f);
      if (env->ExceptionCheck()) env->ExceptionClear();
    }
  };
  int rc;
  try {
    rc = fc::developFilm(jstr(env, dngPath), jstr(env, outputPath), packDir, params, cb);
  } catch (const std::bad_alloc&) {
    LOGE("developFilm bad_alloc pack=%s", packDir.c_str());
    return -5;
  } catch (...) {
    // Never let a C++ exception cross JNI (it terminates the process).
    LOGE("developFilm unknown exception pack=%s", packDir.c_str());
    return -4;
  }
  if (rc != 0) LOGE("developFilm rc=%d pack=%s", rc, packDir.c_str());
  return rc;
}

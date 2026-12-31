// JNI bridge for the film picker preview LUT (see preview.h). Fork addition.
#include <jni.h>
#include <android/log.h>

#include <string>
#include <vector>

#include "preview.h"

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_filmcamera_engine_FilmPreviewLut_nativeBakePreviewLut(
    JNIEnv* env, jobject /*thiz*/, jstring packDir, jint size, jfloat filmEv, jfloat sceneEv,
    jboolean digitalSim) {
  if (!packDir) return nullptr;
  const char* c = env->GetStringUTFChars(packDir, nullptr);
  std::string dir = c ? c : "";
  if (c) env->ReleaseStringUTFChars(packDir, c);
  std::vector<uint8_t> out;
  int rc = digitalSim ? fc::bakeSimPreviewLut(dir, size, filmEv, out)
                      : fc::bakePreviewLut(dir, size, filmEv, sceneEv, out);
  if (rc != 0) {
    __android_log_print(ANDROID_LOG_WARN, "filmcamera_preview", "bakePreviewLut rc=%d pack=%s", rc, dir.c_str());
    return nullptr;
  }
  jbyteArray arr = env->NewByteArray((jsize)out.size());
  if (!arr) return nullptr;
  env->SetByteArrayRegion(arr, 0, (jsize)out.size(), reinterpret_cast<const jbyte*>(out.data()));
  return arr;
}

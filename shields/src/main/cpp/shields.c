// Placeholder for the adblock-rust JNI bridge. It only proves the native toolchain, packaging and
// 16 KB alignment work end to end; the real filter engine replaces it.
#include <jni.h>

JNIEXPORT jstring JNICALL
Java_io_github_mackdex_browser_shields_NativeShields_nativeVersion(JNIEnv *env, jobject thiz) {
    return (*env)->NewStringUTF(env, "mdxshields-stub-0");
}

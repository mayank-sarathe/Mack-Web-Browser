// JNI glue between Kotlin (NativeShields) and brave/adblock-rust (shields/rust, MPL-2.0).
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

extern void *mdx_engine_new(const char *rules);
extern void *mdx_engine_new_trusted(const char *rules);
extern void mdx_engine_free(void *h);
extern int mdx_check(void *h, const char *url, const char *source, const char *rtype);
extern char *mdx_cosmetic(void *h, const char *url);
extern void mdx_str_free(char *p);
extern unsigned char *mdx_serialize(void *h, size_t *len);
extern void mdx_buf_free(unsigned char *p, size_t len);
extern void *mdx_deserialize(const unsigned char *p, size_t len);
extern int mdx_use_resources(void *h, const char *json);
extern int mdx_check_ex(void *h, const char *url, const char *source, const char *rtype, char **out);
extern char *mdx_scriptlets(void *h, const char *url);
extern char *mdx_class_id(void *h, const char *url, const char *classes, const char *ids);
extern char *mdx_style_rules(void *h, const char *url);

JNIEXPORT jstring JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeVersion(JNIEnv *env, jobject thiz) {
    return (*env)->NewStringUTF(env, "adblock-rust 0.14.0");
}

JNIEXPORT jlong JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeNew(JNIEnv *env, jobject thiz, jstring rules) {
    const char *r = (*env)->GetStringUTFChars(env, rules, NULL);
    void *h = mdx_engine_new(r);
    (*env)->ReleaseStringUTFChars(env, rules, r);
    return (jlong)(intptr_t)h;
}

JNIEXPORT jlong JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeNewTrusted(JNIEnv *env, jobject thiz, jstring rules) {
    const char *r = (*env)->GetStringUTFChars(env, rules, NULL);
    void *h = mdx_engine_new_trusted(r);
    (*env)->ReleaseStringUTFChars(env, rules, r);
    return (jlong)(intptr_t)h;
}

JNIEXPORT void JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeFree(JNIEnv *env, jobject thiz, jlong h) {
    mdx_engine_free((void *)(intptr_t)h);
}

JNIEXPORT jboolean JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeCheck(JNIEnv *env, jobject thiz, jlong h, jstring url, jstring src, jstring type) {
    const char *u = (*env)->GetStringUTFChars(env, url, NULL);
    const char *s = (*env)->GetStringUTFChars(env, src, NULL);
    const char *t = (*env)->GetStringUTFChars(env, type, NULL);
    int r = mdx_check((void *)(intptr_t)h, u, s, t);
    (*env)->ReleaseStringUTFChars(env, url, u);
    (*env)->ReleaseStringUTFChars(env, src, s);
    (*env)->ReleaseStringUTFChars(env, type, t);
    return r ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeCosmetic(JNIEnv *env, jobject thiz, jlong h, jstring url) {
    const char *u = (*env)->GetStringUTFChars(env, url, NULL);
    char *out = mdx_cosmetic((void *)(intptr_t)h, u);
    (*env)->ReleaseStringUTFChars(env, url, u);
    if (!out) return (*env)->NewStringUTF(env, "");
    jstring js = (*env)->NewStringUTF(env, out);
    mdx_str_free(out);
    return js;
}

JNIEXPORT jbyteArray JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeSerialize(JNIEnv *env, jobject thiz, jlong h) {
    size_t len = 0;
    unsigned char *p = mdx_serialize((void *)(intptr_t)h, &len);
    if (!p) return NULL;
    jbyteArray arr = (*env)->NewByteArray(env, (jsize)len);
    if (arr) (*env)->SetByteArrayRegion(env, arr, 0, (jsize)len, (const jbyte *)p);
    mdx_buf_free(p, len);
    return arr;
}

JNIEXPORT jlong JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeDeserialize(JNIEnv *env, jobject thiz, jbyteArray bytes) {
    jsize len = (*env)->GetArrayLength(env, bytes);
    jbyte *p = (*env)->GetByteArrayElements(env, bytes, NULL);
    void *h = mdx_deserialize((const unsigned char *)p, (size_t)len);
    (*env)->ReleaseByteArrayElements(env, bytes, p, JNI_ABORT);
    return (jlong)(intptr_t)h;
}

JNIEXPORT jint JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeUseResources(JNIEnv *env, jobject thiz, jlong h, jstring json) {
    const char *j = (*env)->GetStringUTFChars(env, json, NULL);
    int n = mdx_use_resources((void *)(intptr_t)h, j);
    (*env)->ReleaseStringUTFChars(env, json, j);
    return n;
}

/* null = allow, "!" = block, anything else = a data: URL to answer with. */
JNIEXPORT jstring JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeCheckEx(JNIEnv *env, jobject thiz, jlong h, jstring url, jstring src, jstring type) {
    const char *u = (*env)->GetStringUTFChars(env, url, NULL);
    const char *s = (*env)->GetStringUTFChars(env, src, NULL);
    const char *t = (*env)->GetStringUTFChars(env, type, NULL);
    char *out = NULL;
    int r = mdx_check_ex((void *)(intptr_t)h, u, s, t, &out);
    (*env)->ReleaseStringUTFChars(env, url, u);
    (*env)->ReleaseStringUTFChars(env, src, s);
    (*env)->ReleaseStringUTFChars(env, type, t);
    if (r == 2 && out) { jstring js = (*env)->NewStringUTF(env, out); mdx_str_free(out); return js; }
    return r == 1 ? (*env)->NewStringUTF(env, "!") : NULL;
}

JNIEXPORT jstring JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeScriptlets(JNIEnv *env, jobject thiz, jlong h, jstring url) {
    const char *u = (*env)->GetStringUTFChars(env, url, NULL);
    char *out = mdx_scriptlets((void *)(intptr_t)h, u);
    (*env)->ReleaseStringUTFChars(env, url, u);
    if (!out) return (*env)->NewStringUTF(env, "");
    jstring js = (*env)->NewStringUTF(env, out);
    mdx_str_free(out);
    return js;
}

JNIEXPORT jstring JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeClassId(JNIEnv *env, jobject thiz, jlong h, jstring url, jstring classes, jstring ids) {
    const char *u = (*env)->GetStringUTFChars(env, url, NULL);
    const char *c = (*env)->GetStringUTFChars(env, classes, NULL);
    const char *i = (*env)->GetStringUTFChars(env, ids, NULL);
    char *out = mdx_class_id((void *)(intptr_t)h, u, c, i);
    (*env)->ReleaseStringUTFChars(env, url, u);
    (*env)->ReleaseStringUTFChars(env, classes, c);
    (*env)->ReleaseStringUTFChars(env, ids, i);
    if (!out) return (*env)->NewStringUTF(env, "");
    jstring js = (*env)->NewStringUTF(env, out);
    mdx_str_free(out);
    return js;
}

JNIEXPORT jstring JNICALL
Java_io_github_mackweb_browser_shields_NativeShields_nativeStyleRules(JNIEnv *env, jobject thiz, jlong h, jstring url) {
    const char *u = (*env)->GetStringUTFChars(env, url, NULL);
    char *out = mdx_style_rules((void *)(intptr_t)h, u);
    (*env)->ReleaseStringUTFChars(env, url, u);
    if (!out) return (*env)->NewStringUTF(env, "");
    jstring js = (*env)->NewStringUTF(env, out);
    mdx_str_free(out);
    return js;
}

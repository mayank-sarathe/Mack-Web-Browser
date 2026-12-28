# R8 rules. JNI native methods are kept by the default Android rules.
# zstd-jni (language model downloads): its native code looks classes and fields up by name.
-keep class com.github.luben.zstd.** { *; }

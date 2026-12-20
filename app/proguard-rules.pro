# Keep vendored sherpa-onnx JNI classes, fields, and methods unchanged.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Native CPU affinity looks up this class and method by name.
-keep class io.github.oorgalorg.budgie.CpuAffinity { *; }

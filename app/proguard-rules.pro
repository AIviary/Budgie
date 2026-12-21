# Keep vendored sherpa-onnx JNI classes, fields, and methods unchanged.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Native CPU affinity looks up this class and method by name.
-keep class io.github.oorgalorg.budgie.CpuAffinity { *; }
# The manifest names the backup agent. Keep the class for restore after a reinstall.
-keep class io.github.oorgalorg.budgie.SettingsBackupAgent { *; }

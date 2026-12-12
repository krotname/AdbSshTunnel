# Only remove unused dependencies. Keep app_process entry points, JNI and diagnostics intact.
-dontobfuscate
-dontoptimize
-keep class name.krot.adbsshtunnel.** { *; }
-keep class com.hardbacknutter.sshd.** { *; }

# Preserve OPush's Java/Kotlin classes, IPC contracts, JNI entrypoints, and privileged app_process helper.
# Pure reachability shrinking of libraries only: no obfuscation/optimization.
-dontobfuscate
-dontoptimize
-keep class com.coloros.mcs.** { *; }
-keep class com.oplus.stdid.** { *; }
-keep class com.heytap.mcs.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.heytap.openid.** { *; }
-keep class com.coloros.mcs.EnableAppService { public <init>(); *; }

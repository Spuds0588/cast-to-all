# Cast to All ProGuard rules (release minification is off for MVP; keep rules ready).

# Google Cast SDK
-keep class com.google.android.gms.cast.framework.** { *; }
-keep class dev.casttoall.app.cast.CastOptionsProvider { *; }

# airkast uses reflection-free Kotlin, no special keeps required.

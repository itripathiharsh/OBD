# Room and Compose ship consumer rules; keep model names used for CSV/PDF field reflection-free.
-keep class com.autopilot.obd.telemetry.pid.** { *; }
-keepattributes *Annotation*
-dontwarn org.jetbrains.annotations.**

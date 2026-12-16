# WaveList release (R8) keep rules.
# Binding UniFFI hasil generate + JNA: nama kelas/method diakses lewat
# refleksi/JNI, jadi jangan di-obfuscate. Konservatif dengan sengaja —
# ukuran APK bukan alasan mengorbankan jembatan Rust yang terbukti jalan.
-keep class com.ilwanlabs.wavelist.core.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-dontwarn com.sun.jna.**
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
# Media3/Coil membawa consumer rules sendiri; ini jaga-jaga service sesi.
-keep class com.ilwanlabs.wavelist.PlaybackService { *; }
-keep class com.ilwanlabs.wavelist.WaveListWidgetProvider { *; }

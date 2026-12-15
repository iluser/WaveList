# UniFFI/JNA: cegah R8 membuang binding native (penting saat minify dinyalakan)
-keep class com.sun.jna.** { *; }
-keep class com.ilwanlabs.wavelist.core.** { *; }

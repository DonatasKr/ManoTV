-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**

# libtorrent4j (JNI + SWIG directors)
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
# LibVLC (JNI callbacks)
-keep class org.videolan.libvlc.** { *; }
-keep class org.videolan.medialibrary.** { *; }
-dontwarn org.videolan.**
-dontwarn org.tukaani.xz.**

# Vietos atlaisvinimas (JNI)
-keep class lt.manotv.torrent.Hole { *; }

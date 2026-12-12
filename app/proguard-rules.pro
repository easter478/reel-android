# libVLC calls back into Java from native code
-keep class org.videolan.libvlc.** { *; }
-keep class org.videolan.medialibrary.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.servlet.**
-dontwarn org.slf4j.**
-dontwarn okhttp3.internal.**

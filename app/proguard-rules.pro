# Full R8 minification, optimization, and resource shrinking rules for Vibe Music release builds.
# Keeps stack traces clean with SourceFile/LineNumberTable while enabling full shrinking & obfuscation.

-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,Exceptions,*Annotation*

# ---- Strip verbose/debug Android Log calls in release builds ------------------
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# ---- Enums & persisted preference / bundle names ------------------------------
# Settings, QueueTier, PlaybackSourceType, AudioQuality, ThemeMode, etc. serialize by .name / valueOf().
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep enum com.music.vibe.** { *; }
-keep enum com.my.kizzy.** { *; }

# ---- Script engines and extractors --------------------------------------------
# Rhino compiles and runs YouTube's player JavaScript and binds Java classes into
# it reflectively; NewPipe and InnerTubeX drive it and parse with nanojson/jsoup.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class org.schabi.newpipe.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-keep class com.metrolist.** { *; }
-keep class com.dokar.quickjs.** { *; }

# ---- Native, JNI, Media3 FFmpeg, and crypto -----------------------------------
# ONNX Runtime and QuickJS are called from JNI, which R8 cannot see. SMBJ picks
# its BouncyCastle providers and event bus handlers reflectively.
-keep class ai.onnxruntime.** { *; }
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keep class org.bouncycastle.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
# The vendored FFmpeg extension's JNI calls back into this by name to grow
# its output buffer (native/ffmpeg/ffmpeg_jni.cc, JNI_OnLoad).
-keep,includedescriptorclasses class androidx.media3.decoder.ffmpeg.FfmpegAudioDecoder {
    private java.nio.ByteBuffer growOutputBuffer(androidx.media3.decoder.SimpleDecoderOutputBuffer, int);
}
-keep class com.music.vibe.playback.audio.RustDspBridge { *; }

# ---- Serialization (kotlinx.serialization, Protobuf, Ktor) --------------------
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keep class io.ktor.** { *; }
-keep @kotlinx.serialization.Serializable class com.music.vibe.** { *; }
-keep @kotlinx.serialization.Serializable class com.my.kizzy.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keep,includedescriptorclasses class com.music.vibe.**$$serializer { *; }
-keep,includedescriptorclasses class com.my.kizzy.**$$serializer { *; }

# ---- Media3, Cast, Coil 3, Haze & Auth/Firebase -------------------------------
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.session.** { *; }
-keep class androidx.media3.datasource.** { *; }
-keep class com.google.android.gms.cast.** { *; }
-keep class androidx.mediarouter.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class com.google.firebase.** { *; }
-keep class coil3.util.ServiceLoaderComponentRegistry { *; }
-keep class dev.chrisbanes.haze.** { *; }

# ---- WebView bridges ----------------------------------------------------------
# PoToken minting and the Spotify token page call back into these from JavaScript.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# ---- JVM-only / optional platform APIs ----------------------------------------
# Referenced by desktop-only paths in Rhino (JSR-223, java.beans, dynalink),
# mbassy's EL filters, SMBJ's Kerberos, Ktor's IntelliJ debugger probe, Coil 3 KMP typealias, and OkHttp/Conscrypt.
-dontwarn coil3.PlatformContext
-dontwarn java.beans.**
-dontwarn java.lang.management.**
-dontwarn javax.el.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn org.ietf.jgss.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn sun.misc.Unsafe
-dontwarn kotlinx.coroutines.debug.**

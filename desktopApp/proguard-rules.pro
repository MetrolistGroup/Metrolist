# Desktop entry point.
-keep class com.metrolist.desktop.MainKt {
    public static void main(java.lang.String[]);
    public static void main();
}

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep @androidx.annotation.Keep class * { *; }
-keepclasseswithmembers class * {
    @androidx.annotation.Keep <methods>;
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <init>(...);
}

# Kotlinx Serialization: keep companion and serializer methods on reachable @Serializable classes.
# Official kotlinx-serialization-common.pro rules plus descriptor preservation for reachable serializers.
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    static ** Companion;
    *** serializer(...);
}
-if @kotlinx.serialization.internal.NamedCompanion class *
-keepclassmembers class * {
    static <1> *;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keep,includedescriptorclasses class <1>$$serializer { *; }
-keepclassmembers public class **$$serializer {
    private ** descriptor;
}

# Room 3 database and generated implementations.
-keep class * extends androidx.room3.RoomDatabase { *; }
-keep class * implements androidx.room3.RoomDatabaseConstructor { *; }
-keep class com.metrolist.shared.db.**_Impl { *; }

# Protobuf Lite resolves generated message fields reflectively.
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite$Builder { *; }
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# AtomicFU and coroutines volatile fields.
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keepclassmembers class kotlin.coroutines.SafeContinuation {
    volatile <fields>;
}
-keepclassmembers class io.ktor.** {
    volatile <fields>;
}

# Application and library enums used via values()/valueOf() or EnumMap.
-keepclassmembers enum com.metrolist.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum dev.nyx.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum meow.nyx.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# JNI and reflection-backed libraries.
# Keep JNA core and only referenced Library/Callback/Structure/Union/NativeMapped implementations.
-keep class com.sun.jna.* { *; }
-keep interface com.sun.jna.* { *; }
-keep class com.sun.jna.ptr.** { *; }
-keep class com.sun.jna.win32.StdCallLibrary { *; }
-keep class com.sun.jna.win32.StdCallLibrary$* { *; }
-keep class com.sun.jna.win32.W32APIOptions { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class * extends com.sun.jna.Structure { *; }
-keep class * extends com.sun.jna.Union { *; }
-keep class * implements com.sun.jna.NativeMapped { *; }
-keep class io.github.kdroidfilter.** { *; }
-keep class dev.nucleusframework.** { *; }
-keep interface dev.nucleusframework.** { *; }
-keep interface io.github.kdroidfilter.** { *; }
-keep class uniffi.** { *; }
-keep interface uniffi.** { *; }
-keep class io.sentry.** { *; }
-keep class org.bytedeco.** { *; }
# FileKit opens Linux portal file dialogs through dbus-java, which is reflection-backed.
-keep class org.freedesktop.dbus.** { *; }
-keep class org.sqlite.** { *; }
-keep class org.jetbrains.skiko.** { *; }
-keep interface org.jetbrains.skiko.** { *; }
-keep class androidx.compose.ui.awt.** { *; }

# Coil ServiceLoader registries.
-keep class coil3.util.DecoderServiceLoaderTarget { *; }
-keep class coil3.util.FetcherServiceLoaderTarget { *; }
-keep class coil3.util.ServiceLoaderComponentRegistry { *; }
-keep class * implements coil3.util.DecoderServiceLoaderTarget { *; }
-keep class * implements coil3.util.FetcherServiceLoaderTarget { *; }

# JmDNS uses EnumMap for DNS qualified-name fields.
-keepclassmembers enum javax.jmdns.ServiceInfo$Fields {
    public static **[] values();
}

# ICU4J builds EnumMaps and resolves units by name while loading relative date data.
-keepclassmembers enum com.ibm.icu.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Compose internals used by the custom window hit-test bridge and Tao scene host.
-keep class androidx.compose.ui.node.HitTestResult { *; }
-keep class androidx.compose.ui.node.PointerInputModifierNode { *; }
-keep class androidx.compose.ui.node.TaoLayerTreeAccess { *; }
-keep class androidx.compose.ui.platform.TaoGraphicsResourceCacheAccess { *; }
-keep class androidx.compose.ui.scene.CanvasLayersComposeSceneImpl { *; }
-keep class androidx.compose.ui.scene.CanvasLayersComposeSceneImpl$AttachedComposeSceneLayer { *; }
-keep class androidx.compose.ui.scene.CopiedList { *; }
-keep class androidx.compose.ui.scene.PlatformLayersComposeSceneImpl { *; }
-keep class androidx.compose.ui.scene.TaoComposeSceneContextAccess { *; }

# Nucleus catches LinkageError for these optional partial-redraw hooks on stock Compose.
-dontwarn androidx.compose.ui.node.NucleusLayerDamage
-dontwarn androidx.compose.ui.graphics.layer.NucleusGraphicsLayerHooks

# ServiceLoader providers.
-keep class com.metrolist.desktop.window.DesktopMainDispatcherFactory { *; }
-keep class coil3.network.okhttp.internal.OkHttpNetworkFetcherServiceLoaderTarget { *; }
-keep class io.ktor.client.engine.** implements io.ktor.client.HttpClientEngineContainer { *; }
-keep class io.ktor.serialization.kotlinx.json.KotlinxSerializationJsonExtensionProvider { *; }
-keep class kotlinx.coroutines.internal.MainDispatcherFactory
-keep class kotlinx.coroutines.swing.SwingDispatcherFactory { *; }
-keep class org.freedesktop.dbus.transport.jre.NativeTransportProvider { *; }
-keep class org.slf4j.simple.SimpleServiceProvider { *; }

# Ktor's optional named-module, receive(KClass), and development reload helpers.
# LocalDeviceServer uses direct modules, explicit serializers, and developmentMode=false.
# See docs/kotlin-reflect.md.
-dontwarn kotlin.reflect.full.KCallables
-dontwarn kotlin.reflect.full.KClasses
-dontwarn kotlin.reflect.full.KClassifiers
-dontwarn kotlin.reflect.jvm.ReflectJvmMapping

# JSch (public link tunnel) loads its algorithms by class name, and its JNA, BouncyCastle and logging hooks are optional.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**

# Optional integrations absent from the runtime.
-dontwarn io.github.g00fy2.versioncompare.**
-dontwarn okhttp3.internal.graal.**
-dontwarn okhttp3.internal.platform.**
-dontwarn org.bytedeco.javacpp.**
-dontwarn io.github.kdroidfilter.**
-dontwarn uniffi.**
-dontwarn com.charleskorn.kaml.**
-dontwarn org.jetbrains.compose.devtools.**
-dontwarn org.jetbrains.compose.reload.**

-keepattributes Exceptions,InnerClasses,Signature,EnclosingMethod,*Annotation*

package com.metrolist.desktop.nativeimage

import com.metrolist.desktop.utils.configureDesktopSentry
import com.metrolist.desktop.utils.isDesktopPlatformSupported
import com.metrolist.desktop.window.jna.User32Extend
import com.metrolist.desktop.window.jna.structure.MENUITEMINFO
import com.metrolist.desktop.window.jna.structure.windowsBuildNumber
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinReg
import io.sentry.Attachment
import io.sentry.Hint
import io.sentry.Sentry
import io.sentry.SentryEnvelope
import io.sentry.SentryOptions
import io.sentry.transport.ITransport
import io.sentry.transport.RateLimiter
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import kotlinx.serialization.serializerOrNull
import org.bytedeco.ffmpeg.global.avutil
import org.jetbrains.skia.FontMgr
import java.awt.GraphicsEnvironment
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioSystem
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.KTypeProjection
import kotlin.reflect.typeOf

// Avoid createType(), which would probe unrelated kotlin-reflect members of each model.
private class SerializationProbeType(
    override val classifier: KClass<*>,
    arity: Int,
) : KType {
    override val annotations: List<Annotation> = emptyList()
    override val isMarkedNullable = false
    override val arguments = List(arity) { KTypeProjection.invariant(typeOf<String>()) }
}

private fun serializationSmoke() {
    val manifest =
        checkNotNull(
            Thread.currentThread().contextClassLoader.getResourceAsStream("metrolist-serialization-types.tsv"),
        )
    val types = manifest.bufferedReader().use { it.readLines() }
    check(types.isNotEmpty())
    for (line in types) {
        val (name, arity) = line.split('\t')
        try {
            val type = SerializationProbeType(Class.forName(name).kotlin, arity.toInt())
            checkNotNull(serializerOrNull(type)) { "No serializer for $name" }
            serializer(type).descriptor
        } catch (error: Throwable) {
            throw IllegalStateException("Native serializer lookup failed for $name", error)
        }
    }
    val objectValue = Json.parseToJsonElement("""{"array":[null,true,1,"native-smoke",{}]}""")
    val arrayValue = checkNotNull(objectValue.jsonObject["array"]).jsonArray
    val jsonValues =
        listOf(
            JsonElement::class to objectValue,
            JsonPrimitive::class to JsonNull,
            objectValue::class to objectValue,
            arrayValue::class to arrayValue,
            JsonNull::class to JsonNull,
        )
    for ((classifier, value) in jsonValues) {
        val type = SerializationProbeType(classifier, 0)
        val nullableSerializer = checkNotNull(serializerOrNull(type)) { "No JSON serializer for ${classifier.java.name}" }
        val encoded = Json.encodeToString(serializer(type), value)
        check(Json.decodeFromString(nullableSerializer, encoded) == value) { "JSON round trip failed for ${classifier.java.name}" }
    }
    // Runtime JSON literals have no generated serializer; discovery must finish its negative lookups.
    val literalType = SerializationProbeType(Json.parseToJsonElement("\"native-smoke\"")::class, 0)
    check(serializerOrNull(literalType) == null)
    check(runCatching { serializer(literalType) }.exceptionOrNull() is SerializationException)
    println("[NativeBackendSmoke] serializers passed: ${types.size} types")
}

// Release crash reports must initialize, find the uploaded source bundle and serialize events inside the image.
private fun sentrySmoke() {
    var configured: SentryOptions? = null
    val envelopes = mutableListOf<ByteArray>()
    Sentry.init { options ->
        // The transport below never connects, and builds without SENTRY_DSN must pass too.
        configureDesktopSentry(
            options,
            dsn = "https://smoke@sentry.invalid/1",
            release = "native-smoke",
            environment = "native-smoke",
        )
        options.setTransportFactory { transportOptions, _ ->
            val rateLimiter = RateLimiter(transportOptions)
            object : ITransport {
                override fun send(
                    envelope: SentryEnvelope,
                    hint: Hint,
                ) {
                    envelopes += ByteArrayOutputStream().also { transportOptions.serializer.serialize(envelope, it) }.toByteArray()
                }

                override fun flush(timeoutMillis: Long) = Unit

                override fun getRateLimiter() = rateLimiter

                override fun close(isRestarting: Boolean) = Unit

                override fun close() = Unit
            }
        }
        configured = options
    }
    try {
        check(Sentry.isEnabled()) { "Sentry did not initialize" }
        check(checkNotNull(configured).bundleIds.isNotEmpty()) { "Sentry found no sentry-debug-meta.properties bundle ID" }
        // Mirrors SentryManager: a session and an event with an attachment, as previous-exit reports send.
        Sentry.startSession()
        Sentry.captureException(IllegalStateException("native smoke event")) { scope ->
            scope.addAttachment(Attachment("previous exit summary".encodeToByteArray(), "native-smoke.txt", "text/plain"))
        }
        Sentry.endSession()
        Sentry.flush(5_000)
        val serialized = envelopes.joinToString("\n") { it.decodeToString() }
        check("\"type\":\"event\"" in serialized && "native smoke event" in serialized) { "Sentry serialized no event" }
        check("previous exit summary" in serialized) { "Sentry serialized no attachment" }
    } finally {
        Sentry.close()
    }
    println("[NativeBackendSmoke] Sentry passed")
}

internal fun nativeBackendSmoke() {
    // The packaged executable must pass the same platform gate as the app, including the Windows build check.
    check(isDesktopPlatformSupported()) { "Desktop platform check rejected this system, Windows build $windowsBuildNumber" }
    serializationSmoke()
    val resources = "composeResources/com.metrolist.shared.generated.resources/files"
    for (file in listOf(
        "mix/beats.mbm",
        "mix/vocals.mbm",
        "licenses/beatweave/NOTICE.md",
        "licenses/beatweave/LICENSE",
        "licenses/beatweave/licenses/beat-this-MIT.txt",
    )) {
        checkNotNull(Thread.currentThread().contextClassLoader.getResource("$resources/$file")) { "Missing Mix resource: $file" }
    }
    check(GraphicsEnvironment.getLocalGraphicsEnvironment().allFonts.isNotEmpty())
    check(FontMgr.default.familiesCount > 0)
    AudioSystem.getMixerInfo()
    check(avutil.av_version_info().string.isNotBlank())
    if (System.getProperty("os.name").startsWith("Windows")) {
        checkNotNull(User32Extend.instance).GetSystemMetrics(0)
        check(MENUITEMINFO().size() > 0)
        val result = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_MULTITHREADED)
        COMUtils.checkRC(result)
        Ole32.INSTANCE.CoUninitialize()
        // The update manager handoff reads its installation through these registry calls.
        val international = "Control Panel\\International"
        check(Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, international))
        check(Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, international, "LocaleName").isNotBlank())
    }
    sentrySmoke()
    println("[NativeBackendSmoke] passed")
}

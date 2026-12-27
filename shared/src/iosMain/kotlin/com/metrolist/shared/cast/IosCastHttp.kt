@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.cast

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.headers
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.NSXMLParser
import platform.Foundation.NSXMLParserDelegateProtocol
import platform.Foundation.NSXMLParserResolveExternalEntitiesNever
import platform.darwin.NSObject

private const val MAX_UPNP_RESPONSE_BYTES = 1024 * 1024

// Each slot reserves a 1 MiB body, a 1 MiB final copy and 8 KiB of read scratch through consumption.
private val iosCastDiscoveryResponseSlots = Semaphore(3)
private val iosCastControlResponseSlots = Semaphore(1)

internal val iosCastHttp =
    HttpClient(Darwin) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 8_000
            socketTimeoutMillis = 30_000
        }
        engine { configureRequest { setAllowsCellularAccess(false) } }
    }

internal fun validatedIosCastUrl(value: String): Url =
    Url(value).also {
        require(it.protocol.name == "http" && isIosCastAddress(it.host) && it.user == null && it.password == null && it.port in 1..65535)
    }

internal data class IosCastHttpResponse(
    val status: Int,
    val body: ByteArray,
)

internal suspend fun <T> iosCastHttpRequestCancellable(
    url: String,
    method: String,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray = ByteArray(0),
    sessionControl: Boolean = false,
    consume: (IosCastHttpResponse) -> T,
): T =
    (if (sessionControl) iosCastControlResponseSlots else iosCastDiscoveryResponseSlots).withPermit {
        val endpoint = validatedIosCastUrl(url)
        iosCastHttp
            .prepareRequest(endpoint) {
                this.method = HttpMethod.parse(method)
                headers { headers.forEach { (key, value) -> append(key, value) } }
                if (body.isNotEmpty()) setBody(body)
            }.execute { response ->
                val input = response.bodyAsChannel()
                val bytes = ByteArray(MAX_UPNP_RESPONSE_BYTES)
                val buffer = ByteArray(8192)
                var size = 0
                while (true) {
                    val count = input.readAvailable(buffer)
                    if (count < 0) break
                    require(count <= bytes.size - size) { "UPnP response exceeds limit" }
                    buffer.copyInto(bytes, size, 0, count)
                    size += count
                }
                // Consumers must finish decoding here and must not retain or return the response bytes.
                consume(IosCastHttpResponse(response.status.value, bytes.copyOf(size)))
            }
    }

internal class IosCastXml(
    val name: String,
    val attributes: Map<String, String> = emptyMap(),
) {
    val children = mutableListOf<IosCastXml>()
    val content = StringBuilder()

    fun elements(name: String): List<IosCastXml> =
        buildList {
            children.forEach { child ->
                if (child.name == name) add(child)
                addAll(child.elements(name))
            }
        }

    fun text(name: String): String? = elements(name).firstOrNull()?.content?.toString()
}

internal fun parseIosCastXml(body: ByteArray): IosCastXml {
    require(body.size <= 1024 * 1024)
    val text = body.decodeToString()
    require(!text.contains('\u0000') && !text.contains("<!DOCTYPE", true) && !text.contains("<!ENTITY", true))
    val delegate =
        object : NSObject(), NSXMLParserDelegateProtocol {
            val root = IosCastXml("")
            val stack = mutableListOf(root)
            var count = 0

            override fun parser(
                parser: NSXMLParser,
                didStartElement: String,
                namespaceURI: String?,
                qualifiedName: String?,
                attributes: Map<Any?, *>,
            ) {
                if (++count > 10_000 || stack.size > 32) {
                    parser.abortParsing()
                    return
                }
                val node =
                    IosCastXml(
                        didStartElement.substringAfter(':'),
                        attributes.entries.associate {
                            it.key.toString() to
                                it.value.toString()
                        },
                    )
                stack.last().children.add(node)
                stack.add(node)
            }

            override fun parser(
                parser: NSXMLParser,
                didEndElement: String,
                namespaceURI: String?,
                qualifiedName: String?,
            ) {
                if (stack.size >
                    1
                ) {
                    stack.removeAt(stack.lastIndex)
                }
            }

            override fun parser(
                parser: NSXMLParser,
                foundCharacters: String,
            ) {
                stack.last().content.append(foundCharacters)
            }

            override fun parser(
                parser: NSXMLParser,
                foundCDATA: NSData,
            ) {
                stack.last().content.append(foundCDATA.castBytes().decodeToString())
            }
        }
    val parser = NSXMLParser(data = body.castData())
    parser.delegate = delegate
    parser.externalEntityResolvingPolicy = NSXMLParserResolveExternalEntitiesNever
    check(parser.parse() && delegate.stack.size == 1) { "Invalid UPnP XML" }
    return delegate.root
}

internal data class IosDlnaDescriptor(
    val location: String,
    val id: String,
    val name: String,
    val avTransportType: String,
    val avTransportUrl: String,
    val renderingControlType: String?,
    val renderingControlUrl: String?,
    val groupRenderingControlType: String?,
    val groupRenderingControlUrl: String?,
    val isSonos: Boolean,
    val isSamsung: Boolean,
)

internal suspend fun fetchDlnaDescriptor(location: String): IosDlnaDescriptor {
    val endpoint = validatedIosCastUrl(location)
    val document =
        iosCastHttpRequestCancellable(endpoint.toString(), "GET") { response ->
            check(response.status in 200..299) { "DLNA descriptor fetch failed" }
            parseIosCastXml(response.body)
        }
    val device = document.elements("device").firstOrNull() ?: error("Missing DLNA device")
    val manufacturer = device.text("manufacturer")
    val sonos = manufacturer?.contains("Sonos", true) == true
    val name =
        device.text("roomName")?.trim()?.takeIf { sonos && it.isNotEmpty() }
            ?: device.text("friendlyName")?.trim()?.takeIf(String::isNotEmpty)
            ?: error("Missing DLNA name")
    val services = document.elements("service")
    val transport =
        services.firstOrNull { it.text("serviceType")?.contains(":AVTransport:") == true } ?: error("Missing AVTransport service")
    val rendering = services.firstOrNull { it.text("serviceType")?.contains(":RenderingControl:") == true }
    val groupRendering =
        services.firstOrNull { sonos && it.text("serviceType")?.contains(":$SONOS_GROUP_RENDERING_CONTROL:") == true }
    val baseUrl =
        document
            .text("URLBase")
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { runCatching { validatedIosCastUrl(it) }.getOrNull() }
            ?.takeIf { it.host == endpoint.host } ?: endpoint
    val base = checkNotNull(NSURL.URLWithString(baseUrl.toString()))

    fun control(value: String): String {
        val resolved = checkNotNull(NSURL.URLWithString(value.trim(), relativeToURL = base)?.absoluteURL?.absoluteString)
        val url = validatedIosCastUrl(resolved)
        require(url.host == endpoint.host)
        return url.toString()
    }
    return IosDlnaDescriptor(
        location = endpoint.toString(),
        id = device.text("UDN")?.trim()?.takeIf(String::isNotEmpty) ?: endpoint.toString(),
        name = name,
        avTransportType = requireNotNull(transport.text("serviceType")),
        avTransportUrl = control(requireNotNull(transport.text("controlURL"))),
        renderingControlType = rendering?.text("serviceType"),
        renderingControlUrl = rendering?.text("controlURL")?.let(::control),
        groupRenderingControlType = groupRendering?.text("serviceType"),
        groupRenderingControlUrl = groupRendering?.text("controlURL")?.let(::control),
        isSonos = sonos,
        isSamsung = manufacturer?.contains("Samsung", true) == true,
    )
}

/** Lists the groups of the household that the speaker at [location] belongs to. */
internal suspend fun requestSonosGroups(
    location: String,
    sessionControl: Boolean = false,
): List<SonosGroup> {
    val speaker = validatedIosCastUrl(location)
    val topology =
        iosCastHttpRequestCancellable(
            url = "http://${speaker.host}:${speaker.port}$SONOS_TOPOLOGY_CONTROL_PATH",
            method = "POST",
            headers =
                mapOf(
                    "Content-Type" to "text/xml; charset=utf-8",
                    "SOAPACTION" to "\"$SONOS_TOPOLOGY_SERVICE#GetZoneGroupState\"",
                ),
            body = SONOS_TOPOLOGY_REQUEST.encodeToByteArray(),
            sessionControl = sessionControl,
        ) { response ->
            if (response.status == 403) throw SonosUpnpDisabledException()
            check(response.status in 200..299) { "Sonos topology request failed with HTTP ${response.status}" }
            val state = checkNotNull(parseIosCastXml(response.body).text("ZoneGroupState")) { "Missing ZoneGroupState" }
            parseIosCastXml(state.encodeToByteArray())
        }
    return topology.elements("ZoneGroup").mapNotNull { group ->
        sonosGroup(
            group.attributes["Coordinator"],
            (group.elements("ZoneGroupMember") + group.elements("Satellite")).map { member -> member.attributes::get },
        )
    }
}

/** Returns null when the topology gives no usable address for the coordinator. */
internal fun SonosGroup.toCastDevice(): CastDevice? {
    val url = runCatching { validatedIosCastUrl(coordinator.location) }.getOrNull() ?: return null
    return CastDevice("dlna:${coordinator.id}", name, CastProtocol.SONOS, url.host, url.port, coordinator.location)
}

internal fun iosUpnpErrorSummary(body: ByteArray): String {
    val xml = runCatching { parseIosCastXml(body) }.getOrNull() ?: return ""
    val code = xml.text("errorCode") ?: return ""
    return " (UPnP ${code.take(12)})"
}

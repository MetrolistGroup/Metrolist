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
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.NSXMLParser
import platform.Foundation.NSXMLParserDelegateProtocol
import platform.Foundation.NSXMLParserResolveExternalEntitiesNever
import platform.darwin.NSObject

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

// The UPnP state machine calls this on Dispatchers.IO, just like its JVM socket transport.
internal fun iosCastHttpRequest(
    url: String,
    method: String,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray = ByteArray(0),
): IosCastHttpResponse = runBlocking { iosCastHttpRequestCancellable(url, method, headers, body) }

internal suspend fun iosCastHttpRequestCancellable(
    url: String,
    method: String,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray = ByteArray(0),
): IosCastHttpResponse {
    val endpoint = validatedIosCastUrl(url)
    return iosCastHttp
        .prepareRequest(endpoint) {
            this.method = HttpMethod.parse(method)
            headers { headers.forEach { (key, value) -> append(key, value) } }
            if (body.isNotEmpty()) setBody(body)
        }.execute { response ->
            val input = response.bodyAsChannel()
            val bytes = mutableListOf<Byte>()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.readAvailable(buffer)
                if (count < 0) break
                require(bytes.size + count <= 1024 * 1024) { "UPnP response exceeds limit" }
                for (index in 0 until count) bytes.add(buffer[index])
            }
            IosCastHttpResponse(response.status.value, bytes.toByteArray())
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
    val id: String,
    val name: String,
    val avTransportType: String,
    val avTransportUrl: String,
    val renderingControlType: String?,
    val renderingControlUrl: String?,
    val isSonos: Boolean,
)

internal fun fetchDlnaDescriptor(location: String): IosDlnaDescriptor {
    val endpoint = validatedIosCastUrl(location)
    val response = iosCastHttpRequest(endpoint.toString(), "GET")
    check(response.status in 200..299) { "DLNA descriptor fetch failed" }
    val document = parseIosCastXml(response.body)
    val device = document.elements("device").firstOrNull() ?: error("Missing DLNA device")
    val sonos = device.text("manufacturer")?.contains("Sonos", true) == true
    val name =
        device.text("roomName")?.trim()?.takeIf { sonos && it.isNotEmpty() }
            ?: device.text("friendlyName")?.trim()?.takeIf(String::isNotEmpty)
            ?: error("Missing DLNA name")
    val services = document.elements("service")
    val transport =
        services.firstOrNull { it.text("serviceType")?.contains(":AVTransport:") == true } ?: error("Missing AVTransport service")
    val rendering = services.firstOrNull { it.text("serviceType")?.contains(":RenderingControl:") == true }
    val base = checkNotNull(NSURL.URLWithString(endpoint.toString()))

    fun control(value: String): String {
        val resolved = checkNotNull(NSURL.URLWithString(value.trim(), relativeToURL = base)?.absoluteURL?.absoluteString)
        val url = validatedIosCastUrl(resolved)
        require(url.host == endpoint.host)
        return url.toString()
    }
    return IosDlnaDescriptor(
        device.text("UDN")?.trim()?.takeIf(String::isNotEmpty) ?: endpoint.toString(),
        name,
        requireNotNull(transport.text("serviceType")),
        control(requireNotNull(transport.text("controlURL"))),
        rendering?.text("serviceType"),
        rendering?.text("controlURL")?.let(::control),
        sonos,
    )
}

internal fun iosUpnpErrorSummary(body: ByteArray): String {
    val xml = runCatching { parseIosCastXml(body) }.getOrNull() ?: return ""
    val code = xml.text("errorCode") ?: return ""
    return " (UPnP ${code.take(12)})"
}

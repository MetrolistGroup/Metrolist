package com.metrolist.shared.listentogether

import com.metrolist.shared.listentogether.network.isAllowedListenTogetherServerUrl
import io.ktor.http.URLProtocol
import io.ktor.http.Url

private val roomCodePattern = Regex("^[A-Za-z0-9]{8}$")
private val invitationNamePattern = Regex("^[^\\r\\n]{1,120}$")

data class ListenTogetherInvitation(
    val serverUrl: String? = null,
    val roomCode: String? = null,
    val maintainerName: String? = null,
    val creatorName: String? = null,
) {
    val hasRoom: Boolean
        get() = roomCode != null
}

private fun Url.singleQueryParameter(name: String): String? {
    val values = parameters.getAll(name) ?: return null
    if (values.size != 1) return null
    return values.first()
}

fun normalizeInvitationName(value: String?): String? =
    value
        ?.trim()
        ?.takeIf { invitationNamePattern.matches(it) }

fun createListenTogetherInvitation(
    serverUrl: String,
    roomCode: String? = null,
    maintainerName: String? = null,
    creatorName: String? = null,
): String {
    val normalizedServerUrl = serverUrl.trim()
    require(isAllowedListenTogetherServerUrl(normalizedServerUrl)) { "Invalid Listen Together server URL" }
    if (roomCode != null) require(roomCodePattern.matches(roomCode)) { "Invalid Listen Together room code" }
    if (maintainerName != null) require(normalizeInvitationName(maintainerName) != null) { "Invalid invitation maintainer name" }
    if (creatorName != null) require(normalizeInvitationName(creatorName) != null) { "Invalid invitation creator name" }
    val query = mutableListOf("server=${encodeURLParameter(normalizedServerUrl)}")
    roomCode?.uppercase()?.let {
        query += "code=$it"
    }
    normalizeInvitationName(maintainerName)?.let {
        query += "maintainer=${encodeURLParameter(it)}"
    }
    normalizeInvitationName(creatorName)?.let {
        query += "creator=${encodeURLParameter(it)}"
    }
    return "https://metrolist.cc/listen?${query.joinToString("&")}"
}

fun parseListenTogetherInvitation(value: String): ListenTogetherInvitation? {
    val uri = runCatching { Url(value) }.getOrNull() ?: return null
    val isWrapper =
        (uri.protocol.name == "metrolist" && uri.host.equals("open", ignoreCase = true)) ||
            (
                uri.protocol == URLProtocol.HTTPS && uri.host.equals("metrolist.cc", ignoreCase = true) &&
                    uri.encodedPath.trim('/') == "open"
            )
    if (isWrapper) {
        val target = uri.singleQueryParameter("url") ?: return null
        return parseListenTogetherInvitation(target)
    }
    return when {
        uri.protocol == URLProtocol.HTTPS &&
            uri.host.equals("metrolist.cc", ignoreCase = true) &&
            uri.encodedPath.trim('/') == "listen" -> {
            val rawCode = uri.singleQueryParameter("code")
            val roomCode = rawCode?.takeIf(roomCodePattern::matches)?.uppercase()
            val rawServerUrl = uri.singleQueryParameter("server")
            val normalizedServerUrl = rawServerUrl?.trim()
            val serverUrl = normalizedServerUrl?.takeIf(String::isNotBlank)?.takeIf(::isAllowedListenTogetherServerUrl)
            val rawMaintainerName = uri.singleQueryParameter("maintainer")
            val rawCreatorName = uri.singleQueryParameter("creator")
            val maintainerName = normalizeInvitationName(rawMaintainerName)
            val creatorName = normalizeInvitationName(rawCreatorName)
            if (uri.parameters
                    .getAll("code")
                    ?.size
                    ?.let { it > 1 } == true ||
                uri.parameters
                    .getAll("server")
                    ?.size
                    ?.let { it > 1 } == true ||
                uri.parameters
                    .getAll("maintainer")
                    ?.size
                    ?.let { it > 1 } == true ||
                uri.parameters
                    .getAll("creator")
                    ?.size
                    ?.let { it > 1 } == true
            ) {
                null
            } else if (rawCode != null && roomCode == null) {
                null
            } else if (rawServerUrl != null && serverUrl == null) {
                null
            } else if (rawMaintainerName != null && maintainerName == null) {
                null
            } else if (rawCreatorName != null && creatorName == null) {
                null
            } else if (roomCode == null && serverUrl == null) {
                null
            } else {
                ListenTogetherInvitation(
                    serverUrl = serverUrl,
                    roomCode = roomCode,
                    maintainerName = maintainerName,
                    creatorName = creatorName,
                )
            }
        }

        uri.protocol.name == "metrolist" && uri.host == "listen-together" -> {
            val roomCode =
                uri.encodedPath
                    .trim('/')
                    .takeIf(roomCodePattern::matches)
                    ?.uppercase() ?: return null
            ListenTogetherInvitation(roomCode = roomCode)
        }

        else -> {
            null
        }
    }
}

fun isListenTogetherServerBackedInvitation(value: String): Boolean {
    val target =
        if (value.startsWith("metrolist://open?", ignoreCase = true)) {
            val query = value.substringAfter('?')
            runCatching { Url("https://internal/?$query").parameters["url"] }.getOrNull()
                ?: return false
        } else {
            value
        }
    val uri = runCatching { Url(target) }.getOrNull() ?: return false
    return uri.protocol == URLProtocol.HTTPS &&
        uri.host.equals("metrolist.cc", ignoreCase = true) &&
        uri.encodedPath.trim('/') == "listen" &&
        uri.parameters.getAll("server") != null
}

private fun encodeURLParameter(value: String): String =
    buildString(value.length * 3) {
        value.encodeToByteArray().forEach { byte ->
            val code = byte.toInt() and 0xFF
            val char = code.toChar()
            when {
                code in 'A'.code..'Z'.code ||
                    code in 'a'.code..'z'.code ||
                    code in '0'.code..'9'.code ||
                    char in "-._~" -> {
                    append(char)
                }

                else -> {
                    append('%')
                    append(code.toString(16).uppercase().padStart(2, '0'))
                }
            }
        }
    }

fun parseListenTogetherRoomCode(value: String): String? =
    parseListenTogetherInvitation(value)?.roomCode
        ?: runCatching { Url(value) }
            .getOrNull()
            ?.let { uri ->
                when {
                    uri.protocol == URLProtocol.HTTPS &&
                        uri.host.equals("metrolist.cc", ignoreCase = true) &&
                        uri.encodedPath.trim('/') == "listen" -> uri.parameters["code"]

                    uri.protocol.name == "metrolist" && uri.host == "listen-together" -> uri.encodedPath.trim('/')

                    else -> null
                }
            }?.takeIf(roomCodePattern::matches)
            ?.uppercase()

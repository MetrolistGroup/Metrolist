package com.metrolist.shared.listentogether.network

import com.metrolist.shared.deviceconnect.isDeviceConnectLanHost

private val WEB_SOCKET_URL =
    Regex(
        pattern = "^(wss?)://(\\[[^]]+]|[^/:?#]+)(?::([0-9]{1,5}))?(?:[/?#].*)?$",
        option = RegexOption.IGNORE_CASE,
    )

fun isAllowedListenTogetherServerUrl(url: String): Boolean {
    val match = WEB_SOCKET_URL.matchEntire(url.trim()) ?: return false
    val host = match.groupValues[2].removePrefix("[").removeSuffix("]")
    if (
        !match.groupValues[1].equals("wss", ignoreCase = true) &&
        !host.equals("localhost", ignoreCase = true) &&
        host != "127.0.0.1" && host != "::1" &&
        !isDeviceConnectLanHost(host)
    ) {
        return false
    }
    return match.groupValues[3].toIntOrNull()?.let { it in 1..65535 } != false
}

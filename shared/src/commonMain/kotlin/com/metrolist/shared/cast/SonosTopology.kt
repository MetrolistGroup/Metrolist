package com.metrolist.shared.cast

import com.metrolist.shared.cast.sendspin.SendspinException

internal data class SonosMember(
    val id: String,
    val name: String,
    val location: String,
    val visible: Boolean,
)

internal data class SonosGroup(
    val coordinator: SonosMember,
    val members: List<SonosMember>,
) {
    val name: String
        get() =
            members
                .filter { it.visible && it.name.isNotEmpty() }
                .map { it.name }
                .distinct()
                .joinToString(" + ")
                .ifEmpty { coordinator.id.removePrefix("uuid:") }
}

/** Each member is a lookup of its topology attributes. Returns null when the coordinator is not among the members. */
internal fun sonosGroup(
    coordinatorId: String?,
    members: List<(String) -> String?>,
): SonosGroup? {
    val parsed =
        members.mapNotNull { attribute ->
            val id = attribute("UUID")?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            SonosMember(
                id = "uuid:$id",
                name = attribute("ZoneName")?.trim().orEmpty(),
                location = attribute("Location").orEmpty(),
                visible = attribute("Invisible") != "1" && attribute("IsZoneBridge") != "1",
            )
        }
    val coordinator = parsed.firstOrNull { it.id == "uuid:$coordinatorId" } ?: return null
    return SonosGroup(coordinator, parsed)
}

/** Sonos can change the scheme of a URI it was given, so only the address and path identify the track. */
internal fun sonosPlaysMedia(
    trackUri: String?,
    mediaUrl: String?,
): Boolean = mediaUrl != null && trackUri?.contains(mediaUrl.substringAfter("://")) == true

/** Whether [trackUri] comes from this device, even if the speaker rewrote [mediaUrl] or reports an earlier track. */
internal fun sonosPlaysFromThisDevice(
    trackUri: String,
    mediaUrl: String?,
): Boolean {
    val host = mediaUrl?.substringAfter("://")?.substringBefore('/')?.substringBeforeLast(':') ?: return false
    // 192.168.1.2 must not match 192.168.1.20.
    return Regex("(?<![0-9.])${Regex.escape(host)}(?![0-9.])").containsMatchIn(trackUri)
}

/** Sonos answers every control request with HTTP 403 while its UPnP setting is off. */
internal class SonosUpnpDisabledException : IllegalStateException("Sonos refused UPnP control with HTTP 403")

/** Null when the user cancelled, which needs no error message. */
internal fun Throwable.castErrorOr(default: CastError): CastError? =
    when (this) {
        is SonosUpnpDisabledException -> CastError.SONOS_UPNP_DISABLED
        is SendspinException -> error
        else -> default
    }

internal const val SONOS_GROUP_RENDERING_CONTROL = "GroupRenderingControl"
internal const val SONOS_TOPOLOGY_CONTROL_PATH = "/ZoneGroupTopology/Control"
internal const val SONOS_TOPOLOGY_SERVICE = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
internal const val SONOS_TOPOLOGY_REQUEST =
    """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
        """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:GetZoneGroupState """ +
        """xmlns:u="$SONOS_TOPOLOGY_SERVICE"></u:GetZoneGroupState></s:Body></s:Envelope>"""

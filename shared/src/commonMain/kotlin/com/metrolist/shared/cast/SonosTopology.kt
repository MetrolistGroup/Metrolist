package com.metrolist.shared.cast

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

/**
 * TV, line-in, group membership and music service URIs have the form `scheme:id`. Sonos never reports a plain HTTP stream
 * that way, so these cannot be the loaded track even if the speaker never reported it.
 */
internal fun isSonosSourceUri(trackUri: String): Boolean = "://" !in trackUri

/** Sonos answers every control request with HTTP 403 while its UPnP setting is off. */
internal class SonosUpnpDisabledException : IllegalStateException("Sonos refused UPnP control with HTTP 403")

internal fun Throwable.castErrorOr(default: CastError): CastError =
    if (this is SonosUpnpDisabledException) CastError.SONOS_UPNP_DISABLED else default

internal const val SONOS_GROUP_RENDERING_CONTROL = "GroupRenderingControl"
internal const val SONOS_TOPOLOGY_CONTROL_PATH = "/ZoneGroupTopology/Control"
internal const val SONOS_TOPOLOGY_SERVICE = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
internal const val SONOS_TOPOLOGY_REQUEST =
    """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
        """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:GetZoneGroupState """ +
        """xmlns:u="$SONOS_TOPOLOGY_SERVICE"></u:GetZoneGroupState></s:Body></s:Envelope>"""

package com.metrolist.shared.cast

internal val ssdpSearchRequests =
    listOf(
        "urn:schemas-upnp-org:device:MediaRenderer:1",
        "urn:schemas-upnp-org:device:ZonePlayer:1",
        // Denon AVRs can advertise a HEOS device with an embedded MediaRenderer.
        "urn:schemas-denon-com:device:AiosDevice:1",
        "urn:schemas-denon-com:device:ACT-Denon:1",
    ).map { target ->
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 2\r\n" +
            "ST: $target\r\n\r\n"
    }

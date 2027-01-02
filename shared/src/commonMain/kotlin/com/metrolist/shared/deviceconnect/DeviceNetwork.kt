/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Resolve the device's own LAN addresses for discovery and QR invitations.
 */

package com.metrolist.shared.deviceconnect

internal expect fun getDeviceConnectLanAddresses(): List<String>

fun getLocalIpV4Address(): String? = getDeviceConnectLanAddresses().firstOrNull { ':' !in it }

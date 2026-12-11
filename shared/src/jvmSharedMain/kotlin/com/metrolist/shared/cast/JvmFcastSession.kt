package com.metrolist.shared.cast

import kotlinx.coroutines.CoroutineScope
import java.net.InetAddress

internal fun FcastSession(
    scope: CoroutineScope,
    address: InetAddress,
    port: Int,
    appVersion: String,
): FcastSession = FcastSession(scope, address.hostAddress, port, appVersion)

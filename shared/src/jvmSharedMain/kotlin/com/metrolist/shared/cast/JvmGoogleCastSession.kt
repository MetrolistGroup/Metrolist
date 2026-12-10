package com.metrolist.shared.cast

import kotlinx.coroutines.CoroutineScope
import java.net.InetAddress

internal fun GoogleCastSession(
    scope: CoroutineScope,
    address: InetAddress,
    port: Int,
): GoogleCastSession = GoogleCastSession(scope, address.hostAddress, port)

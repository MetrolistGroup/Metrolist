package com.metrolist.shared.youtube.playback

// YouTube refuses visionOS requests on reused connections, and the iOS URL loader does not let InnerTubeX close them.
internal actual val playbackStartsTokenless: Boolean = false

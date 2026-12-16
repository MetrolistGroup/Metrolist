package com.metrolist.shared.ui.player

/** The platform player sets [apply] so that new speed, pitch and effect settings take effect. */
object SoundFx {
    var apply: (() -> Unit)? = null
}

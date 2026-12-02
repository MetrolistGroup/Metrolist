package com.metrolist.shared.settings

enum class PlayerBottomButton(
    internal val id: String,
    // Queue and Lyrics have no other labelled entry point in the player. Cast and Video
    // visibility follows their own player settings.
    internal val hideable: Boolean = true,
) {
    QUEUE("queue", hideable = false),
    SLEEP_TIMER("sleepTimer"),
    SHUFFLE("shuffle"),
    LYRICS("lyrics", hideable = false),
    REPEAT("repeat"),
    CAST("cast", hideable = false),
    VIDEO("video", hideable = false),
}

data class PlayerBottomButtons(
    val order: List<PlayerBottomButton>,
    val hidden: Set<PlayerBottomButton>,
) {
    val visibleOrder: List<PlayerBottomButton> = order.filterNot(hidden::contains)

    internal fun encode(): String =
        order.joinToString(",") { button ->
            if (button in hidden) "-${button.id}" else button.id
        }

    companion object {
        val Default = PlayerBottomButtons(PlayerBottomButton.entries, emptySet())

        internal fun decode(value: String): PlayerBottomButtons {
            val buttons = PlayerBottomButton.entries.associateBy(PlayerBottomButton::id)
            val order = mutableListOf<PlayerBottomButton>()
            val hidden = mutableSetOf<PlayerBottomButton>()
            for (entry in value.split(',')) {
                val button = buttons[entry.removePrefix("-")] ?: continue
                if (button in order) continue
                order.add(button)
                if (entry.startsWith('-') && button.hideable) hidden.add(button)
            }
            return PlayerBottomButtons((order + Default.order).distinct(), hidden)
        }
    }
}

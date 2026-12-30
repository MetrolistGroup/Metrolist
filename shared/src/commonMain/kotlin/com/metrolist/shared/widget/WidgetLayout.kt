/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.widget

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Playback buttons a widget can show. A widget too small for all of them keeps the earliest entries. */
enum class WidgetControl {
    PLAY_PAUSE,
    NEXT,
    PREVIOUS,
    LIKE,
    SHUFFLE,
    REPEAT,
}

/** Optional details a widget can show next to the song title. */
enum class WidgetContent {
    ARTWORK,
    ARTIST,
    PROGRESS,
    TIMES,
}

typealias WidgetControlGroups = List<List<WidgetControl>>

/** [groups] lists the buttons in display order; buttons in one group share a background. */
data class WidgetLayout(
    val groups: WidgetControlGroups,
    val hidden: Set<WidgetContent> = emptySet(),
) {
    val controls: List<WidgetControl> get() = groups.flatten()

    fun shows(content: WidgetContent): Boolean = content !in hidden
}

/** Widgets whose layout can be changed in Settings, with the limits of their design. */
enum class WidgetKind(
    val defaultLayout: WidgetLayout,
    val controls: List<WidgetControl> = WidgetControl.entries,
    val contents: List<WidgetContent> = emptyList(),
    val maxControls: Int = controls.size,
    val maxGroups: Int = maxControls,
    val maxGroupSize: Int = maxControls,
) {
    MUSIC(
        defaultLayout =
            WidgetLayout(
                listOf(
                    listOf(WidgetControl.PREVIOUS),
                    listOf(WidgetControl.PLAY_PAUSE),
                    listOf(WidgetControl.NEXT),
                    listOf(WidgetControl.LIKE),
                ),
            ),
        contents = WidgetContent.entries,
    ),

    // Starts with the buttons and content of the in-app mini player, which hides its progress ring by default.
    MINI_PLAYER(
        defaultLayout =
            WidgetLayout(
                listOf(listOf(WidgetControl.PREVIOUS), listOf(WidgetControl.PLAY_PAUSE), listOf(WidgetControl.NEXT)),
                hidden = setOf(WidgetContent.PROGRESS),
            ),
        contents = listOf(WidgetContent.ARTWORK, WidgetContent.ARTIST, WidgetContent.PROGRESS),
    ),

    // The artwork pill is the play button, so only the row under it can change.
    EXPRESSIVE(
        defaultLayout = WidgetLayout(listOf(listOf(WidgetControl.PREVIOUS), listOf(WidgetControl.NEXT))),
        controls = WidgetControl.entries - WidgetControl.PLAY_PAUSE,
        contents = listOf(WidgetContent.ARTWORK),
        maxControls = 4,
    ),

    // Each group sits in one corner, in the order of [WidgetCorner].
    TURNTABLE(
        defaultLayout =
            WidgetLayout(
                listOf(
                    listOf(WidgetControl.PREVIOUS, WidgetControl.NEXT),
                    listOf(WidgetControl.PLAY_PAUSE),
                    listOf(WidgetControl.LIKE),
                ),
            ),
        maxGroups = WidgetCorner.entries.size,
        maxGroupSize = 2,
    ),
    PLAYLISTS(
        defaultLayout =
            WidgetLayout(
                listOf(
                    listOf(WidgetControl.PREVIOUS),
                    listOf(WidgetControl.PLAY_PAUSE),
                    listOf(WidgetControl.NEXT),
                    listOf(WidgetControl.LIKE),
                ),
            ),
        contents = listOf(WidgetContent.ARTWORK, WidgetContent.ARTIST, WidgetContent.PROGRESS),
    ),
}

/** Corners the turntable fills with its groups, in order. */
enum class WidgetCorner {
    TOP_END,
    BOTTOM_START,
    BOTTOM_END,
    TOP_START,
}

/** Drops what [kind] cannot show and joins neighbouring groups until its limits hold. */
fun WidgetLayout.normalized(kind: WidgetKind): WidgetLayout {
    val allowed =
        controls
            .distinct()
            .filter { it in kind.controls }
            .take(kind.maxControls)
            .toMutableSet()
    val groups =
        this.groups
            .flatMap { group -> group.filter(allowed::remove).chunked(kind.maxGroupSize) }
            .filter { it.isNotEmpty() }
            .toMutableList()
    if (groups.isEmpty()) return kind.defaultLayout.copy(hidden = hidden.filterTo(mutableSetOf()) { it in kind.contents })
    while (groups.size > kind.maxGroups) {
        val index = (groups.lastIndex downTo 1).firstOrNull { groups[it - 1].size + groups[it].size <= kind.maxGroupSize }
        if (index == null) {
            groups.removeAt(groups.lastIndex)
        } else {
            groups[index - 1] = groups[index - 1] + groups.removeAt(index)
        }
    }
    return WidgetLayout(groups.toList(), hidden.filterTo(mutableSetOf()) { it in kind.contents })
}

fun WidgetLayout.withControl(
    kind: WidgetKind,
    control: WidgetControl,
    visible: Boolean,
): WidgetLayout {
    if (visible == (control in controls)) return this
    val changed = if (visible) groups.plusElement(listOf(control)) else groups.map { it - control }.filter { it.isNotEmpty() }
    // The last button stays, so a widget always controls something.
    if (changed.isEmpty() || changed.sumOf { it.size } > kind.maxControls) return this
    return copy(groups = changed).normalized(kind)
}

/** Moves a button; it joins the group it lands inside and stands alone between groups. */
fun WidgetLayout.moved(
    kind: WidgetKind,
    from: Int,
    to: Int,
): WidgetLayout {
    val control = controls.getOrNull(from) ?: return this
    if (from == to || to !in controls.indices) return this
    val result = mutableListOf<List<WidgetControl>>()
    var position = 0
    var placed = false
    groups.map { it - control }.filter { it.isNotEmpty() }.forEach { group ->
        val offset = to - position
        when {
            placed || offset > group.size -> {
                result += group
            }

            offset == 0 -> {
                result += listOf(control)
                result += group
                placed = true
            }

            offset < group.size && group.size < kind.maxGroupSize -> {
                result += group.take(offset) + control + group.drop(offset)
                placed = true
            }

            offset < group.size -> {
                // A full group splits around the button instead of growing past its limit.
                result += group.take(offset)
                result += listOf(control)
                result += group.drop(offset)
                placed = true
            }

            else -> {
                result += group
                result += listOf(control)
                placed = true
            }
        }
        position += group.size
    }
    return copy(groups = result).normalized(kind)
}

/** Whether the button at [index] can share the group of the button before it. */
fun WidgetLayout.canJoin(
    kind: WidgetKind,
    index: Int,
): Boolean {
    val (group, offset) = position(index) ?: return false
    return if (offset > 0) groups.size < kind.maxGroups else group > 0 && groups[group - 1].size + groups[group].size <= kind.maxGroupSize
}

fun WidgetLayout.isJoined(index: Int): Boolean = position(index)?.let { (_, offset) -> offset > 0 } == true

/** Joins the group of the button at [index] with the one before it, or splits the group in front of that button. */
fun WidgetLayout.withJoin(
    kind: WidgetKind,
    index: Int,
    joined: Boolean,
): WidgetLayout {
    val (group, offset) = position(index) ?: return this
    if (joined == (offset > 0) || !canJoin(kind, index)) return this
    val changed = groups.toMutableList()
    if (joined) {
        changed[group - 1] = changed[group - 1] + changed.removeAt(group)
    } else {
        val split = changed.removeAt(group)
        changed.addAll(group, listOf(split.take(offset), split.drop(offset)))
    }
    return copy(groups = changed)
}

private fun WidgetLayout.position(index: Int): Pair<Int, Int>? {
    var remaining = index
    groups.forEachIndexed { groupIndex, group ->
        if (remaining in group.indices) return groupIndex to remaining
        remaining -= group.size
    }
    return null
}

/** The [slots] most important buttons in their saved order and groups. */
fun WidgetControlGroups.fitting(slots: Int): WidgetControlGroups {
    val kept = flatten().sorted().take(slots.coerceAtLeast(1)).toSet()
    return map { group -> group.filter { it in kept } }.filter { it.isNotEmpty() }
}

/** The groups for each corner, with at most [slotsPerEdge] buttons along the top and the bottom edge. */
fun WidgetControlGroups.inCorners(slotsPerEdge: Int): Map<WidgetCorner, List<WidgetControl>> {
    val corners = WidgetCorner.entries.zip(this).toMap()

    fun edge(
        start: WidgetCorner,
        end: WidgetCorner,
    ): Map<WidgetCorner, List<WidgetControl>> {
        val kept =
            listOf(corners[start].orEmpty(), corners[end].orEmpty())
                .flatten()
                .sorted()
                .take(slotsPerEdge)
                .toSet()
        return listOf(start, end).associateWith { corner -> corners[corner].orEmpty().filter { it in kept } }
    }
    return edge(WidgetCorner.TOP_START, WidgetCorner.TOP_END) + edge(WidgetCorner.BOTTOM_START, WidgetCorner.BOTTOM_END)
}

@Serializable
private data class StoredWidgetLayout(
    val groups: List<List<String>>,
    val hidden: List<String> = emptyList(),
)

/** Reads saved layouts by widget name and skips values this version does not know. */
internal fun decodeWidgetLayouts(json: String): Map<WidgetKind, WidgetLayout> =
    runCatching { Json.decodeFromString<Map<String, StoredWidgetLayout>>(json) }
        .getOrDefault(emptyMap())
        .mapNotNull { (name, stored) ->
            val kind = WidgetKind.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
            val groups = stored.groups.map { group -> group.mapNotNull { id -> WidgetControl.entries.firstOrNull { it.name == id } } }
            val hidden = stored.hidden.mapNotNullTo(mutableSetOf()) { id -> WidgetContent.entries.firstOrNull { it.name == id } }
            kind to WidgetLayout(groups, hidden).normalized(kind)
        }.toMap()

internal fun encodeWidgetLayouts(layouts: Map<WidgetKind, WidgetLayout>): String =
    Json.encodeToString(
        layouts.entries.associate { (kind, layout) ->
            kind.name to StoredWidgetLayout(layout.groups.map { group -> group.map { it.name } }, layout.hidden.map { it.name })
        },
    )

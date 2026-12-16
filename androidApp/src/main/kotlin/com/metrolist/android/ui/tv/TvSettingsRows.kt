package com.metrolist.android.ui.tv

import androidx.compose.runtime.Composable
import com.metrolist.shared.ui.settings.SettingsControl
import com.metrolist.shared.ui.settings.SettingsGroupRegistration
import com.metrolist.shared.ui.settings.SettingsItemRegistration
import com.metrolist.shared.ui.settings.SettingsPageId
import com.metrolist.shared.ui.settings.SettingsPageRegistration
import com.metrolist.shared.ui.settings.SettingsUiRegistry
import com.metrolist.shared.ui.settings.SharedSettingsHost
import kotlin.math.roundToInt

/** Settings that only apply to the phone's bottom navigation bar. The TV interface has a top tab strip instead. */
private val bottomNavigationSettingIds =
    setOf(
        "showHomeTab",
        "showSearchTab",
        "showLibraryTab",
        "slimNavigation",
        "floatingNavigation",
        "floatingTopBar",
        "forceBottomNavBar",
    )

/** The latest registry and host published by the hidden composition. */
internal class TvSettingsModel(
    val registry: SettingsUiRegistry,
    val host: SharedSettingsHost,
) {
    fun item(
        pageId: SettingsPageId,
        key: String,
    ): SettingsItemRegistration? =
        registry[pageId]?.groups?.firstNotNullOfOrNull { group ->
            group.items.firstOrNull { itemKey(group, it) == key }
        }
}

internal fun itemKey(
    group: SettingsGroupRegistration,
    item: SettingsItemRegistration,
): String = "${group.id}:${item.id}"

/**
 * Applies the TV rules to a registry built by the shared UI: bottom navigation options are dropped,
 * groups left empty are removed, and slider labels are resolved, because their formatters are composable.
 */
@Composable
internal fun SettingsUiRegistry.forTv(): SettingsUiRegistry =
    copy(
        pages =
            pages.map { page ->
                page.copy(
                    groups =
                        page.groups
                            .map { group ->
                                group.copy(
                                    items =
                                        group.items
                                            .filter { it.id !in bottomNavigationSettingIds }
                                            .map { item -> item.withSliderLabel() },
                                )
                            }.filter { it.items.isNotEmpty() },
                )
            },
    )

@Composable
private fun SettingsItemRegistration.withSliderLabel(): SettingsItemRegistration {
    val value = sliderValue
    val formatter = sliderValueFormatter
    return if (control == SettingsControl.SLIDER && value != null && formatter != null) {
        copy(valueLabel = formatter(value))
    } else {
        this
    }
}

/** A row of the right-hand pane. Equality covers everything drawn, so DiffUtil rebinds only changed rows. */
internal sealed interface TvSettingsRow {
    val id: String
    val focusable: Boolean

    data class PageTitle(
        override val id: String,
        val title: String,
        val subtitle: String?,
    ) : TvSettingsRow {
        override val focusable = false
    }

    data class Heading(
        override val id: String,
        val title: String,
        val description: String?,
    ) : TvSettingsRow {
        override val focusable = false
    }

    data class Footer(
        override val id: String,
        val text: String,
    ) : TvSettingsRow {
        override val focusable = false
    }

    data class Entry(
        override val id: String,
        val kind: Kind,
        val title: String,
        val description: String?,
        val value: String?,
        val checked: Boolean,
        val enabled: Boolean,
        val progress: Int,
    ) : TvSettingsRow {
        override val focusable = true
    }

    enum class Kind { SWITCH, VALUE, SLIDER, NAVIGATION, ACTION }
}

internal const val SLIDER_PROGRESS_MAX = 1000

/** Row identifier of the single row that opens a Compose-only page. */
internal fun openPageRowId(pageId: SettingsPageId) = "open:${pageId.name}"

/**
 * Rows for [page]. A page of Compose content shows one row that opens it. [pendingSliders] holds slider
 * values that were stepped but have not come back through the registry yet.
 */
internal fun buildTvSettingsRows(
    page: SettingsPageRegistration,
    pendingSliders: Map<String, Float>,
): List<TvSettingsRow> {
    val rows = mutableListOf<TvSettingsRow>(TvSettingsRow.PageTitle("title:${page.id.name}", page.title, page.subtitle))
    if (page.custom) {
        rows +=
            TvSettingsRow.Entry(
                id = openPageRowId(page.id),
                kind = TvSettingsRow.Kind.NAVIGATION,
                title = page.title,
                description = page.subtitle,
                value = null,
                checked = false,
                enabled = true,
                progress = 0,
            )
        return rows
    }
    val groups = page.groups.filter { it.items.isNotEmpty() }
    val mainSwitch =
        groups
            .firstOrNull()
            ?.items
            ?.singleOrNull()
            ?.takeIf { it.control == SettingsControl.MAIN_SWITCH }
    groups.forEachIndexed { index, group ->
        // Like the phone, a switched-off main switch hides everything below it and shows its description.
        val visible = mainSwitch?.checked != false || index == 0
        if (!visible) return@forEachIndexed
        if (group.title.isNotBlank()) rows += TvSettingsRow.Heading("heading:${group.id}", group.title, group.description)
        group.items.forEach { item ->
            val key = itemKey(group, item)
            rows += item.toEntry(key, enabled = group.enabled && item.enabled, pendingSliders[key])
        }
        group.footer?.let { rows += TvSettingsRow.Footer("footer:${group.id}", it) }
        if (index == 0 && mainSwitch?.checked == false) {
            mainSwitch.description?.let { rows += TvSettingsRow.Footer("mainSwitch:${group.id}", it) }
        }
    }
    return rows
}

private fun SettingsItemRegistration.toEntry(
    key: String,
    enabled: Boolean,
    pendingSlider: Float?,
): TvSettingsRow.Entry {
    val description = annotatedDescription?.text ?: description
    val kind =
        when (control) {
            SettingsControl.SWITCH, SettingsControl.MAIN_SWITCH -> TvSettingsRow.Kind.SWITCH
            SettingsControl.SLIDER -> TvSettingsRow.Kind.SLIDER
            SettingsControl.NAVIGATION -> TvSettingsRow.Kind.NAVIGATION
            SettingsControl.ACTION -> TvSettingsRow.Kind.ACTION
            SettingsControl.CHOICE, SettingsControl.TEXT, SettingsControl.CUSTOM -> TvSettingsRow.Kind.VALUE
        }
    val value =
        when (control) {
            SettingsControl.TEXT -> valueLabel ?: textValue?.takeIf { !secret && it.isNotBlank() && '\n' !in it }
            SettingsControl.CUSTOM -> null
            else -> valueLabel
        }
    val range = sliderRange
    val sliderNow = pendingSlider ?: sliderValue
    val progress =
        if (control == SettingsControl.SLIDER && range != null && sliderNow != null && range.endInclusive > range.start) {
            ((sliderNow - range.start) / (range.endInclusive - range.start) * SLIDER_PROGRESS_MAX)
                .coerceIn(0f, SLIDER_PROGRESS_MAX.toFloat())
                .roundToInt()
        } else {
            0
        }
    return TvSettingsRow.Entry(
        id = key,
        kind = kind,
        title = title,
        description = description,
        value = value,
        checked = checked == true,
        enabled = enabled,
        progress = progress,
    )
}

/** The slider value after one Left (-1) or Right (+1) press, snapped to the registered steps. */
internal fun SettingsItemRegistration.steppedSliderValue(
    current: Float,
    direction: Int,
): Float? {
    val range = sliderRange ?: return null
    val span = range.endInclusive - range.start
    if (span <= 0f) return null
    val intervals = if (sliderSteps > 0) sliderSteps + 1 else CONTINUOUS_SLIDER_INTERVALS
    val step = span / intervals
    val index = ((current - range.start) / step).roundToInt() + direction
    return (range.start + index.coerceIn(0, intervals) * step).coerceIn(range.start, range.endInclusive)
}

private const val CONTINUOUS_SLIDER_INTERVALS = 20

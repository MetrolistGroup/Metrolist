/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.reflect.KMutableProperty0

/**
 * The settings that the API may read and change. List only settings that take effect when their property is set, and
 * never accounts, credentials, paths, addresses or the settings of the API itself.
 */
internal class SettingOperations(
    settings: Settings,
) {
    private class Setting(
        val name: String,
        val addToSchema: SchemaBuilder.() -> Unit,
        val read: () -> JsonPrimitive,
        /** Returns the change to apply, or null when the client did not pass the setting. */
        val parse: (JsonObject) -> (() -> Unit)?,
    )

    private fun switch(
        name: String,
        property: KMutableProperty0<Boolean>,
        description: String,
    ) = Setting(
        name,
        addToSchema = { booleanProperty(name, description) },
        read = { JsonPrimitive(property.get()) },
        parse = { arguments -> arguments.checkedBoolean(name)?.let { value -> { property.set(value) } } },
    )

    private val themes = ThemeMode.entries.map { it.name.lowercase() }

    private val available =
        listOf(
            switch("auto_load_more", settings::autoLoadMore, "Add similar songs when the queue nears its end."),
            switch(
                "add_to_queue_before_upcoming",
                settings::addToQueueBeforeUpcoming,
                "Add to queue places songs before upcoming ones that were not added by hand.",
            ),
            switch("prevent_duplicates_in_queue", settings::preventDuplicateTracksInQueue, "Keep one copy of a song in the queue."),
            switch("keep_paused_on_song_change", settings::keepPausedOnSongChange, "Stay paused when the song changes."),
            switch("remember_shuffle_and_repeat", settings::rememberShuffleAndRepeat, "Restore both when the app starts."),
            switch("pause_listen_history", settings::pauseListenHistory, "Stop recording played songs."),
            switch("pause_search_history", settings::pauseSearchHistory, "Stop recording searches."),
            Setting(
                "theme",
                addToSchema = { enumProperty("theme", themes) },
                read = { JsonPrimitive(settings.themeMode.name.lowercase()) },
                parse = { arguments ->
                    arguments.checkedChoice("theme", themes)?.let { value -> { settings.themeMode = ThemeMode.valueOf(value.uppercase()) } }
                },
            ),
        )

    val list =
        listOf(
            ApiOperation(
                name = "get_settings",
                description = "Get the app settings that change_settings can change.",
                inputSchema = objectSchema {},
                effect = ApiEffect.READS,
                handler = { withContext(Dispatchers.Main) { readSettings() } },
            ),
            ApiOperation(
                name = "change_settings",
                description = "Change app settings. Pass only what should change.",
                inputSchema = objectSchema { available.forEach { it.addToSchema(this) } },
                effect = ApiEffect.CHANGES,
                handler = ::changeSettings,
            ),
        )

    private fun readSettings(): JsonObject = buildJsonObject { available.forEach { put(it.name, it.read()) } }

    private suspend fun changeSettings(arguments: JsonObject): JsonElement {
        val unknown = arguments.keys - available.mapTo(mutableSetOf()) { it.name }
        if (unknown.isNotEmpty()) throw ApiException("Unknown settings: ${unknown.joinToString(", ")}. Use get_settings to list them.")
        // Reads every value first, so that an invalid one leaves all settings as they are.
        val changes = available.mapNotNull { it.parse(arguments) }
        if (changes.isEmpty()) throw ApiException("Pass at least one setting.")
        return withContext(Dispatchers.Main) {
            changes.forEach { it() }
            readSettings()
        }
    }
}

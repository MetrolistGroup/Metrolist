package com.metrolist.shared.viewmodels

import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

internal class CanvasPreloader<T>(
    private val scope: CoroutineScope,
    private val load: suspend (SongItem) -> T,
) {
    val ready = MutableStateFlow<Map<String, T>>(emptyMap())
    private var currentId: String? = null
    private var targets = emptyList<SongItem>()
    private var targetIds = emptyList<String>()
    private val stale = mutableSetOf<String>()
    private var job: Job? = null
    private var generation = 0

    fun update(
        currentId: String?,
        next: SongItem?,
        previous: SongItem? = null,
        enabled: Boolean = true,
    ) {
        this.currentId = currentId
        val targets = listOfNotNull(next, previous).distinctBy { it.id }.filterNot { it.id == currentId }
        val ids = targets.map { it.id }
        ready.value = ready.value.filterKeys { it == currentId || it in ids }
        if (!enabled) {
            pause()
            return
        }
        if (targetIds == ids) return
        this.targets = targets
        targetIds = ids
        loadTargets()
    }

    // Loads the targets again while their earlier results stay usable.
    fun refresh() {
        stale.addAll(ready.value.keys)
        if (targetIds.isNotEmpty()) loadTargets()
    }

    private fun loadTargets() {
        job?.cancel()
        val request = ++generation
        job =
            scope.launchCanvasFetch {
                for (song in targets) {
                    if (song.id in ready.value && song.id !in stale) continue
                    launchCanvasFetch {
                        val result = load(song)
                        if (request == generation) {
                            stale.remove(song.id)
                            ready.value = ready.value + (song.id to result)
                        }
                    }
                }
            }
    }

    fun pause() {
        generation++
        job?.cancel()
        targetIds = emptyList()
    }

    fun rememberCurrent(
        id: String,
        value: T,
    ) {
        if (id != currentId) return
        stale.remove(id)
        ready.value = ready.value + (id to value)
    }

    fun forget(id: String) {
        ready.value -= id
    }

    fun clear() {
        generation++
        job?.cancel()
        currentId = null
        targetIds = emptyList()
        stale.clear()
        ready.value = emptyMap()
    }
}

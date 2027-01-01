package com.example.core

import com.example.data.local.MediaEqualizerDao
import com.example.data.local.MediaEqualizerEntity
import com.example.data.model.ActiveEqualizer
import com.example.data.model.EqualizerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Picks the equalizer for what is playing: its own setting if it has one, else the general one.
 * Vault media ([isPrivate]) keep theirs only until the app closes, so that no trace is stored.
 */
class MediaEqualizers(
    private val dao: MediaEqualizerDao,
    private val general: Flow<EqualizerConfig>,
    private val saveGeneral: suspend (EqualizerConfig) -> Unit,
    private val isPrivate: (String) -> Boolean,
    /** Keys of the loaded media. Blank while the next one opens, when the last sound setting stays. */
    mediaKeys: Flow<String>,
    scope: CoroutineScope
) {
    private val unsaved = MutableStateFlow<Map<String, EqualizerConfig>>(emptyMap())
    private var currentKey = ""

    @OptIn(ExperimentalCoroutinesApi::class)
    val active: StateFlow<ActiveEqualizer> = mediaKeys
        .map { key -> key.ifBlank { currentKey } }
        .distinctUntilChanged()
        .onEach { currentKey = it }
        .flatMapLatest { key ->
            val own = when {
                key.isBlank() -> flowOf(null)
                isPrivate(key) -> unsaved.map { it[key] }
                else -> dao.observe(key).map { it?.config }
            }
            combine(general, own) { shared, mine -> ActiveEqualizer(mine ?: shared, isOwn = mine != null) }
        }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, ActiveEqualizer())

    /** Changes the sound of what is playing now, and only of that. */
    suspend fun change(config: EqualizerConfig) {
        val key = currentKey
        when {
            key.isBlank() -> saveGeneral(config)
            isPrivate(key) -> unsaved.update { it + (key to config) }
            else -> dao.save(MediaEqualizerEntity(key, config))
        }
    }

    /** Back to the general setting. */
    suspend fun forgetOwn() {
        val key = currentKey
        unsaved.update { it - key }
        dao.remove(key)
    }

    /** Makes the current sound the general one, for all media without their own. */
    suspend fun useForAll() {
        saveGeneral(active.value.config)
        forgetOwn()
    }
}

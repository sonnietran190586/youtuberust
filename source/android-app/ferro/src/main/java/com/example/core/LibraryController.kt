package com.example.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class LibraryState(
    val watched: List<LibraryItem> = emptyList(),
    val saved: List<LibraryItem> = emptyList(),
    val lists: List<String> = emptyList(),
    val listOf: Map<String, String> = emptyMap(),
    val isRead: Boolean = false
) {
    /** The sites there is something of, YouTube first, then the one watched last. */
    val sites: List<LibraryItem> get() = watched.distinctBy { it.site }.sortedByDescending { it.isYouTube }

    fun inList(name: String) = saved.filter { listOf[it.id] == name }

    val inNoList get() = saved.filter { listOf[it.id] !in lists }
}

/** What the history and saved pages show, read from the app that keeps it. */
class LibraryController(private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(LibraryState())
    val state = _state.asStateFlow()
    private val order = Mutex()

    fun refresh() = change {}

    /** One after the other: a page must not show the state from before its own change. */
    fun change(write: (VideoLibrary) -> Unit) {
        val library = HqHost.app?.library ?: return
        scope.launch(Dispatchers.IO) {
            order.withLock {
                write(library)
                _state.value = LibraryState(library.watched(), library.saved(), library.listNames(), library.listOfEach(), isRead = true)
            }
        }
    }
}

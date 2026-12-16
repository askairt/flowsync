package com.example.viewmodel

import android.util.Log
import com.example.data.DiscoveryCategory
import com.example.data.DiscoveryPage
import com.example.data.DiscoveryPager
import com.example.data.DiscoveryVideo
import com.example.data.PreferencesRepository
import com.example.stream.NewPipeYouTubeExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the Home discovery rail renders. Mirrored into [FlowSyncUiState] by the ViewModel. */
data class DiscoveryState(
    val videos: List<DiscoveryVideo> = emptyList(),
    /** Page cache so "previous page" is instant; [pageIndex] points at the page on screen. */
    val pages: List<DiscoveryPage> = emptyList(),
    val pageIndex: Int = 0,
    /** Text in the discovery search box, and the query that was actually executed (null = category). */
    val query: String = "",
    val activeQuery: String? = null,
    val isSearchOpen: Boolean = false,
    val category: DiscoveryCategory = DiscoveryCategory.DEFAULT,
    val isLoading: Boolean = false,
    val error: String? = null,
    /** User folded the discovery rail away; persisted. */
    val isCollapsed: Boolean = false
)

/**
 * Owns the Home discovery rail: category browsing, free-text YouTube search and page navigation.
 *
 * Kept out of [FlowSyncViewModel] so that class stays about playback; the ViewModel only forwards
 * user actions here and mirrors [state] into its UI state.
 */
class DiscoveryController(
    private val scope: CoroutineScope,
    private val extractor: NewPipeYouTubeExtractor,
    private val preferencesRepository: PreferencesRepository,
    private val pageLimit: Int = NewPipeYouTubeExtractor.DISCOVERY_LIMIT
) {
    private val _state = MutableStateFlow(DiscoveryState())
    val state: StateFlow<DiscoveryState> = _state.asStateFlow()

    /** Mirrors the persisted category / collapsed flag; a category change invalidates the cache. */
    fun observePreferences() {
        scope.launch {
            preferencesRepository.discoveryPreferencesFlow.collect { prefs ->
                val categoryChanged = prefs.category != _state.value.category
                _state.update {
                    it.copy(
                        category = prefs.category,
                        isCollapsed = prefs.collapsed,
                        videos = if (categoryChanged) emptyList() else it.videos,
                        pages = if (categoryChanged) emptyList() else it.pages,
                        pageIndex = if (categoryChanged) 0 else it.pageIndex
                    )
                }
            }
        }
    }

    /** Loads the first page of the active rail. Safe to call repeatedly; no-ops while fetching. */
    fun refresh(force: Boolean = false) {
        val current = _state.value
        if (current.isLoading) return
        if (!force && current.pages.isNotEmpty()) return
        loadPage(cursor = null, resetPages = true)
    }

    fun selectCategory(category: DiscoveryCategory) {
        val current = _state.value
        if (current.category == category && current.activeQuery == null) return
        _state.update {
            it.copy(
                category = category,
                activeQuery = null,
                pages = emptyList(),
                pageIndex = 0,
                videos = emptyList(),
                error = null
            )
        }
        scope.launch {
            preferencesRepository.saveDiscoveryCategory(category)
            loadPage(cursor = null, resetPages = true)
        }
    }

    fun toggleCollapsed() {
        val collapsed = !_state.value.isCollapsed
        _state.update { it.copy(isCollapsed = collapsed) }
        scope.launch { preferencesRepository.saveDiscoveryCollapsed(collapsed) }
        if (!collapsed) refresh()
    }

    fun openSearch() {
        _state.update { it.copy(isSearchOpen = true) }
    }

    /** Closing search drops the query and falls back to the persisted category rail. */
    fun closeSearch() {
        val hadQuery = _state.value.activeQuery != null
        _state.update {
            it.copy(
                isSearchOpen = false,
                query = "",
                activeQuery = null,
                pages = emptyList(),
                pageIndex = 0,
                videos = emptyList(),
                error = null
            )
        }
        if (hadQuery) loadPage(cursor = null, resetPages = true)
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun runSearch() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) {
            closeSearch()
            return
        }
        _state.update {
            it.copy(
                isSearchOpen = true,
                activeQuery = query,
                pages = emptyList(),
                pageIndex = 0,
                videos = emptyList(),
                error = null
            )
        }
        loadPage(cursor = null, resetPages = true)
    }

    fun nextPage() {
        val current = _state.value
        if (current.isLoading) return
        val cursor = current.pages.getOrNull(current.pageIndex)?.nextToken ?: return
        loadPage(cursor = cursor, resetPages = false)
    }

    /** Pages already fetched are reused, so going back never re-hits the network. */
    fun previousPage() {
        val current = _state.value
        if (current.isLoading) return
        val target = current.pageIndex - 1
        val page = current.pages.getOrNull(target) ?: return
        _state.update {
            it.copy(pageIndex = target, videos = page.videos, error = null)
        }
    }

    private fun loadPage(cursor: String?, resetPages: Boolean) {
        val current = _state.value
        val query = current.activeQuery ?: current.category.query
        _state.update { it.copy(isLoading = true, error = null) }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                extractor.searchPaged(query = query, cursor = cursor, limit = pageLimit)
            }
            result.fold(
                onSuccess = { page ->
                    _state.update { latest ->
                        val pages = if (resetPages) listOf(page) else DiscoveryPager.append(latest.pages, page)
                        val index = if (resetPages) 0 else pages.lastIndex
                        latest.copy(
                            pages = pages,
                            pageIndex = index,
                            videos = pages.getOrNull(index)?.videos.orEmpty(),
                            isLoading = false,
                            error = if (page.videos.isEmpty()) "No videos found for \"$query\"" else null
                        )
                    }
                },
                onFailure = { err ->
                    Log.w(TAG, "Discovery failed for '$query' (cursor=$cursor): ${err.message}")
                    _state.update {
                        it.copy(isLoading = false, error = "Discovery is offline right now")
                    }
                }
            )
        }
    }

    private companion object {
        const val TAG = "FlowSyncDiscovery"
    }
}

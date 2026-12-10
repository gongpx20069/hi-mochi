package com.example.mochi_pet.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mochi_pet.core.channels.ChannelHistorySource
import com.example.mochi_pet.core.channels.ChannelMessageCursor
import com.example.mochi_pet.core.channels.ChannelMessageDetail
import com.example.mochi_pet.core.channels.ChannelMessageFilter
import com.example.mochi_pet.core.channels.ChannelMessageHistory
import com.example.mochi_pet.core.channels.ChannelMessagePage
import com.example.mochi_pet.core.channels.ChannelMessageSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ChannelHistoryUiState(
    val filter: ChannelMessageFilter = ChannelMessageFilter(),
    val page: ChannelMessagePage = ChannelMessagePage(),
    val sources: List<ChannelHistorySource> = emptyList(),
    val loading: Boolean = false,
    val hasPrevious: Boolean = false,
    val error: String? = null,
    val sourcesError: String? = null,
    val selected: ChannelMessageSummary? = null,
    val detail: ChannelMessageDetail? = null,
    val detailError: String? = null,
)

internal class ChannelHistoryViewModel(
    private val history: ChannelMessageHistory,
    private val files: com.example.mochi_pet.platform.files.ChatFileStore? = null,
    private val images: com.example.mochi_pet.platform.images.ChatImageStore? = null,
) : ViewModel() {
    fun attachmentActions(): ConversationImageActions? {
        val imageStore = images ?: return null
        val fileStore = files ?: return null
        return ConversationImageActions({}, {}, {}, {}, imageStore::preview,
            ConversationFileActions({}, {}, fileStore::describe, fileStore::save, fileStore::share, fileStore::deliveryState))
    }

    private val mutableState = MutableStateFlow(ChannelHistoryUiState())
    val state = mutableState.asStateFlow()
    private val cursors = mutableListOf<ChannelMessageCursor?>(null)
    private var pageJob: Job? = null
    private var sourcesJob: Job? = null
    private var detailJob: Job? = null

    fun open(connectionId: String?) {
        close()
        mutableState.value = ChannelHistoryUiState(filter = ChannelMessageFilter(connectionId))
        cursors.clear()
        cursors.add(null)
        refresh()
    }

    fun close() {
        pageJob?.cancel()
        sourcesJob?.cancel()
        dismissDetail()
    }

    fun filter(filter: ChannelMessageFilter) {
        dismissDetail()
        mutableState.update { it.copy(filter = filter) }
        cursors.clear()
        cursors.add(null)
        loadPage()
    }

    fun next() {
        val state = mutableState.value
        if (state.loading || state.error != null || !state.page.hasNext) return
        val last = state.page.messages.lastOrNull() ?: return
        cursors.add(ChannelMessageCursor(last.createdAt, last.id))
        loadPage()
    }

    fun previous() {
        if (mutableState.value.loading || cursors.size == 1) return
        cursors.removeAt(cursors.lastIndex)
        loadPage()
    }

    fun refresh() {
        sourcesJob?.cancel()
        mutableState.update { it.copy(sourcesError = null) }
        sourcesJob = viewModelScope.launch {
            try {
                history.sources().collect { sources -> mutableState.update { it.copy(sources = sources) } }
            } catch (error: Exception) {
                report(error)
                mutableState.update { it.copy(sourcesError = "Could not load channel filters. Try refreshing.") }
            }
        }
        loadPage()
    }

    private fun loadPage() {
        pageJob?.cancel()
        val filter = mutableState.value.filter
        val cursor = cursors.last()
        mutableState.update { it.copy(page = ChannelMessagePage(), loading = true, error = null, hasPrevious = cursors.size > 1) }
        pageJob = viewModelScope.launch {
            try {
                history.page(filter, cursor).collect { page -> mutableState.update { it.copy(page = page, loading = false) } }
            } catch (error: Exception) {
                report(error)
                mutableState.update { it.copy(loading = false, error = "Could not load channel messages. Try refreshing.") }
            }
        }
    }

    fun select(message: ChannelMessageSummary) {
        detailJob?.cancel()
        mutableState.update { it.copy(selected = message, detail = null, detailError = null) }
        detailJob = viewModelScope.launch {
            try {
                history.detail(message).collect { detail -> mutableState.update { it.copy(detail = detail) } }
            } catch (error: Exception) {
                report(error)
                mutableState.update { it.copy(detailError = "Could not load this conversation. Close and try again.") }
            }
        }
    }

    fun dismissDetail() {
        detailJob?.cancel()
        mutableState.update { it.copy(selected = null, detail = null, detailError = null) }
    }

    private fun report(error: Exception) {
        if (error is CancellationException) throw error
        android.util.Log.w("MochiChannels", "Message history failed: ${error.javaClass.simpleName}")
    }
}
